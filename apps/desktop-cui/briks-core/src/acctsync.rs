//! Sincronização de conta entre aparelhos (PC e celular): grupos, histórico de conversas e marcadores de leitura.
//! Projeto e decisões em `docs/plans/sincronizacao-conta.md`; servidor em `supabase/migrations/0014_account_sync.sql`.
//!
//! Resumo: cada aparelho guarda um `Mirror` (o que precisa subir e o cursor do que já desceu). `sync_once` sobe o que está sujo e
//! desce o que é novo. Tudo o que vai ao servidor é um ENVELOPE cifrado aqui (XChaCha20-Poly1305) com uma chave derivada da identidade
//! P2P da conta; ids de grupo e de mensagem viram ids "cegos". O servidor não lê nada e não valida nada além de forma e revisão.
//! O que desce nunca é confiado cegamente: grupos passam por `group_sync::accept` (assinatura do dono/administrador).
use std::collections::{BTreeMap, BTreeSet};
use std::path::PathBuf;
use std::sync::Arc;

use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
use chacha20poly1305::aead::{Aead, KeyInit, Payload};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use rand_core::{OsRng, RngCore};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

use crate::accounts::{AResult, AccountError, AuthProvider};
use crate::group_sync::{self, Decision, Snapshot};
use crate::identity::{ChatWire, Identity};

pub const BATCH: usize = 50;
pub const PULL_PAGE: u32 = 200;
/// Mensagens já enviadas que o espelho ainda lembra (para não reemitir o que o próprio aparelho acabou de subir).
pub const KEEP_PUSHED: usize = 5000;
const MAX_ROUNDS: usize = 4;
const MAX_STATE_BYTES: usize = 4096;

// ---------- chave e envelope ----------

pub struct SyncKey([u8; 32]);

impl SyncKey {
    /// Derivada da identidade P2P (segredo que só os aparelhos da conta têm) e do id da conta. Mesma identidade + mesma conta = mesma chave.
    pub fn derive(id: &Identity, user_id: &str) -> Self {
        let mut h = Sha256::new();
        h.update(b"briks-account-sync/v1\0key\0");
        h.update(id.secret_b64().as_bytes());
        h.update(b"\0");
        h.update(user_id.as_bytes());
        SyncKey(h.finalize().into())
    }

    /// Id que o servidor enxerga: 16 bytes (32 hex) de um hash com a chave. Estável para o mesmo (tipo, id) e impossível de inverter sem a chave.
    pub fn blind_id(&self, kind: &str, id: &str) -> String {
        let mut h = Sha256::new();
        h.update(b"briks-account-sync/v1\0id\0");
        h.update(self.0);
        h.update(kind.as_bytes());
        h.update(b"\0");
        h.update(id.as_bytes());
        h.finalize()[..16].iter().map(|b| format!("{b:02x}")).collect()
    }

    fn aad(user_id: &str, kind: &str, bid: &str, rev: u64, deleted: bool) -> Vec<u8> {
        format!("briks-sync/v1|{user_id}|{kind}|{bid}|{rev}|{}", deleted as u8).into_bytes()
    }

    /// Envelope `{n, c}`: o que o servidor guarda. O dado autenticado amarra o texto cifrado à conta, ao item e à revisão (o servidor
    /// não consegue trocar a revisão nem mover um item para outro lugar sem a etiqueta falhar).
    pub fn seal(&self, user_id: &str, kind: &str, bid: &str, rev: u64, deleted: bool, body: &Value) -> Value {
        let mut nonce = [0u8; 24];
        OsRng.fill_bytes(&mut nonce);
        let ct = XChaCha20Poly1305::new((&self.0).into())
            .encrypt(XNonce::from_slice(&nonce), Payload { msg: body.to_string().as_bytes(), aad: &Self::aad(user_id, kind, bid, rev, deleted) })
            .expect("cifrar em memória não falha");
        json!({ "n": B64.encode(nonce), "c": B64.encode(ct) })
    }

    pub fn open(&self, user_id: &str, kind: &str, bid: &str, rev: u64, deleted: bool, blob: &Value) -> Option<Value> {
        let n = B64.decode(blob["n"].as_str()?).ok().filter(|n| n.len() == 24)?;
        let c = B64.decode(blob["c"].as_str()?).ok()?;
        let plain = XChaCha20Poly1305::new((&self.0).into())
            .decrypt(XNonce::from_slice(&n), Payload { msg: &c, aad: &Self::aad(user_id, kind, bid, rev, deleted) }).ok()?;
        serde_json::from_slice(&plain).ok()
    }
}

// ---------- espelho local ----------

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct GroupEnt {
    pub snapshot: Snapshot,
    pub dirty: bool,
}
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct MsgEnt {
    pub m: ChatWire,
    pub pushed: bool,
    /// impressão digital da outra ponta da DM (vazio = desconhecida); o app precisa dela para achar o amigo
    #[serde(default)]
    pub peer: String,
}
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct StateEnt {
    pub value: Value,
    pub rev: u64,
    pub dirty: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct Data {
    /// impressão digital da identidade a que este espelho pertence (identidade trocada = espelho novo)
    fp: String,
    user_id: String,
    cursor: u64,
    groups: BTreeMap<String, GroupEnt>,
    /// grupos apagados/removidos aqui, ainda não avisados ao servidor
    tombs: BTreeSet<String>,
    msgs: BTreeMap<String, MsgEnt>,
    states: BTreeMap<String, StateEnt>,
    /// última revisão conhecida no servidor, "kind/id" -> rev
    revs: BTreeMap<String, u64>,
}

/// Estado local da sincronização. Persistido numa linha cifrada (`atrest`); sem proteção do sistema disponível fica só na memória
/// (nunca grava em texto aberto).
pub struct Mirror {
    dir: Option<PathBuf>,
    d: Data,
}

fn file(d: &std::path::Path) -> PathBuf { d.join("account-sync.dat") }
fn rk(kind: &str, id: &str) -> String { format!("{kind}/{id}") }

impl Mirror {
    pub fn memory() -> Self { Mirror { dir: None, d: Data::default() } }

    /// Abre o espelho da pasta. Se ele pertence a outra identidade ou outra conta, começa um novo (o antigo não serve para esta chave).
    pub fn open(dir: Option<PathBuf>, id: &Identity, user_id: &str) -> Self {
        let mut d = Data::default();
        if let Some(p) = &dir {
            if let Some(Some((json, _))) = std::fs::read_to_string(file(p)).ok().map(|t| crate::atrest::open_line(t.lines().next().unwrap_or(""))) {
                if let Ok(x) = serde_json::from_str::<Data>(&json) { d = x; }
            }
        }
        if d.fp != id.fingerprint() || d.user_id != user_id {
            d = Data { fp: id.fingerprint(), user_id: user_id.to_string(), ..Default::default() };
        }
        Mirror { dir, d }
    }

    pub fn save(&self) {
        let Some(p) = &self.dir else { return };
        let Ok(j) = serde_json::to_string(&self.d) else { return };
        let Some(line) = crate::atrest::seal_line(&j) else { return };
        let _ = std::fs::create_dir_all(p);
        let tmp = p.join("account-sync.tmp");
        if std::fs::write(&tmp, format!("{line}\n")).is_ok() { let _ = std::fs::rename(&tmp, file(p)); }
    }

    // --- o que o aparelho informa ---

    /// Grupo salvo/alterado neste aparelho (já aceito pela regra de confiança). Sobe na próxima sincronização.
    pub fn put_group(&mut self, s: &Snapshot) {
        if group_sync::check_structure(s).is_err() { return; }
        self.d.tombs.remove(&s.group_id);
        let same = self.d.groups.get(&s.group_id).is_some_and(|g| g.snapshot == *s);
        let dirty = !same || self.d.groups.get(&s.group_id).is_some_and(|g| g.dirty);
        self.d.groups.insert(s.group_id.clone(), GroupEnt { snapshot: s.clone(), dirty });
    }
    /// Grupo apagado/abandonado neste aparelho: a lápide sobe e os outros aparelhos também o apagam.
    pub fn delete_group(&mut self, group_id: &str) {
        self.d.groups.remove(group_id);
        self.d.tombs.insert(group_id.to_string());
    }
    /// Mensagem (já assinada) escrita ou recebida neste aparelho.
    pub fn put_message(&mut self, m: &ChatWire) { self.put_message_for(m, ""); }
    pub fn put_message_for(&mut self, m: &ChatWire, peer: &str) {
        if m.id.is_empty() || m.id.len() > 128 || peer.len() > 80 { return; }
        self.d.msgs.entry(m.id.clone()).or_insert(MsgEnt { m: m.clone(), pushed: false, peer: peer.to_string() });
    }
    /// Marcador por conversa ("leu até", "entregue", fixar/silenciar...). O mais recente (`rev`, milissegundos) vence em todos os aparelhos.
    pub fn put_state(&mut self, key: &str, value: Value, rev: u64) {
        if key.is_empty() || key.len() > 160 || value.to_string().len() > MAX_STATE_BYTES { return; }
        if self.d.states.get(key).is_some_and(|s| s.rev >= rev) { return; }
        self.d.states.insert(key.to_string(), StateEnt { value, rev, dirty: true });
    }

    // --- leitura ---
    pub fn group(&self, id: &str) -> Option<&Snapshot> { self.d.groups.get(id).map(|g| &g.snapshot) }
    pub fn groups(&self) -> Vec<&Snapshot> { self.d.groups.values().map(|g| &g.snapshot).collect() }
    pub fn state(&self, key: &str) -> Option<&Value> { self.d.states.get(key).map(|s| &s.value) }
    pub fn has_message(&self, id: &str) -> bool { self.d.msgs.contains_key(id) }
    pub fn cursor(&self) -> u64 { self.d.cursor }
    pub fn pending(&self) -> Pending {
        Pending {
            groups: self.d.groups.values().filter(|g| g.dirty).count() + self.d.tombs.len(),
            messages: self.d.msgs.values().filter(|m| !m.pushed).count(),
            states: self.d.states.values().filter(|s| s.dirty).count(),
        }
    }
    fn rev_of(&self, kind: &str, id: &str) -> u64 { self.d.revs.get(&rk(kind, id)).copied().unwrap_or(0) }
    fn note_rev(&mut self, kind: &str, id: &str, rev: u64) {
        let e = self.d.revs.entry(rk(kind, id)).or_insert(0);
        if rev > *e { *e = rev; }
    }
    fn prune(&mut self) {
        let mut pushed: Vec<(u64, String)> = self.d.msgs.iter().filter(|(_, m)| m.pushed).map(|(i, m)| (m.m.timestamp, i.clone())).collect();
        if pushed.len() > KEEP_PUSHED {
            pushed.sort();
            for (_, i) in pushed.iter().take(pushed.len() - KEEP_PUSHED) { self.d.msgs.remove(i); }
        }
    }
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Serialize)]
pub struct Pending { pub groups: usize, pub messages: usize, pub states: usize }

// ---------- relatório e o que o aparelho precisa aplicar ----------

/// O que a sincronização trouxe e o aparelho precisa aplicar na sua base local (a UI/Android grava).
#[derive(Debug, Clone, PartialEq)]
pub enum Apply {
    /// grupo novo neste aparelho (`invite`) ou atualizado (`update`)
    Group { decision: &'static str, snapshot: Box<Snapshot>, role: &'static str },
    GroupRemoved { group_id: String },
    Message(Box<ChatWire>, String),
    State { key: String, value: Value },
}

impl Apply {
    pub fn to_json(&self) -> Value {
        match self {
            Apply::Group { decision, snapshot, role } => json!({ "ev": "sync.apply", "kind": "group", "decision": decision, "role": role, "group_id": snapshot.group_id, "snapshot": snapshot }),
            Apply::GroupRemoved { group_id } => json!({ "ev": "sync.apply", "kind": "group_removed", "group_id": group_id }),
            Apply::Message(m, peer) => json!({ "ev": "sync.apply", "kind": "message", "channel_id": m.channel_id, "peer_fp": peer, "from_fp": m.author_peer_id, "message": m }),
            Apply::State { key, value } => json!({ "ev": "sync.apply", "kind": "state", "key": key, "value": value }),
        }
    }
}

#[derive(Debug, Default)]
pub struct Report {
    pub pushed_groups: usize,
    pub pushed_messages: usize,
    pub pushed_states: usize,
    pub pulled: usize,
    pub applies: Vec<Apply>,
    /// itens que descem mas não passaram na validação (assinatura inválida, quem assinou não era administrador...)
    pub rejected: usize,
    /// itens que esta identidade não consegue abrir (de outra identidade): sem nenhum aberto = `wrong_identity`
    pub undecryptable: usize,
}

impl Report {
    pub fn to_json(&self) -> Value {
        json!({ "ev": "sync.result", "ok": true,
            "pushed": { "groups": self.pushed_groups, "messages": self.pushed_messages, "states": self.pushed_states },
            "pulled": self.pulled, "applied": self.applies.len(), "rejected": self.rejected, "undecryptable": self.undecryptable })
    }
}

fn role_of(s: &Snapshot, my_fp: &str) -> &'static str {
    if s.owner_fp == my_fp { "owner" } else if s.members.iter().any(|m| m.fp == my_fp && m.admin) { "admin" } else { "member" }
}

fn bad(msg: &str) -> AccountError { AccountError::new("sync", msg) }

// ---------- um ciclo ----------

/// Sobe o que está sujo e desce o que é novo, até assentar (no máximo `MAX_ROUNDS` voltas: uma revisão "stale" é reconciliada na descida e
/// sobe de novo). Bloqueante (rede): chame de `spawn_blocking`. O espelho é salvo ao final de cada volta.
pub fn sync_once(p: &dyn AuthProvider, token: &str, id: &Identity, user_id: &str, mirror: &mut Mirror) -> AResult<Report> {
    let key = SyncKey::derive(id, user_id);
    let my_fp = id.fingerprint();
    let mut rep = Report::default();
    for _ in 0..MAX_ROUNDS {
        push(p, token, &key, user_id, mirror, &mut rep)?;
        pull(p, token, &key, user_id, &my_fp, mirror, &mut rep)?;
        mirror.prune();
        mirror.save();
        let pend = mirror.pending();
        if pend.groups == 0 && pend.messages == 0 && pend.states == 0 { break; }
    }
    Ok(rep)
}

struct Out { kind: &'static str, id: String, bid: String, rev: u64, deleted: bool, body: Value }

fn push(p: &dyn AuthProvider, token: &str, key: &SyncKey, user_id: &str, m: &mut Mirror, rep: &mut Report) -> AResult<()> {
    let mut outs: Vec<Out> = Vec::new();
    for (gid, g) in m.d.groups.iter().filter(|(_, g)| g.dirty) {
        let rev = m.rev_of("group", gid) + 1;
        outs.push(Out { kind: "group", id: gid.clone(), bid: key.blind_id("group", gid), rev, deleted: false, body: json!({ "snapshot": g.snapshot }) });
    }
    for gid in &m.d.tombs {
        let rev = m.rev_of("group", gid) + 1;
        outs.push(Out { kind: "group", id: gid.clone(), bid: key.blind_id("group", gid), rev, deleted: true, body: json!({ "group_id": gid }) });
    }
    for (mid, e) in m.d.msgs.iter().filter(|(_, e)| !e.pushed) {
        outs.push(Out { kind: "message", id: mid.clone(), bid: key.blind_id("message", mid), rev: 1, deleted: false, body: json!({ "m": e.m, "peer": e.peer }) });
    }
    for (k, s) in m.d.states.iter().filter(|(_, s)| s.dirty) {
        let rev = s.rev.max(m.rev_of("state", k) + 1);
        outs.push(Out { kind: "state", id: k.clone(), bid: key.blind_id("state", k), rev, deleted: false, body: json!({ "key": k, "value": s.value }) });
    }
    for chunk in outs.chunks(BATCH) {
        let items: Vec<Value> = chunk.iter().map(|o| json!({ "kind": o.kind, "id": o.bid, "rev": o.rev, "deleted": o.deleted,
            "blob": key.seal(user_id, o.kind, &o.bid, o.rev, o.deleted, &o.body) })).collect();
        let r = p.sync_push(token, &Value::Array(items))?;
        let accepted: BTreeSet<&str> = r["accepted"].as_array().map(|a| a.iter().filter_map(|x| x.as_str()).collect()).unwrap_or_default();
        for o in chunk.iter().filter(|o| accepted.contains(o.bid.as_str())) {
            m.note_rev(o.kind, &o.id, o.rev);
            match o.kind {
                "group" if o.deleted => { m.d.tombs.remove(&o.id); rep.pushed_groups += 1; }
                "group" => { if let Some(g) = m.d.groups.get_mut(&o.id) { g.dirty = false; } rep.pushed_groups += 1; }
                "message" => { if let Some(e) = m.d.msgs.get_mut(&o.id) { e.pushed = true; } rep.pushed_messages += 1; }
                _ => { if let Some(s) = m.d.states.get_mut(&o.id) { if s.rev <= o.rev { s.dirty = false; } } rep.pushed_states += 1; }
            }
        }
        // "stale" (o servidor já tem esta revisão ou outra mais nova): nada a fazer aqui; a descida reconcilia e a próxima volta sobe de novo.
        // Mensagem "stale" já existe no servidor (imutável): conta como entregue.
        let stale: BTreeSet<&str> = r["stale"].as_array().map(|a| a.iter().filter_map(|x| x.as_str()).collect()).unwrap_or_default();
        for o in chunk.iter().filter(|o| o.kind == "message" && stale.contains(o.bid.as_str())) {
            if let Some(e) = m.d.msgs.get_mut(&o.id) { e.pushed = true; }
        }
    }
    Ok(())
}

fn pull(p: &dyn AuthProvider, token: &str, key: &SyncKey, user_id: &str, my_fp: &str, m: &mut Mirror, rep: &mut Report) -> AResult<()> {
    loop {
        let r = p.sync_pull(token, m.d.cursor, PULL_PAGE)?;
        let items = r["items"].as_array().cloned().unwrap_or_default();
        let (mut opened, mut failed) = (0usize, 0usize);
        let mut page: Vec<(String, u64, bool, Value, String)> = Vec::new();   // (kind, rev, deleted, corpo, id cego)
        for it in &items {
            let (kind, bid) = (it["kind"].as_str().unwrap_or(""), it["id"].as_str().unwrap_or(""));
            let (rev, deleted) = (it["rev"].as_u64().unwrap_or(0), it["deleted"].as_bool().unwrap_or(false));
            if !["group", "message", "state"].contains(&kind) || rev == 0 { failed += 1; continue; }
            match key.open(user_id, kind, bid, rev, deleted, &it["blob"]) {
                Some(body) => { opened += 1; page.push((kind.to_string(), rev, deleted, body, bid.to_string())); }
                None => failed += 1,
            }
        }
        // Nada abriu: é outra identidade (ainda não restaurada pela frase). NÃO avança o cursor, para não perder esses itens depois.
        if !items.is_empty() && opened == 0 {
            rep.undecryptable += failed;
            return Err(AccountError::new("wrong_identity", "Os dados sincronizados desta conta foram cifrados por outra identidade. Recupere a identidade pela frase de recuperação neste aparelho."));
        }
        rep.undecryptable += failed;
        rep.pulled += opened;
        for (kind, rev, deleted, body, bid) in page {
            match kind.as_str() {
                "group" => apply_group(m, key, &bid, rev, deleted, &body, my_fp, rep),
                "message" => {
                    let Some(w) = serde_json::from_value::<ChatWire>(body["m"].clone()).ok().filter(|w| !w.id.is_empty() && w.id.len() <= 128) else { rep.rejected += 1; continue };
                    if key.blind_id("message", &w.id) != bid { rep.rejected += 1; continue; }   // envelope de outro item
                    m.note_rev("message", &w.id, rev);
                    let peer = body["peer"].as_str().filter(|p| p.len() <= 80).unwrap_or("").to_string();
                    if !m.d.msgs.contains_key(&w.id) {
                        m.d.msgs.insert(w.id.clone(), MsgEnt { m: w.clone(), pushed: true, peer: peer.clone() });
                        rep.applies.push(Apply::Message(Box::new(w), peer));
                    } else if let Some(e) = m.d.msgs.get_mut(&w.id) { e.pushed = true; }
                }
                _ => {
                    let (Some(k), v) = (body["key"].as_str().map(String::from), body["value"].clone()) else { rep.rejected += 1; continue };
                    if key.blind_id("state", &k) != bid || v.to_string().len() > MAX_STATE_BYTES { rep.rejected += 1; continue; }
                    m.note_rev("state", &k, rev);
                    let newer = m.d.states.get(&k).map_or(true, |s| rev > s.rev);
                    if newer {
                        m.d.states.insert(k.clone(), StateEnt { value: v.clone(), rev, dirty: false });
                        rep.applies.push(Apply::State { key: k, value: v });
                    }
                }
            }
        }
        m.d.cursor = r["cursor"].as_u64().unwrap_or(m.d.cursor).max(m.d.cursor);
        if !r["more"].as_bool().unwrap_or(false) || items.is_empty() { return Ok(()); }
    }
}

#[allow(clippy::too_many_arguments)]
fn apply_group(m: &mut Mirror, key: &SyncKey, bid: &str, rev: u64, deleted: bool, body: &Value, my_fp: &str, rep: &mut Report) {
    if deleted {
        // lápide: o id verdadeiro vem do corpo e tem de bater com o id cego do envelope
        let Some(gid) = body["group_id"].as_str().map(String::from) else { rep.rejected += 1; return };
        if key.blind_id("group", &gid) != bid { rep.rejected += 1; return; }   // envelope de outro item
        m.note_rev("group", &gid, rev);
        if m.d.tombs.contains(&gid) { return; }
        // grupo que EU salvei depois (dirty, revisão nova) vence a lápide antiga; senão apaga aqui também
        let local_dirty = m.d.groups.get(&gid).is_some_and(|g| g.dirty);
        if local_dirty { return; }
        if m.d.groups.remove(&gid).is_some() { rep.applies.push(Apply::GroupRemoved { group_id: gid }); }
        return;
    }
    let Ok(incoming) = serde_json::from_value::<Snapshot>(body["snapshot"].clone()) else { rep.rejected += 1; return };
    let gid = incoming.group_id.clone();
    // o corpo declara o id do grupo: tem de ser o id cego do envelope (o servidor não consegue passar um grupo por outro)
    if key.blind_id("group", &gid) != bid { rep.rejected += 1; return; }
    m.note_rev("group", &gid, rev);
    if m.d.tombs.contains(&gid) { return; }   // eu apaguei e ainda não avisei: a minha intenção vale
    let local = m.d.groups.get(&gid).cloned();
    match group_sync::accept(local.as_ref().map(|g| &g.snapshot), &incoming, my_fp) {
        Ok(Decision::Invite) | Ok(Decision::Update) => {
            let d = if local.is_some() { "update" } else { "invite" };
            m.d.groups.insert(gid, GroupEnt { snapshot: incoming.clone(), dirty: false });
            rep.applies.push(Apply::Group { decision: d, role: role_of(&incoming, my_fp), snapshot: Box::new(incoming) });
        }
        Ok(Decision::Removed) => {
            if m.d.groups.remove(&gid).is_some() { rep.applies.push(Apply::GroupRemoved { group_id: gid.clone() }); }
            m.d.tombs.insert(gid);   // outros aparelhos também precisam saber
        }
        Err(_) => match local {
            // igual ao que já tenho: nada a subir
            Some(l) if l.snapshot == incoming => { if let Some(g) = m.d.groups.get_mut(&gid) { g.dirty = false; } }
            // o meu é mais novo: o servidor ficou para trás, sobe de novo com revisão maior
            Some(l) if l.snapshot.version > incoming.version => { if let Some(g) = m.d.groups.get_mut(&gid) { g.dirty = true; } }
            // mesma versão, conteúdo diferente (dois aparelhos editaram ao mesmo tempo): desempate igual nos dois lados, para convergirem.
            // Só vale se o do servidor tem assinatura e autoridade válidas (mesmo grupo e dono, signatário já administrador no que confio).
            Some(l) if l.snapshot.version == incoming.version && l.snapshot.owner_fp == incoming.owner_fp && group_sync::verify_signature(&incoming).is_ok()
                && (incoming.signer_fp == l.snapshot.owner_fp || l.snapshot.members.iter().any(|x| x.fp == incoming.signer_fp && x.admin)) => {
                if (incoming.ts, incoming.signature.as_str()) > (l.snapshot.ts, l.snapshot.signature.as_str()) {
                    m.d.groups.insert(gid, GroupEnt { snapshot: incoming.clone(), dirty: false });
                    if group_sync::accept(None, &incoming, my_fp).is_ok() {
                        rep.applies.push(Apply::Group { decision: "update", role: role_of(&incoming, my_fp), snapshot: Box::new(incoming) });
                    }
                } else if let Some(g) = m.d.groups.get_mut(&gid) { g.dirty = true; }
            }
            // versão antiga ou assinatura/autoridade inválida: não confio e não subo por cima
            Some(_) => { rep.rejected += 1; if let Some(g) = m.d.groups.get_mut(&gid) { g.dirty = false; } }
            None => rep.rejected += 1,
        },
    }
}

// ---------- captura automática das mensagens do histórico ----------

static ENABLED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
static TAP: std::sync::Mutex<Vec<(ChatWire, String)>> = std::sync::Mutex::new(Vec::new());
const TAP_MAX: usize = 5000;

/// Chamada por `history::Store::add` para cada mensagem NOVA do histórico (enviada, recebida ou vinda de peer). Só guarda enquanto a
/// sincronização está ligada (conta logada); `Mirror::drain_tap` recolhe na próxima sincronização.
pub fn tap(m: &ChatWire, peer: &str) {
    if !ENABLED.load(std::sync::atomic::Ordering::Relaxed) { return; }
    let mut g = TAP.lock().unwrap();
    if g.len() < TAP_MAX { let mut c = m.clone(); c.package = None; g.push((c, peer.to_string())); }
}
pub fn set_enabled(on: bool) {
    ENABLED.store(on, std::sync::atomic::Ordering::Relaxed);
    if !on { TAP.lock().unwrap().clear(); }
}
pub fn tap_len() -> usize { TAP.lock().unwrap().len() }

impl Mirror {
    /// Move as mensagens capturadas do histórico para o espelho (sobem no próximo ciclo).
    pub fn drain_tap(&mut self) {
        let msgs: Vec<(ChatWire, String)> = std::mem::take(&mut *TAP.lock().unwrap());
        for (m, peer) in &msgs { self.put_message_for(m, peer); }
    }
}

// ---------- ponte assíncrona e persistência (usada pelo IPC) ----------

/// Espelho compartilhado do processo (um por conta/identidade).
pub type SharedMirror = Arc<std::sync::Mutex<Mirror>>;

pub fn shared(dir: Option<PathBuf>, id: &Identity, user_id: &str) -> SharedMirror {
    Arc::new(std::sync::Mutex::new(Mirror::open(dir, id, user_id)))
}

/// Atalho para o erro quando o servidor não tem a migração 0014.
pub fn not_ready() -> AccountError { bad("O servidor ainda não tem a sincronização de conta (migração 0014).") }

#[cfg(test)]
mod tests;
