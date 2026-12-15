//! Ponte entre os comandos do IPC (`account.*`, `friends.*`, `local.credentials`, `import.*`) e o `Accounts`.
//! Eventos emitidos para a UI:
//!   account.state   {state: signed_out|busy|email_sent|signed_in, what?, provider?, kind?, email?, user?, recovery?, error_code?, message?, configured, mock}
//!   account.avatar  {path|null}                   foto do perfil no cache local (PNG/JPEG); null = sem foto
//!   comandos de personalização: account.name {name}, account.photo {path}, account.photo_reset, account.nick {nick}
//!   account.profile {nick, fingerprint}            perfil publicado (chave pública ligada à conta)
//!   account.notice  {error_code, message}          falha que não derruba a sessão
//!   backup.state    {exists, matches, updated_at}  cópia cifrada da identidade: existe? é a deste aparelho?
//!   backup.phrase   {words:[12]}                   frase recém-gerada, mostrada uma vez (comandos: backup.create/confirm/cancel)
//!   backup.result   {op: save|restore|delete, ok, message}   (comandos: backup.restore {phrase}, backup.delete, backup.status)
//!   identity.changed {fingerprint}                 a identidade deste aparelho foi trocada pela recuperada
//!   friends.list    {friends:[...]} | friends.result {ok, message}
//!   friends.photos  {photos:[{user_id,path}]}      fotos dos amigos no cache local (PNG/JPEG), depois de friends.list
//!   presence.beat {invisible} / presence.friends / presence.clear -> presence.list {remote, friends:[{user_id,online,last_seen}]}   (0007)
//!   friends.blocks  {remote, blocks:[{user_id,nick,display_name}]}   (friends.block/unblock/blocks {user_id}); remote=false: servidor sem a 0006, vale a lista local da UI
//!   report.submit {fp, name, reason, room, frame?} -> report.result {ok, evidence, message|error_code}   (0013: denúncia com quadro da transmissão; `frame` = arquivo de quadros)
//!   account.devices -> account.devices {remote, current, devices:[{peer_id,device_name,created_at,last_used_at}]}   (0009: computadores ligados à conta)
//!   account.device_revoke {peer_id} -> account.device_result {ok, peer_id, message|error_code} + account.devices
//!   sync.* (sincronização de conta entre aparelhos, migração 0014; docs/plans/sincronizacao-conta.md):
//!     sync.group.put {snapshot} | sync.group.delete {group_id} | sync.message.put {message} | sync.state.put {key, value, rev?}   -> registram no espelho local (sobem no próximo sync.run)
//!     sync.run   -> eventos sync.apply {kind: group|group_removed|message|state, ...} (o app grava na base local) e, por fim, sync.result {ok, pushed, pulled, applied, rejected, undecryptable | error_code, message}
//!     sync.status -> sync.state {pending:{groups,messages,states}, cursor}      sync.wipe -> sync.result {op:"wipe"} (apaga tudo do servidor)
//!   local.credentials {email, password, name}      ponte com o banco local (nunca a senha da conta)
//!   import.result   {state, friends, groups, messages, message}
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use serde_json::{json, Value};
use tokio::sync::mpsc;
use tokio::task::JoinHandle;

use super::config::{self, AccountsConfig};
use super::supabase::SupabaseProvider;
use super::{avatar, backup, fake, legacy, AccountError, Accounts, CodeKind, OAuthProvider, SignUpOutcome};

/// Criado uma vez por processo.
pub struct Runtime {
    pub acc: Option<Arc<Accounts>>,
    pub reason: String,
    pub mock: bool,
    pub data_dir: PathBuf,
    /// TURN da conta (Edge Function turn-credentials), renovado em segundo plano
    pub turn: Arc<super::turn::TurnCache>,
    _fake: Option<fake::Fake>,
}

impl Runtime {
    #[cfg(test)]
    pub fn for_tests(acc: Option<Arc<Accounts>>, data_dir: PathBuf) -> Arc<Runtime> {
        let reason = if acc.is_none() { "Servidor de contas não configurado.".to_string() } else { String::new() };
        Arc::new(Runtime { acc, reason, mock: false, data_dir, turn: Default::default(), _fake: None })
    }
    pub async fn build(data_dir: PathBuf, realtime: Option<(String, String)>) -> Arc<Runtime> {
        let env = |k: &str| std::env::var(k).ok().filter(|v| !v.trim().is_empty());
        match config::resolve(&env, &data_dir, realtime) {
            AccountsConfig::Supabase { url, anon_key } => {
                let acc = Arc::new(Accounts::new(Arc::new(SupabaseProvider::new(&url, &anon_key)), &data_dir, super::system_browser()));
                let turn: Arc<super::turn::TurnCache> = Default::default();
                super::turn::spawn(acc.clone(), turn.clone(), url.clone(), anon_key.clone());
                Arc::new(Runtime { acc: Some(acc), reason: String::new(), mock: false, data_dir, turn, _fake: None })
            }
            AccountsConfig::Mock => match fake::start(0).await {
                Ok(f) => {
                    {
                        let mut st = f.state.lock().unwrap();
                        st.demo = true;
                        st.autoconfirm = std::env::var("BRIKS_ACCOUNTS_MOCK_CONFIRM").is_err();   // =1: exige confirmar o e-mail (código 123456)
                        st.deny_oauth = std::env::var("BRIKS_ACCOUNTS_MOCK_DENY").is_ok();
                    }
                    // sessão do modo falso fica numa pasta própria: nunca se mistura com a sessão real
                    let dir = data_dir.join("mock-accounts");
                    let acc = Accounts::new(Arc::new(SupabaseProvider::new(&f.url(), "chave-publica-falsa")), &dir, fake::auto_browser());
                    Arc::new(Runtime { acc: Some(Arc::new(acc)), reason: String::new(), mock: true, data_dir, turn: Default::default(), _fake: Some(f) })
                }
                Err(e) => Arc::new(Runtime { acc: None, reason: format!("Servidor de contas falso não iniciou: {e}"), mock: true, data_dir, turn: Default::default(), _fake: None }),
            },
            AccountsConfig::Missing(reason) => Arc::new(Runtime { acc: None, reason, mock: false, data_dir, turn: Default::default(), _fake: None }),
        }
    }
}

type SyncSlot = Arc<std::sync::Mutex<Option<(String, String, crate::acctsync::SharedMirror)>>>;

/// Espelho da conta logada com a identidade deste aparelho (reabre se a conta ou a identidade mudaram).
fn sync_mirror(acc: &Accounts, slot: &SyncSlot, data_dir: &std::path::Path) -> Result<(crate::identity::Identity, crate::acctsync::SharedMirror), AccountError> {
    let u = acc.user().ok_or_else(AccountError::session_expired)?;
    let id = crate::ipc::load_or_create_identity(data_dir).map_err(|_| AccountError::new("sync", "Identidade deste aparelho indisponível."))?;
    let mut g = slot.lock().unwrap();
    if let Some((uid, fp, m)) = g.as_ref() {
        if *uid == u.id && *fp == id.fingerprint() { return Ok((id, m.clone())); }
    }
    let m = crate::acctsync::shared(Some(data_dir.join("account-sync")), &id, &u.id);
    *g = Some((u.id.clone(), id.fingerprint(), m.clone()));
    Ok((id, m))
}

/// Registros no espelho (rápidos, sem rede): feitos na hora, na ordem em que chegam, antes de qualquer `sync.run` que venha depois.
fn sync_put(cmd: &str, v: &Value, acc: &Accounts, slot: &SyncSlot, data_dir: &std::path::Path) -> Result<(), AccountError> {
    let (_, mirror) = sync_mirror(acc, slot, data_dir)?;
    let bad = |m: &str| AccountError::new("sync", m);
    match cmd {
        "sync.group.put" => {
            let s: crate::group_sync::Snapshot = serde_json::from_value(v["snapshot"].clone()).map_err(|_| bad("grupo inválido"))?;
            crate::group_sync::verify_signature(&s).map_err(|e| bad(&e.to_string()))?;   // só sobe o que está assinado e íntegro
            let mut m = mirror.lock().unwrap();
            m.put_group(&s);
            m.save();
        }
        "sync.group.delete" => {
            let g = v["group_id"].as_str().filter(|g| !g.is_empty()).ok_or_else(|| bad("grupo inválido"))?;
            let mut m = mirror.lock().unwrap();
            m.delete_group(g);
            m.save();
        }
        "sync.message.put" => {
            let w: crate::identity::ChatWire = serde_json::from_value(v["message"].clone()).map_err(|_| bad("mensagem inválida"))?;
            let mut m = mirror.lock().unwrap();
            m.put_message(&w);
            m.save();
        }
        "sync.group.image.put" => {
            // imagem do grupo: só existe no PC; sobe uma miniatura como item de estado "gimg:<grupo>" ({"j": base64 JPEG}; "" = sem imagem) para o celular mostrar a mesma foto
            let gid: String = v["group_id"].as_str().unwrap_or("").chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_').take(64).collect();
            if gid.is_empty() { return Err(bad("grupo inválido")); }
            let j = crate::accounts::avatar::cached(data_dir, &format!("grp-{gid}")).and_then(|f| crate::accounts::avatar::group_thumb_b64(&f, 3400)).unwrap_or_default();
            let mut m = mirror.lock().unwrap();
            let key = format!("gimg:{gid}");
            if j.is_empty() && m.state(&key).is_none() { return Ok(()); }   // nunca teve imagem: nada a avisar
            if m.state(&key).and_then(|x| x["j"].as_str()) == Some(j.as_str()) { return Ok(()); }   // igual ao que já subiu
            let rev = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(1);
            m.put_state(&key, json!({ "j": j }), rev);
            m.save();
        }
        "sync.state.put" => {
            let k = v["key"].as_str().filter(|k| !k.is_empty()).ok_or_else(|| bad("chave inválida"))?;
            let rev = v["rev"].as_u64().unwrap_or_else(|| std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(1));
            let mut m = mirror.lock().unwrap();
            m.put_state(k, v["value"].clone(), rev);
            m.save();
        }
        _ => return Err(bad("comando de sincronização desconhecido")),
    }
    Ok(())
}

async fn sync_command(cmd: &str, acc: &Arc<Accounts>, slot: &SyncSlot, data_dir: &std::path::Path, tx: &mpsc::Sender<Value>) -> Result<(), AccountError> {
    let (id, mirror) = sync_mirror(acc, slot, data_dir)?;
    match cmd {
        "sync.status" => {
            let ev = { let m = mirror.lock().unwrap(); json!({ "ev": "sync.state", "pending": m.pending(), "cursor": m.cursor() }) };
            let _ = tx.send(ev).await;
        }
        "sync.wipe" => {
            acc.sync_wipe().await?;
            let _ = tx.send(json!({ "ev": "sync.result", "ok": true, "op": "wipe" })).await;
        }
        "sync.run" => {
            let rep = acc.sync_run(&id, mirror).await?;
            for a in &rep.applies { let _ = tx.send(a.to_json()).await; }
            let _ = tx.send(rep.to_json()).await;
        }
        _ => {}
    }
    Ok(())
}

/// Sincronização automática (mesmo caminho no desktop e no Android): ~5 s depois de entrar, a cada 5 minutos, e logo que há algo novo
/// para subir (mensagem do histórico ou `sync.*.put`, com 3 s de espera para juntar lotes). Falhas de rede e servidor sem a migração
/// não incomodam a UI; `wrong_identity` é avisado uma vez por conta.
async fn auto_sync(rt: Arc<Runtime>, acc: Arc<Accounts>, slot: SyncSlot, lock: Arc<tokio::sync::Mutex<()>>, tx: mpsc::Sender<Value>) {
    let (mut last, mut warned, mut idle_ticks) = (std::time::Instant::now() - Duration::from_secs(3600), false, 0u32);
    let mut backoff = 0u32;
    loop {
        tokio::time::sleep(Duration::from_secs(3)).await;
        if acc.user().is_none() { crate::acctsync::set_enabled(false); last = std::time::Instant::now() - Duration::from_secs(3600); warned = false; continue; }
        if !cfg!(test) { crate::acctsync::set_enabled(true); }   // nos testes quem liga é o teste (a captura é global do processo)
        if backoff > 0 { backoff -= 1; continue; }
        let pending = crate::acctsync::tap_len() > 0 || slot.lock().unwrap().as_ref().is_some_and(|(_, _, m)| { let p = m.lock().unwrap().pending(); p.groups + p.messages + p.states > 0 });
        idle_ticks += 1;
        let due = last.elapsed() >= Duration::from_secs(300) || (idle_ticks >= 2 && pending);
        if !due { continue; }
        idle_ticks = 0;
        let _g = lock.lock().await;
        last = std::time::Instant::now();
        let r = async { let (id, m) = sync_mirror(&acc, &slot, &rt.data_dir)?; acc.sync_run(&id, m).await }.await;
        // diagnóstico: o resultado REAL de cada rodada vai à UI (que escreve no rede.log); antes os erros eram engolidos
        let note = match &r {
            Ok(rep) => format!("auto ok: enviou grupos={} mensagens={} estados={}, recebeu {}", rep.pushed_groups, rep.pushed_messages, rep.pushed_states, rep.applies.len()),
            Err(e) => format!("auto ERRO code={} msg={}", e.code, e.message),
        };
        let _ = tx.send(json!({ "ev": "sync.log", "text": note })).await;
        match r {
            Ok(rep) => {
                for a in &rep.applies { let _ = tx.send(a.to_json()).await; }
                if !rep.applies.is_empty() || rep.pushed_groups + rep.pushed_messages + rep.pushed_states > 0 { let _ = tx.send(rep.to_json()).await; }
            }
            Err(e) if e.code == "wrong_identity" => {
                backoff = 100;
                if !warned { warned = true; let _ = tx.send(json!({ "ev": "sync.result", "ok": false, "error_code": e.code, "message": e.message })).await; }
            }
            Err(e) if e.is_auth() => {}
            Err(e) if e.code == "server_not_ready" => backoff = 1200,   // ~1 h
            Err(_) => backoff = 10,                                       // rede: tenta de novo em ~30 s
        }
    }
}

/// A identidade deste aparelho foi trocada (pareamento ou recuperação): a UI reabre a sessão P2P e o perfil anuncia a chave nova.
async fn identity_adopted(acc: &Arc<Accounts>, data_dir: &std::path::Path, tx: &mpsc::Sender<Value>, fp: &str) {
    let _ = tx.send(json!({ "ev": "identity.changed", "fingerprint": fp })).await;
    if let Ok(id) = crate::ipc::load_or_create_identity(data_dir) {
        let jwk = serde_json::to_value(id.public_jwk()).unwrap_or(Value::Null);
        match acc.publish_identity(jwk, &id.fingerprint()).await {
            Ok(p) => { let _ = tx.send(json!({ "ev": "account.profile", "nick": p.nick, "fingerprint": p.fingerprint, "display_name": p.display_name })).await; }
            Err(e) => { let _ = tx.send(json!({ "ev": "account.notice", "error_code": e.code, "message": e.message })).await; }
        }
    }
}

/// Um por conexão de UI.
pub struct Service {
    /// frase recém-gerada, esperando o "anotei" da pessoa; só existe na memória e some ao confirmar ou cancelar
    pending_phrase: Arc<std::sync::Mutex<Option<String>>>,
    /// espelho da sincronização de conta (aberto sob demanda; troca quando a conta ou a identidade mudam)
    sync: Arc<std::sync::Mutex<Option<(String, String, crate::acctsync::SharedMirror)>>>,
    sync_lock: Arc<tokio::sync::Mutex<()>>,
    pair: super::pairing::Pairing,
    auto_sync: Option<JoinHandle<()>>,
    rt: Arc<Runtime>,
    tx: mpsc::Sender<Value>,
    flow: Option<JoinHandle<()>>,
    refresher: Option<JoinHandle<()>>,
}

fn base(rt: &Runtime, state: &str) -> Value {
    json!({ "ev": "account.state", "state": state, "configured": rt.acc.is_some(), "mock": rt.mock })
}
fn with(mut v: Value, extra: Value) -> Value {
    if let (Some(a), Some(b)) = (v.as_object_mut(), extra.as_object()) {
        for (k, x) in b {
            a.insert(k.clone(), x.clone());
        }
    }
    v
}
fn failed(rt: &Runtime, e: &AccountError) -> Value {
    with(base(rt, "signed_out"), json!({ "error_code": e.code, "message": e.message }))
}

/// Depois de entrar: avisa a UI e publica a chave pública da identidade P2P no perfil da conta.
async fn signed_in(rt: &Runtime, acc: &Accounts, tx: &mpsc::Sender<Value>, recovery: bool) {
    signed_in_ex(rt, acc, tx, recovery, true).await
}

/// Identificador desta instalação (UUID, o "peerId" que o livekit-token confere em profile_keys). Fica na pasta de dados.
pub fn install_id(dir: &std::path::Path) -> String {
    let p = dir.join("install-id");
    if let Ok(t) = std::fs::read_to_string(&p) {
        let t = t.trim();
        if uuid::Uuid::parse_str(t).is_ok() { return t.to_string(); }
    }
    let id = uuid::Uuid::new_v4().to_string();
    let _ = std::fs::create_dir_all(dir);
    let _ = std::fs::write(&p, &id);
    id
}
fn new_install_id(dir: &std::path::Path) -> String { let _ = std::fs::remove_file(dir.join("install-id")); install_id(dir) }
/// Nome e tipo deste aparelho para a lista "aparelhos ligados à conta". O app Android manda o modelo (`device.info`);
/// no PC vale o nome do computador (COMPUTERNAME, senão o comando `hostname`).
static DEVICE_INFO: std::sync::Mutex<(String, String)> = std::sync::Mutex::new((String::new(), String::new()));
pub fn set_device_info(kind: &str, name: &str) {
    let k = if kind == "mobile" { "mobile" } else { "desktop" };
    let n: String = name.trim().chars().take(64).collect();
    if let Ok(mut g) = DEVICE_INFO.lock() { *g = (k.to_string(), n); }
}
fn device_kind() -> String {
    let k = DEVICE_INFO.lock().map(|g| g.0.clone()).unwrap_or_default();
    if !k.is_empty() { k } else if cfg!(target_os = "android") { "mobile".into() } else { "desktop".into() }
}
fn host_name() -> String {
    for var in ["COMPUTERNAME", "HOSTNAME"] {
        let n = std::env::var(var).unwrap_or_default();
        if !n.trim().is_empty() { return n; }
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        if let Ok(o) = std::process::Command::new("hostname").creation_flags(0x0800_0000).output() {
            let n = String::from_utf8_lossy(&o.stdout).trim().to_string();
            if !n.is_empty() { return n; }
        }
    }
    String::new()
}
fn computer_name() -> String {
    let given = DEVICE_INFO.lock().map(|g| g.1.clone()).unwrap_or_default();
    let n = if !given.is_empty() { given } else { host_name() };
    let n: String = n.trim().chars().take(64).collect();
    if !n.is_empty() { n } else if device_kind() == "mobile" { "Celular".into() } else { "Este computador".into() }
}

/// Lista os computadores da conta para a UI. `remote=false`: o servidor ainda não tem a 0009 (a UI esconde o cartão).
async fn devices_event(rt: &Runtime, acc: &Accounts) -> Value {
    let current = install_id(&rt.data_dir);
    match acc.keys_list().await {
        Ok(d) => json!({ "ev": "account.devices", "remote": true, "current": current, "devices": d }),
        Err(_) => json!({ "ev": "account.devices", "remote": false, "current": current, "devices": [] }),
    }
}

async fn signed_in_ex(rt: &Runtime, acc: &Accounts, tx: &mpsc::Sender<Value>, recovery: bool, explicit: bool) {
    let Some(u) = acc.user() else { return };
    // troca de conta (entrou com outra por cima): nada da anterior fica à mostra nem em cache
    if let Some(prev) = acc.take_previous_id(&u.id) { avatar::clear(&rt.data_dir, &prev); }
    // foto: usa o cache se houver; baixa em segundo plano e avisa quando chegar. nick_hint: provisório, derivado do nome.
    let photo = avatar::cached(&rt.data_dir, &u.id);
    let _ = tx.send(with(base(rt, "signed_in"), json!({ "user": u, "recovery": recovery, "photo": photo, "nick_hint": avatar::nick_hint(&u.display_name), "age": acc.take_age_hint() }))).await;

    let id = match crate::ipc::load_or_create_identity(&rt.data_dir) {
        Ok(id) => id,
        Err(e) => {
            let _ = tx.send(json!({ "ev": "account.notice", "error_code": "identity", "message": format!("Identidade deste aparelho indisponível: {e}") })).await;
            return;
        }
    };
    let jwk = serde_json::to_value(id.public_jwk()).unwrap_or(Value::Null);   // só x/y públicos; o segredo nunca entra aqui
    // o nome e a foto que valem são os do perfil no servidor (a pessoa pode ter personalizado); sem perfil, os do provedor
    let mut photo_url = u.avatar_url.clone();
    match acc.publish_identity(jwk, &id.fingerprint()).await {
        Ok(p) => {
            acc.remember_name(&p.display_name);
            photo_url = p.avatar_url.clone().unwrap_or_default();
            let _ = tx.send(json!({ "ev": "account.profile", "nick": p.nick, "fingerprint": p.fingerprint, "display_name": p.display_name })).await;
            // liga este computador à conta (profile_keys): sem a 0009 no servidor, segue sem a lista de computadores
            let jwk = serde_json::to_value(id.public_jwk()).unwrap_or(Value::Null);
            let mut r = acc.key_register_kind(&install_id(&rt.data_dir), jwk.clone(), &computer_name(), &device_kind()).await;
            if matches!(&r, Err(e) if e.code == "key_revoked") && explicit {
                // entrou de novo de propósito neste computador: ele ganha uma instalação nova (a revogada continua revogada)
                r = acc.key_register_kind(&new_install_id(&rt.data_dir), jwk, &computer_name(), &device_kind()).await;
            }
            if let Err(e) = r {
                if e.code == "key_revoked" { let _ = tx.send(json!({ "ev": "account.notice", "error_code": e.code, "message": e.message })).await; }
            }
        }
        Err(e) => {
            let _ = tx.send(json!({ "ev": "account.notice", "error_code": e.code, "message": e.message })).await;
        }
    }
    refresh_photo(rt, &u.id, photo_url, tx).await;
}

/// Baixa a foto para o cache e avisa a UI; endereço vazio = sem foto (apaga o cache e a UI volta às iniciais).
async fn refresh_photo(rt: &Runtime, user_id: &str, url: String, tx: &mpsc::Sender<Value>) {
    let (dir, id) = (rt.data_dir.clone(), user_id.to_string());
    let path = tokio::task::spawn_blocking(move || {
        if url.is_empty() {
            avatar::clear(&dir, &id);
            return None;
        }
        avatar::cache(&dir, &id, &url).ok().or_else(|| avatar::cached(&dir, &id))
    }).await.ok().flatten();
    let _ = tx.send(json!({ "ev": "account.avatar", "path": path })).await;
}

/// Fotos dos amigos (PRF-03): baixa cada foto para o cache e avisa a UI com `friends.photos`. O cache vale enquanto o endereço
/// da foto no perfil for o mesmo (o envio muda o `?v=`): trocou a foto, baixa de novo; sem foto, apaga o cache e manda path null.
/// `ver` muda quando o arquivo é regravado (a UI recarrega a textura mesmo com o mesmo caminho). Falha de uma foto não atrapalha as outras.
async fn friend_photos(rt: &Runtime, friends: &[super::provider::Friend], tx: &mpsc::Sender<Value>) {
    let dir = rt.data_dir.clone();
    let todo: Vec<(String, String)> = friends.iter().filter(|f| f.state == "friend")
        .map(|f| (f.user_id.clone(), f.avatar_url.clone().unwrap_or_default())).collect();
    if todo.is_empty() { return; }
    let list = tokio::task::spawn_blocking(move || {
        todo.into_iter().filter_map(|(id, url)| {
            if url.is_empty() {
                // só avisa "sem foto" se havia uma em cache (evita evento à toa a cada atualização da lista)
                return avatar::cached(&dir, &id).map(|_| { avatar::clear(&dir, &id); json!({ "user_id": id, "path": Value::Null }) });
            }
            let same = avatar::cached(&dir, &id).is_some() && avatar::cached_url(&dir, &id).as_deref() == Some(url.as_str());
            let path = if same { avatar::cached(&dir, &id) } else { None }
                .or_else(|| avatar::cache(&dir, &id, &url).ok()).or_else(|| avatar::cached(&dir, &id))?;
            let ver = std::fs::metadata(&path).and_then(|m| m.modified()).ok()
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok()).map(|d| d.as_nanos() as u64).unwrap_or(0);
            Some(json!({ "user_id": id, "path": path, "ver": ver.to_string() }))
        }).collect::<Vec<Value>>()
    }).await.unwrap_or_default();
    if !list.is_empty() { let _ = tx.send(json!({ "ev": "friends.photos", "photos": list })).await; }
}

/// Situação da cópia: existe? é da identidade deste aparelho? Nunca inclui o pacote cifrado nem a frase.
async fn backup_state(rt: &Runtime, acc: &Accounts) -> Value {
    let local = crate::ipc::load_or_create_identity(&rt.data_dir).map(|i| i.fingerprint()).unwrap_or_default();
    match acc.backup_fetch().await {
        Ok(Some((blob, updated))) => json!({ "ev": "backup.state", "exists": true, "matches": blob.fingerprint == local, "updated_at": updated }),
        Ok(None) => json!({ "ev": "backup.state", "exists": false, "matches": false }),
        Err(e) => json!({ "ev": "backup.state", "exists": false, "matches": false, "error_code": e.code, "message": e.message }),
    }
}

/// Onde está o arquivo da frase (se há) e se ele ainda existe.
fn phrase_file_event(rt: &Runtime) -> Value {
    match super::phrasefile::recorded(&rt.data_dir) {
        Some(p) => json!({ "ev": "backup.file", "path": p.to_string_lossy(), "exists": p.exists() }),
        None => json!({ "ev": "backup.file", "path": "", "exists": false }),
    }
}

fn backup_result(op: &str, r: Result<&str, AccountError>) -> Value {
    match r {
        Ok(m) => json!({ "ev": "backup.result", "op": op, "ok": true, "message": m }),
        Err(e) => json!({ "ev": "backup.result", "op": op, "ok": false, "error_code": e.code, "message": e.message }),
    }
}

/// Falha de um comando já logado. Sessão derrubada (token expirado e sem renovação possível) vira "signed_out" para a UI
/// voltar à entrada; qualquer outra falha é só um aviso e a sessão continua.
fn notice(rt: &Runtime, e: &AccountError) -> Value {
    if e.is_auth() { failed(rt, e) } else { json!({ "ev": "account.notice", "error_code": e.code, "message": e.message }) }
}

fn profile_ev(p: &super::Profile, message: &str) -> Value {
    json!({ "ev": "account.profile", "nick": p.nick, "fingerprint": p.fingerprint, "display_name": p.display_name, "changed": true, "message": message })
}

impl Service {
    pub fn new(rt: Arc<Runtime>, tx: mpsc::Sender<Value>) -> Self {
        // renovação automática: acorda 60 s antes de o access token vencer; sessão inválida derruba o login na UI
        let refresher = rt.acc.clone().map(|acc| {
            let (rt2, tx2) = (rt.clone(), tx.clone());
            tokio::spawn(async move {
                loop {
                    match acc.refresh_in() {
                        None => tokio::time::sleep(Duration::from_secs(5)).await,
                        Some(secs) => {
                            tokio::time::sleep(Duration::from_secs(secs.max(1))).await;
                            match acc.access_token().await {
                                Ok(_) => {}
                                Err(e) if e.is_auth() => {
                                    if tx2.send(failed(&rt2, &e)).await.is_err() {
                                        return;
                                    }
                                }
                                Err(_) => tokio::time::sleep(Duration::from_secs(30)).await,
                            }
                        }
                    }
                }
            })
        });
        let sync: SyncSlot = Default::default();
        let sync_lock: Arc<tokio::sync::Mutex<()>> = Default::default();
        let auto = rt.acc.clone().map(|acc| tokio::spawn(auto_sync(rt.clone(), acc, sync.clone(), sync_lock.clone(), tx.clone())));
        Service { pair: Default::default(), auto_sync: auto, pending_phrase: Default::default(), sync, sync_lock, rt, tx, flow: None, refresher }
    }

    fn start_flow<F>(&mut self, what: Value, f: F)
    where
        F: std::future::Future<Output = ()> + Send + 'static,
    {
        if let Some(t) = self.flow.take() {
            t.abort();
        }
        let (tx, ev) = (self.tx.clone(), with(base(&self.rt, "busy"), what));
        self.flow = Some(tokio::spawn(async move {
            let _ = tx.send(ev).await;
            f.await;
        }));
    }

    /// Devolve true se o comando era deste módulo.
    pub fn command(&mut self, cmd: &str, v: &Value) -> bool {
        if !(cmd.starts_with("account.") || cmd.starts_with("pair.") || cmd.starts_with("backup.") || cmd.starts_with("friends.") || cmd.starts_with("report.") || cmd.starts_with("group.invite.") || cmd.starts_with("import.") || cmd.starts_with("sync.") || cmd == "local.credentials") {
            return false;
        }
        let (rt, tx) = (self.rt.clone(), self.tx.clone());
        let s = |k: &str| v[k].as_str().unwrap_or("").to_string();
        if cmd == "account.device_info" {
            // o app diz o tipo e o nome do aparelho ("mobile", "Samsung SM-S731B") antes de entrar na conta
            set_device_info(&s("kind"), &s("name"));
            return true;
        }
        let Some(acc) = rt.acc.clone() else {
            let ev = with(base(&rt, "signed_out"), json!({ "error_code": "not_configured", "message": rt.reason }));
            tokio::spawn(async move {
                let _ = tx.send(ev).await;
            });
            return true;
        };
        match cmd {
            "account.status" => self.start_flow(json!({ "what": "restore" }), async move {
                match acc.restore().await {
                    Ok(Some(_)) => signed_in_ex(&rt, &acc, &tx, false, false).await,
                    Ok(None) => { let _ = tx.send(base(&rt, "signed_out")).await; }
                    Err(e) => { let _ = tx.send(failed(&rt, &e)).await; }
                }
            }),
            "account.oauth" => {
                let Some(p) = OAuthProvider::parse(&s("provider")) else { return true };
                self.start_flow(json!({ "what": "oauth", "provider": p.as_str() }), async move {
                    #[cfg(target_os = "android")]
                    {
                        let tx2 = tx.clone();
                        tokio::spawn(async move {
                            for _ in 0..300 {
                                let pending = super::PENDING_URL.lock().unwrap().take();
                                if let Some(u) = pending {
                                    log::info!("login: enviando account.open_url para a Activity");
                                    let _ = tx2.send(json!({ "ev": "account.open_url", "url": u })).await;
                                    return;
                                }
                                tokio::time::sleep(std::time::Duration::from_millis(100)).await;
                            }
                            log::error!("login: a URL de entrada não ficou pronta em 30 s");
                        });
                    }
                    match acc.sign_in_oauth(p).await {
                        Ok(_) => signed_in(&rt, &acc, &tx, false).await,
                        Err(e) => {
                            #[cfg(target_os = "android")]
                            log::error!("login: falhou ({}): {}", e.code, e.message);
                            let _ = tx.send(failed(&rt, &e)).await;
                        }
                    }
                })
            }
            "account.signin_idtoken" => {
                let Some(p) = OAuthProvider::parse(&s("provider")) else { return true };
                let (tok, nonce) = (s("id_token"), s("nonce"));
                self.start_flow(json!({ "what": "oauth", "provider": p.as_str() }), async move {
                    match acc.sign_in_id_token(p, &tok, &nonce).await {
                        Ok(_) => signed_in(&rt, &acc, &tx, false).await,
                        Err(e) => { let _ = tx.send(failed(&rt, &e)).await; }
                    }
                })
            }
            "account.login" => {
                let (email, pw) = (s("email"), s("password"));
                self.start_flow(json!({ "what": "login" }), async move {
                    match acc.sign_in_password(&email, &pw).await {
                        Ok(_) => signed_in(&rt, &acc, &tx, false).await,
                        Err(e) => { let _ = tx.send(failed(&rt, &e)).await; }
                    }
                })
            }
            "account.signup" => {
                let (email, pw, name) = (s("email"), s("password"), s("name"));
                self.start_flow(json!({ "what": "signup" }), async move {
                    match acc.sign_up(&email, &pw, &name).await {
                        Ok(SignUpOutcome::SignedIn(_)) => signed_in(&rt, &acc, &tx, false).await,
                        Ok(SignUpOutcome::ConfirmEmail(w)) => {
                            let _ = tx.send(with(base(&rt, "email_sent"), json!({ "kind": "signup", "email": email.trim() }))).await;
                            match acc.finish_email(w).await {
                                Ok(_) => signed_in(&rt, &acc, &tx, false).await,
                                // o prazo do link neste computador acabou: a conta continua criada; basta entrar depois de confirmar
                                Err(e) if e.code == "timeout" => { let _ = tx.send(base(&rt, "signed_out")).await; }
                                Err(e) => { let _ = tx.send(failed(&rt, &e)).await; }
                            }
                        }
                        Err(e) => { let _ = tx.send(failed(&rt, &e)).await; }
                    }
                })
            }
            "account.recover" => {
                let email = s("email");
                self.start_flow(json!({ "what": "recover" }), async move {
                    match acc.recover(&email).await {
                        Ok(w) => {
                            let _ = tx.send(with(base(&rt, "email_sent"), json!({ "kind": "recovery", "email": email.trim() }))).await;
                            match acc.finish_email(w).await {
                                Ok(_) => signed_in(&rt, &acc, &tx, true).await,
                                Err(e) if e.code == "timeout" => { let _ = tx.send(base(&rt, "signed_out")).await; }
                                Err(e) => { let _ = tx.send(failed(&rt, &e)).await; }
                            }
                        }
                        Err(e) => { let _ = tx.send(failed(&rt, &e)).await; }
                    }
                })
            }
            "account.code" => {
                // código do e-mail: substitui a espera pelo link (start_flow aborta a espera anterior)
                let (email, code) = (s("email"), s("code"));
                let recovery = s("kind") == "recovery";
                self.start_flow(json!({ "what": "code" }), async move {
                    match acc.verify_code(&email, &code, if recovery { CodeKind::Recovery } else { CodeKind::Signup }).await {
                        Ok(_) => signed_in(&rt, &acc, &tx, recovery).await,
                        Err(e) => { let _ = tx.send(with(base(&rt, "email_sent"), json!({ "kind": if recovery { "recovery" } else { "signup" }, "email": email.trim(), "error_code": e.code, "message": e.message }))).await; }
                    }
                })
            }
            "account.cancel" => {
                if let Some(t) = self.flow.take() {
                    t.abort();
                }
                tokio::spawn(async move {
                    let ev = match acc.user() {
                        Some(u) => with(base(&rt, "signed_in"), json!({ "user": u })),
                        None => with(base(&rt, "signed_out"), json!({ "error_code": "cancelled", "message": "Login cancelado." })),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "account.logout" => {
                if let Some(t) = self.flow.take() {
                    t.abort();
                }
                tokio::spawn(async move {
                    if let Some(u) = acc.user() {
                        avatar::clear(&rt.data_dir, &u.id);   // sair apaga também a foto guardada
                    }
                    acc.sign_out().await;
                    let _ = tx.send(base(&rt, "signed_out")).await;
                });
            }
            "account.logout_others" => {
                tokio::spawn(async move {
                    let ev = match acc.sign_out_others().await {
                        Ok(()) => json!({ "ev": "account.others", "ok": true, "message": "Pronto: a conta foi desconectada dos outros computadores. Este continua conectado." }),
                        Err(e) if e.is_auth() => failed(&rt, &e),
                        Err(e) => json!({ "ev": "account.others", "ok": false, "error_code": e.code, "message": e.message }),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "account.password" => {
                let pw = s("password");
                tokio::spawn(async move {
                    let ev = match acc.set_password(&pw).await {
                        Ok(()) => json!({ "ev": "account.password", "ok": true, "message": "Senha alterada." }),
                        Err(e) => json!({ "ev": "account.password", "ok": false, "error_code": e.code, "message": e.message }),
                    };
                    let dropped = matches!(&ev["error_code"], Value::String(c) if c == "session_expired");
                    let _ = tx.send(ev).await;
                    if dropped { let _ = tx.send(failed(&rt, &AccountError::session_expired())).await; }
                });
            }
            "account.nick" => {
                let nick = s("nick");
                tokio::spawn(async move {
                    let ev = match acc.set_nick(&nick).await {
                        Ok(p) => json!({ "ev": "account.profile", "nick": p.nick, "fingerprint": p.fingerprint, "display_name": p.display_name, "changed": true }),
                        Err(e) => notice(&rt, &e),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "account.name" => {
                let name = s("name");
                tokio::spawn(async move {
                    let ev = match acc.set_display_name(&name).await {
                        Ok(p) => profile_ev(&p, "Nome alterado."),
                        Err(e) => notice(&rt, &e),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "account.photo" | "account.photo_reset" => {
                let (reset, path) = (cmd == "account.photo_reset", PathBuf::from(s("path")));
                tokio::spawn(async move {
                    let Some(u) = acc.user() else { return };
                    let r = if reset {
                        acc.reset_photo().await.map(|p| (p, None))
                    } else {
                        match tokio::task::spawn_blocking(move || avatar::prepare(&path)).await.unwrap_or_else(|_| Err(AccountError::new("avatar", "Não foi possível preparar a imagem."))) {
                            Ok(jpeg) => acc.set_photo(jpeg.clone()).await.map(|p| (p, Some(jpeg))),
                            Err(e) => Err(e),
                        }
                    };
                    match r {
                        Ok((p, Some(jpeg))) => {
                            // a foto enviada vai direto para o cache: aparece na hora, sem baixar de volta
                            let path = avatar::store(&rt.data_dir, &u.id, &jpeg).ok();
                            let _ = tx.send(json!({ "ev": "account.avatar", "path": path })).await;
                            let _ = tx.send(profile_ev(&p, "Foto alterada.")).await;
                        }
                        Ok((p, None)) => {
                            refresh_photo(&rt, &u.id, p.avatar_url.clone().unwrap_or_default(), &tx).await;
                            let _ = tx.send(profile_ev(&p, "Voltamos para a foto da sua conta.")).await;
                        }
                        Err(e) => {
                            let _ = tx.send(notice(&rt, &e)).await;
                        }
                    }
                });
            }
            c if c.starts_with("sync.") => {
                let (slot, data_dir, lock) = (self.sync.clone(), rt.data_dir.clone(), self.sync_lock.clone());
                let cmd = c.to_string();
                let fail = move |e: AccountError, tx: mpsc::Sender<Value>, rt: Arc<Runtime>| async move {
                    let _ = tx.send(json!({ "ev": "sync.result", "ok": false, "error_code": e.code, "message": e.message })).await;
                    if e.is_auth() { let _ = tx.send(failed(&rt, &AccountError::session_expired())).await; }
                };
                if cmd.contains(".put") || cmd == "sync.group.delete" {
                    // registro imediato (mantém a ordem dos comandos); só a falha vira evento
                    if let Err(e) = sync_put(&cmd, v, &acc, &slot, &data_dir) { tokio::spawn(fail(e, tx, rt)); }
                } else {
                    tokio::spawn(async move {
                        let _g = lock.lock().await;   // uma sincronização por vez
                        if let Err(e) = sync_command(&cmd, &acc, &slot, &data_dir, &tx).await { fail(e, tx.clone(), rt.clone()).await; }
                    });
                }
            }
            // "Ligar celular" (0017; docs/plans/ligar-celular-qr.md). Computador: pair.create / pair.approve {id, ok} / pair.cancel. Celular: pair.scan {text} / pair.request {code, name} / pair.cancel_phone.
            "pair.create" => { let (p, dd) = (self.pair.clone(), rt.data_dir.clone()); tokio::spawn(async move { p.create(acc, dd, tx).await }); }
            "pair.approve" => { let (p, dd, id, yes) = (self.pair.clone(), rt.data_dir.clone(), s("id"), v["ok"].as_bool().unwrap_or(false)); tokio::spawn(async move { p.approve(acc, dd, tx, &id, yes).await }); }
            "pair.cancel" => { let p = self.pair.clone(); tokio::spawn(async move { p.cancel(acc, tx).await }); }
            "pair.cancel_phone" => self.pair.cancel_phone(),
            "pair.scan" | "pair.request" => {
                let (p, dd, text, code, name) = (self.pair.clone(), rt.data_dir.clone(), s("text"), s("code"), s("name"));
                let scan = cmd == "pair.scan";
                tokio::spawn(async move {
                    let fp = if scan { p.scan(acc.clone(), dd.clone(), tx.clone(), &text).await } else { p.request(acc.clone(), dd.clone(), tx.clone(), &code, &name).await };
                    if let Some(fp) = fp { identity_adopted(&acc, &dd, &tx, &fp).await; }
                });
            }
            "backup.status" => {
                tokio::spawn(async move {
                    let _ = tx.send(backup_state(&rt, &acc).await).await;
                });
            }
            "backup.create" => {
                // gera a frase e mostra UMA vez; nada vai ao servidor antes do "anotei" (backup.confirm)
                let phrase = backup::new_phrase();
                *self.pending_phrase.lock().unwrap() = Some(phrase.clone());
                tokio::spawn(async move {
                    let words: Vec<&str> = phrase.split(' ').collect();
                    let _ = tx.send(json!({ "ev": "backup.phrase", "words": words })).await;
                });
            }
            "backup.cancel" => {
                *self.pending_phrase.lock().unwrap() = None;
            }
            "backup.confirm" => {
                let phrase = self.pending_phrase.lock().unwrap().take();
                tokio::spawn(async move {
                    let r = match (phrase, crate::ipc::load_or_create_identity(&rt.data_dir)) {
                        (Some(ph), Ok(id)) => {
                            let r = acc.backup_save(&id, &ph).await.map(|_| ());
                            // frase trocada: o arquivo local (se existir) passa a ter a frase nova
                            if r.is_ok() {
                                if let Some(p) = super::phrasefile::recorded(&rt.data_dir) { if p.exists() { let _ = super::phrasefile::rewrite(&p, &ph, &id.fingerprint()); } }
                                super::phrasefile::mark_auto_done(&rt.data_dir);
                            }
                            r
                        }
                        (None, _) => Err(AccountError::new("backup", "A frase expirou. Gere uma nova.")),
                        (_, Err(_)) => Err(AccountError::new("backup", "Identidade deste aparelho indisponível.")),
                    };
                    let dropped = matches!(&r, Err(e) if e.is_auth());
                    let _ = tx.send(backup_result("save", r.map(|_| "Cópia de segurança guardada. Só a sua frase consegue abri-la."))).await;
                    if dropped { let _ = tx.send(failed(&rt, &AccountError::session_expired())).await; return; }
                    let _ = tx.send(backup_state(&rt, &acc).await).await;
                });
            }
            "backup.restore" => {
                let phrase = s("phrase");
                tokio::spawn(async move {
                    let r: Result<String, AccountError> = async {
                        let id = acc.backup_open(&phrase).await?;
                        crate::ipc::install_identity(&rt.data_dir, &id).map_err(|_| AccountError::new("backup", "Não foi possível gravar a identidade neste computador."))?;
                        Ok(id.fingerprint())
                    }.await;
                    match r {
                        Ok(fp) => {
                            // a identidade deste aparelho mudou: a UI reabre a sessão P2P e o perfil passa a anunciar a chave recuperada
                            let _ = tx.send(json!({ "ev": "identity.changed", "fingerprint": fp })).await;
                            if let Ok(id) = crate::ipc::load_or_create_identity(&rt.data_dir) {
                                let jwk = serde_json::to_value(id.public_jwk()).unwrap_or(Value::Null);
                                match acc.publish_identity(jwk, &id.fingerprint()).await {
                                    Ok(p) => { let _ = tx.send(json!({ "ev": "account.profile", "nick": p.nick, "fingerprint": p.fingerprint, "display_name": p.display_name })).await; }
                                    Err(e) => { let _ = tx.send(json!({ "ev": "account.notice", "error_code": e.code, "message": e.message })).await; }
                                }
                            }
                            let _ = tx.send(backup_result("restore", Ok("Identidade recuperada neste computador."))).await;
                        }
                        Err(e) => {
                            let dropped = e.is_auth();
                            let _ = tx.send(backup_result("restore", Err(e))).await;
                            if dropped { let _ = tx.send(failed(&rt, &AccountError::session_expired())).await; return; }
                        }
                    }
                    let _ = tx.send(backup_state(&rt, &acc).await).await;
                });
            }
            // Frase automática (só desktop): sem cópia na nuvem e sem arquivo, gera a frase, guarda o arquivo legível em <dir>\Briks
            // e só então envia a cópia cifrada. A frase nunca vai ao servidor em texto.
            "backup.auto" => {
                let dir = PathBuf::from(s("dir"));
                tokio::spawn(async move {
                    let r: Result<Option<(PathBuf, String)>, AccountError> = async {
                        if super::phrasefile::auto_done(&rt.data_dir) { return Ok(None); }
                        if let Some(p) = super::phrasefile::recorded(&rt.data_dir) { if p.exists() { return Ok(None); } }
                        if dir.as_os_str().is_empty() { return Ok(None); }
                        if acc.backup_fetch().await?.is_some() { return Ok(None); }   // já existe cópia (desta ou de outra identidade): nunca sobrescrever
                        let id = crate::ipc::load_or_create_identity(&rt.data_dir).map_err(|_| AccountError::new("backup", "Identidade deste aparelho indisponível."))?;
                        let phrase = backup::new_phrase();
                        let path = super::phrasefile::write_new(&rt.data_dir, &dir, &phrase, &id.fingerprint())
                            .map_err(|_| AccountError::new("backup_file", "Não foi possível gravar o arquivo da frase de recuperação."))?;
                        if let Err(e) = acc.backup_save(&id, &phrase).await {   // sem a cópia na nuvem o arquivo não serve: desfaz
                            let _ = std::fs::remove_file(&path); super::phrasefile::forget(&rt.data_dir);
                            return Err(e);
                        }
                        super::phrasefile::mark_auto_done(&rt.data_dir);
                        Ok(Some((path, phrase)))
                    }.await;
                    match r {
                        Ok(Some((path, phrase))) => {
                            let words: Vec<&str> = phrase.split(' ').collect();
                            let _ = tx.send(json!({ "ev": "backup.auto", "path": path.to_string_lossy(), "words": words })).await;
                            let _ = tx.send(backup_state(&rt, &acc).await).await;
                        }
                        Ok(None) => { let _ = tx.send(phrase_file_event(&rt)).await; }
                        Err(e) => { let _ = tx.send(json!({ "ev": "backup.result", "op": "auto", "ok": false, "error_code": e.code, "message": e.message })).await; }
                    }
                });
            }
            "backup.file.status" => { let _ = self.tx.try_send(phrase_file_event(&self.rt)); }
            "backup.file.show" => {
                let ev = match super::phrasefile::recorded(&self.rt.data_dir).and_then(|p| super::phrasefile::read_words(&p)) {
                    Some(w) => json!({ "ev": "backup.file.words", "words": w }),
                    None => json!({ "ev": "backup.result", "op": "file", "ok": false, "error_code": "backup_file", "message": "O arquivo da frase não foi encontrado (foi movido ou apagado)." }),
                };
                let _ = self.tx.try_send(ev);
            }
            "backup.file.delete" => {
                if let Some(p) = super::phrasefile::recorded(&self.rt.data_dir) { let _ = std::fs::remove_file(p); }
                super::phrasefile::forget(&self.rt.data_dir);
                let _ = self.tx.try_send(phrase_file_event(&self.rt));
            }
            "backup.delete" => {
                super::phrasefile::mark_auto_done(&rt.data_dir);   // o usuário apagou a cópia de propósito: não recriar sozinho
                tokio::spawn(async move {
                    let r = acc.backup_delete().await;
                    let _ = tx.send(backup_result("delete", r.map(|_| "Cópia de segurança apagada do servidor."))).await;
                    let _ = tx.send(backup_state(&rt, &acc).await).await;
                });
            }
            "account.devices" => {
                tokio::spawn(async move { let _ = tx.send(devices_event(&rt, &acc).await).await; });
            }
            "account.device_revoke" => {
                // revoga um computador da conta (nunca o atual: para sair deste, a pessoa usa Sair); o livekit-token passa a recusar esse peerId
                let peer = s("peer_id");
                tokio::spawn(async move {
                    let ev = if peer.is_empty() || peer == install_id(&rt.data_dir) {
                        json!({ "ev": "account.device_result", "ok": false, "peer_id": peer, "error_code": "current", "message": "Este é o computador em uso. Para desligá-lo da conta, use Sair." })
                    } else {
                        match acc.key_revoke(&peer).await {
                            Ok(_) => json!({ "ev": "account.device_result", "ok": true, "peer_id": peer, "message": "Computador desconectado da conta." }),
                            Err(e) => json!({ "ev": "account.device_result", "ok": false, "peer_id": peer, "error_code": e.code, "message": e.message }),
                        }
                    };
                    let _ = tx.send(ev).await;
                    let _ = tx.send(devices_event(&rt, &acc).await).await;
                });
            }
            "friends.lookup" => {
                // busca exata por @nick (0008) para convidar para grupo; evento friends.lookup {ok, hit | error_code, message, nick}
                let nick = s("nick");
                tokio::spawn(async move {
                    let ev = match acc.nick_lookup(&nick).await {
                        Ok(h) => json!({ "ev": "friends.lookup", "ok": true, "nick": nick, "hit": h }),
                        Err(e) => json!({ "ev": "friends.lookup", "ok": false, "nick": nick, "error_code": e.code, "message": e.message }),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "group.invite.short" => {
                // código curto (0010): `package` = convite longo já assinado; evento group.invite.short {ok, code, expires_in_hours | error_code, message}
                let pkg = s("package");
                tokio::spawn(async move {
                    let ev = match acc.group_invite_create(&pkg, 24, 10).await {
                        Ok(v) => json!({ "ev": "group.invite.short", "ok": true, "code": v["code"], "expires_in_hours": v["expires_in_hours"], "max_uses": v["max_uses"] }),
                        Err(e) => json!({ "ev": "group.invite.short", "ok": false, "error_code": e.code, "message": e.message }),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "group.invite.resolve" => {
                // resolve o código curto para o convite longo; evento group.invite.resolve {ok, package, tag | error_code, message}: o app confere a assinatura
                let code = s("code"); let tag = s("tag");
                tokio::spawn(async move {
                    let ev = match acc.group_invite_lookup(&code).await {
                        Ok(p) => json!({ "ev": "group.invite.resolve", "ok": true, "package": p, "tag": tag }),
                        Err(e) => json!({ "ev": "group.invite.resolve", "ok": false, "error_code": e.code, "message": e.message, "tag": tag }),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "account.status.set" => {
                // status personalizado (0012): {status, emoji, ttl_s}. Sem a RPC nova só o texto sobe; sem nenhuma, `server_not_ready` e a UI segue só com o balão local/P2P
                let (status, emoji, ttl) = (s("status"), s("emoji"), v["ttl_s"].as_u64().unwrap_or(0) as u32);
                tokio::spawn(async move {
                    let ev = match acc.set_status(&status, &emoji, ttl).await {
                        Ok(()) => json!({ "ev": "account.status", "ok": true }),
                        Err(e) => json!({ "ev": "account.status", "ok": false, "error_code": e.code, "message": e.message }),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "presence.beat" | "presence.friends" | "presence.clear" => {
                // batimento de presença (0007): o app manda a cada ~60 s; sem a RPC (`server_not_ready`) remote=false e a UI usa só "na chamada"
                let (cmd, invisible) = (cmd.to_string(), v["invisible"].as_bool().unwrap_or(false));
                // 0015: cada aparelho bate por si ("desktop" por padrão: clientes antigos não mandam o campo)
                let (device, device_id): (String, String) = (if v["device"].as_str() == Some("mobile") { "mobile".into() } else { "desktop".into() }, v["device_id"].as_str().unwrap_or("").chars().take(64).collect());
                tokio::spawn(async move {
                    let r = match cmd.as_str() {
                        "presence.beat" => acc.presence_beat(invisible, &device, &device_id).await,
                        "presence.clear" => { let _ = acc.presence_clear(&device, &device_id).await; return; }
                        _ => Ok(()),
                    };
                    let list = match r {
                        Ok(_) => acc.presence_friends().await,
                        Err(e) => Err(e),
                    };
                    let ev = match list {
                        Ok(l) => json!({ "ev": "presence.list", "remote": true, "friends": l }),
                        Err(e) if e.code == "server_not_ready" => json!({ "ev": "presence.list", "remote": false, "friends": [] }),
                        Err(_) => return,   // falha de rede: mantém o que já se sabia; o próximo batimento tenta de novo
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "report.submit" => {
                // denúncia (0013): o quadro da transmissão (se houver) vira JPEG aqui; sem a RPC no servidor, a UI mantém só o registro local
                let (report, frame) = (super::provider::Report { fp: s("fp"), name: s("name"), reason: s("reason"), room: s("room") }, s("frame"));
                tokio::spawn(async move {
                    let evidence = if frame.is_empty() { None } else {
                        let f = std::path::PathBuf::from(frame);
                        tokio::task::spawn_blocking(move || super::evidence::jpeg_from_frame_file(&f)).await.ok().flatten()
                    };
                    let has = evidence.is_some();
                    let ev = match acc.report_submit(report, evidence).await {
                        Ok(()) => json!({ "ev": "report.result", "ok": true, "evidence": has }),
                        Err(e) => json!({ "ev": "report.result", "ok": false, "error_code": e.code, "message": e.message }),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "friends.block" | "friends.unblock" | "friends.blocks" => {
                // bloqueio no servidor (0006). Sem a RPC (`server_not_ready`) a UI segue com a lista local: remote=false
                let (cmd, user) = (cmd.to_string(), s("user_id"));
                tokio::spawn(async move {
                    let r = match cmd.as_str() {
                        "friends.block" => acc.friend_block(&user).await.map(|_| ()),
                        "friends.unblock" => acc.friend_unblock(&user).await.map(|_| ()),
                        _ => Ok(()),
                    };
                    let remote = match &r { Ok(_) => true, Err(e) if e.code == "server_not_ready" => false, Err(e) => {
                        let _ = tx.send(json!({ "ev": "friends.result", "ok": false, "error_code": e.code, "message": e.message })).await;
                        return;
                    } };
                    let list = if remote { acc.blocks().await.ok() } else { None };
                    let remote = remote && list.is_some();
                    let _ = tx.send(json!({ "ev": "friends.blocks", "remote": remote, "blocks": list.unwrap_or_default() })).await;
                    if remote && cmd != "friends.blocks" {
                        if let Ok(f) = acc.friends().await { let _ = tx.send(json!({ "ev": "friends.list", "friends": f })).await; friend_photos(&rt, &f, &tx).await; }
                    }
                });
            }
            "friends.list" | "friends.request" | "friends.respond" | "friends.remove" => {
                let (cmd, nick, req, user, accept) = (cmd.to_string(), s("nick"), s("request_id"), s("user_id"), v["accept"].as_bool().unwrap_or(true));
                tokio::spawn(async move {
                    let r = match cmd.as_str() {
                        "friends.request" => acc.friend_request(&nick).await.map(|_| "Pedido enviado."),
                        "friends.respond" => acc.friend_respond(&req, accept).await.map(|_| if accept { "Agora vocês são amigos." } else { "Pedido recusado." }),
                        "friends.remove" => acc.friend_remove(&user).await.map(|_| "Amizade desfeita."),
                        _ => Ok(""),
                    };
                    match r {
                        Ok(m) if !m.is_empty() => { let _ = tx.send(json!({ "ev": "friends.result", "ok": true, "message": m })).await; }
                        Err(e) => {
                            let _ = tx.send(json!({ "ev": "friends.result", "ok": false, "error_code": e.code, "message": e.message })).await;
                            if e.is_auth() { let _ = tx.send(failed(&rt, &e)).await; }
                            return;
                        }
                        _ => {}
                    }
                    match acc.friends().await {
                        Ok(f) => {
                            let _ = tx.send(json!({ "ev": "friends.list", "friends": f })).await;
                            // 1.4.2: avisa a OUTRA pessoa (toque sem dados na caixa de chegada dela) para atualizar a lista na hora, sem esperar o poll de 30 s
                            if cmd != "friends.list" {
                                let nk = nick.trim().trim_start_matches('@').to_lowercase();
                                let target = match cmd.as_str() {
                                    "friends.request" => f.iter().find(|x| x.nick.to_lowercase() == nk).map(|x| x.user_id.clone()),
                                    "friends.respond" => f.iter().find(|x| x.request_id.as_deref() == Some(req.as_str())).map(|x| x.user_id.clone()),
                                    _ => Some(user.clone()),
                                };
                                if let Some(t) = target.filter(|t| !t.is_empty()) { let _ = tx.send(json!({ "ev": "friends.poke_out", "user_id": t })).await; }
                            }
                            friend_photos(&rt, &f, &tx).await;
                        }
                        Err(e) => {
                            let _ = tx.send(json!({ "ev": "friends.result", "ok": false, "error_code": e.code, "message": e.message })).await;
                            if e.is_auth() { let _ = tx.send(failed(&rt, &e)).await; }
                        }
                    }
                });
            }
            "local.credentials" => {
                tokio::spawn(async move {
                    let ev = match (acc.local_credentials(), acc.user()) {
                        (Ok((email, password)), Some(u)) => json!({ "ev": "local.credentials", "email": email, "password": password, "name": u.display_name }),
                        (Err(e), _) => json!({ "ev": "account.notice", "error_code": e.code, "message": e.message }),
                        _ => json!({ "ev": "account.notice", "error_code": "session_expired", "message": "Entre na conta primeiro." }),
                    };
                    let _ = tx.send(ev).await;
                });
            }
            "import.probe" | "import.apply" => {
                let apply = cmd == "import.apply";
                tokio::spawn(async move {
                    let src = std::env::var("BRIKS_IMPORT_SOURCE").map(PathBuf::from).unwrap_or_else(|_| crate::import::default_source());
                    let dest = rt.data_dir.clone();
                    let creds = acc.local_credentials();
                    let r = tokio::task::spawn_blocking(move || -> Value {
                        if !apply {
                            return legacy::probe(&src, &dest);
                        }
                        match creds {
                            Ok((email, _)) => legacy::apply(&src, &dest, &email).unwrap_or_else(|e| json!({ "state": "error", "message": e.to_string() })),
                            Err(e) => json!({ "state": "error", "message": e.message }),
                        }
                    }).await.unwrap_or_else(|_| json!({ "state": "error", "message": "Falha interna na importação." }));
                    let _ = tx.send(with(json!({ "ev": "import.result", "applied": apply }), r)).await;
                });
            }
            _ => {}
        }
        true
    }
}

impl Drop for Service {
    fn drop(&mut self) {
        if let Some(t) = self.flow.take() {
            t.abort();
        }
        if let Some(t) = self.refresher.take() {
            t.abort();
        }
        if let Some(t) = self.auto_sync.take() {
            t.abort();
        }
    }
}
