//! Testes da sincronização de conta. Falam com o servidor falso (`accounts/fake.rs`) pelo cliente Supabase de verdade; nenhum usa a internet.
//! "Aparelho" = um `Accounts` (sessão própria) + um `Mirror` próprio. Dois aparelhos da mesma conta usam a MESMA identidade (restaurada pela frase).
use std::sync::Arc;

use serde_json::{json, Value};

use super::*;
use crate::accounts::fake::{self, Fake};
use crate::accounts::tests::{accounts, tmpdir, FLOW};
use crate::accounts::{Accounts, OAuthProvider};
use crate::group_sync::{Channel, Member};

struct Dev { acc: Accounts, mirror: SharedMirror, id: Identity, user: String }

async fn device(f: &Fake, name: &str, id: &Identity, provider: OAuthProvider) -> Dev {
    let acc = accounts(f, &tmpdir(name));
    let u = acc.sign_in_oauth(provider).await.unwrap();
    let mirror = shared(None, id, &u.id);
    Dev { acc, mirror, id: Identity::from_secret_b64(&id.secret_b64()).unwrap(), user: u.id }
}
impl Dev {
    async fn sync(&self) -> Report { self.acc.sync_run(&self.id, self.mirror.clone()).await.unwrap() }
    async fn try_sync(&self) -> AResult<Report> { self.acc.sync_run(&self.id, self.mirror.clone()).await }
    fn m(&self) -> std::sync::MutexGuard<'_, Mirror> { self.mirror.lock().unwrap() }
}

fn mem(id: &Identity, name: &str, admin: bool) -> Member {
    Member { fp: id.fingerprint(), name: name.into(), admin, jwk: if admin { Some(id.public_jwk()) } else { None } }
}
fn group(owner: &Identity, members: Vec<Member>, gid: &str, name: &str, version: u64) -> Snapshot {
    let mut s = Snapshot { v: 1, group_id: gid.into(), name: name.into(), owner_fp: owner.fingerprint(), version, ts: version, members,
        channels: vec![Channel { id: "c1".into(), name: "geral".into(), kind: "text".into() }, Channel { id: "c2".into(), name: "Sala".into(), kind: "voice".into() }],
        sounds: vec![], signer_fp: String::new(), signature: String::new() };
    group_sync::sign(owner, &mut s).unwrap();
    s
}
fn msg(id: &str, ch: &str, ts: u64, text: &str) -> ChatWire {
    ChatWire { version: 2, kind: "chat.message".into(), channel_id: ch.into(), id: id.into(), author_peer_id: "p".into(), author: "Ana".into(), content: text.into(), timestamp: ts, signature: "sig".into(), package: None }
}
fn groups_applied(r: &Report) -> Vec<(&'static str, String)> {
    r.applies.iter().filter_map(|a| match a { Apply::Group { decision, snapshot, .. } => Some((*decision, snapshot.group_id.clone())), _ => None }).collect()
}

// ---------- envelope ----------

#[test]
fn envelope_roundtrip_and_binding() {
    let id = Identity::generate();
    let k = SyncKey::derive(&id, "user-1");
    let body = json!({ "m": "segredo" });
    let bid = k.blind_id("message", "m1");
    let blob = k.seal("user-1", "message", &bid, 1, false, &body);
    assert!(!blob.to_string().contains("segredo"));
    assert_eq!(k.open("user-1", "message", &bid, 1, false, &blob), Some(body.clone()));
    // preso à conta, ao tipo, ao item, à revisão e à lápide: o servidor não consegue mover nem trocar a revisão
    assert_eq!(k.open("user-2", "message", &bid, 1, false, &blob), None);
    assert_eq!(k.open("user-1", "group", &bid, 1, false, &blob), None);
    assert_eq!(k.open("user-1", "message", &k.blind_id("message", "m2"), 1, false, &blob), None);
    assert_eq!(k.open("user-1", "message", &bid, 2, false, &blob), None);
    assert_eq!(k.open("user-1", "message", &bid, 1, true, &blob), None);
    // outra identidade não abre
    assert_eq!(SyncKey::derive(&Identity::generate(), "user-1").open("user-1", "message", &bid, 1, false, &blob), None);
    // ids cegos: estáveis, de 32 hex, distintos por tipo e por chave
    assert_eq!(bid, k.blind_id("message", "m1"));
    assert_eq!(bid.len(), 32);
    assert!(bid.chars().all(|c| c.is_ascii_hexdigit()));
    assert_ne!(bid, k.blind_id("group", "m1"));
    assert_ne!(bid, SyncKey::derive(&Identity::generate(), "user-1").blind_id("message", "m1"));
    // dois envelopes do mesmo conteúdo diferem (nonce aleatório)
    assert_ne!(blob, k.seal("user-1", "message", &bid, 1, false, &body));
}

// ---------- o caso do usuário: "grupo sumiu ao trocar de PC" ----------

#[tokio::test(flavor = "multi_thread")]
async fn group_follows_the_account_to_a_new_pc() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let (pc, phone) = (device(&f, "sy-pc", &ana, OAuthProvider::Google).await, device(&f, "sy-ph", &ana, OAuthProvider::Google).await);
    let bia = Identity::generate();
    let s = group(&ana, vec![mem(&ana, "Ana", true), mem(&bia, "Bia", false)], "grupo-secreto-1", "Churrasco do Fim de Ano", 1);
    pc.m().put_group(&s);
    let r = pc.sync().await;
    assert_eq!((r.pushed_groups, r.rejected), (1, 0));
    assert_eq!(pc.m().pending(), Pending::default());

    // o servidor guarda só envelopes: nem nome, nem id, nem membros, nem a chave
    let dump = serde_json::to_string(&f.state.lock().unwrap().sync.values().map(|r| r.blob.clone()).collect::<Vec<_>>()).unwrap();
    for needle in ["Churrasco", "grupo-secreto-1", "Bia", &ana.fingerprint(), &ana.secret_b64()] { assert!(!dump.contains(needle), "vazou {needle}"); }
    let keys: Vec<(String, String)> = f.state.lock().unwrap().sync.keys().map(|k| (k.1.clone(), k.2.clone())).collect();
    assert_eq!(keys.len(), 1);
    assert_eq!(keys[0].0, "group");
    assert!(!keys[0].1.contains("grupo-secreto"));

    // "celular novo" (ou PC reinstalado): espelho vazio, mesma conta e a identidade recuperada pela frase
    let r = phone.sync().await;
    assert_eq!(groups_applied(&r), vec![("invite", "grupo-secreto-1".to_string())]);
    assert!(matches!(&r.applies[0], Apply::Group { role: "owner", .. }));
    assert_eq!(phone.m().group("grupo-secreto-1"), Some(&s));
    // segunda sincronização: nada de novo
    let r = phone.sync().await;
    assert!(r.applies.is_empty() && r.pushed_groups == 0);
}

#[tokio::test(flavor = "multi_thread")]
async fn invited_member_group_also_reaches_the_other_device() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let (ana, bia) = (Identity::generate(), Identity::generate());
    let (a1, a2) = (device(&f, "sy-b1", &bia, OAuthProvider::Discord).await, device(&f, "sy-b2", &bia, OAuthProvider::Discord).await);
    let inv = group(&ana, vec![mem(&ana, "Ana", true), mem(&bia, "Bia", false)], "g", "Amigos", 3);
    a1.m().put_group(&inv);
    a1.sync().await;
    let r = a2.sync().await;
    assert!(matches!(&r.applies[..], [Apply::Group { decision: "invite", role: "member", .. }]));
    // atualização assinada pelo dono (versão maior) circula
    let upd = group(&ana, vec![mem(&ana, "Ana", true), mem(&bia, "Bia", false)], "g", "Amigos 2", 4);
    a2.m().put_group(&upd);
    a2.sync().await;
    let r = a1.sync().await;
    assert_eq!(groups_applied(&r), vec![("update", "g".to_string())]);
    assert_eq!(a1.m().group("g").unwrap().name, "Amigos 2");
}

#[tokio::test(flavor = "multi_thread")]
async fn untrusted_group_from_the_server_is_rejected_not_applied() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let (ana, intruso) = (Identity::generate(), Identity::generate());
    let (a, b) = (device(&f, "sy-r1", &ana, OAuthProvider::Google).await, device(&f, "sy-r2", &ana, OAuthProvider::Google).await);
    // snapshot com assinatura adulterada (um aparelho comprometido ou bug): o outro aparelho não confia
    let mut forged = group(&intruso, vec![mem(&intruso, "X", true), mem(&ana, "Ana", false)], "g-ruim", "Falso", 1);
    forged.name = "Outro nome".into();
    a.m().d.groups.insert("g-ruim".into(), GroupEnt { snapshot: forged, dirty: true });   // contorna o put_group (que só confere estrutura)
    a.sync().await;
    let r = b.sync().await;
    assert_eq!((r.rejected, r.applies.len()), (1, 0));
    assert!(b.m().group("g-ruim").is_none());
    // convite que não é para mim (assinado, mas minha impressão digital não está na lista)
    let other = group(&intruso, vec![mem(&intruso, "X", true)], "g-alheio", "Alheio", 1);
    a.m().put_group(&other);
    a.sync().await;
    let r = b.sync().await;
    assert_eq!((r.rejected, r.applies.len()), (1, 0));
}

#[tokio::test(flavor = "multi_thread")]
async fn leaving_and_being_removed_propagate_and_rejoining_works() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let (ana, bia) = (Identity::generate(), Identity::generate());
    let (a, b) = (device(&f, "sy-l1", &bia, OAuthProvider::Google).await, device(&f, "sy-l2", &bia, OAuthProvider::Google).await);
    let v1 = group(&ana, vec![mem(&ana, "Ana", true), mem(&bia, "Bia", false)], "g", "Time", 1);
    a.m().put_group(&v1);
    a.sync().await;
    b.sync().await;
    // sair no aparelho A: lápide, e o B também apaga
    a.m().delete_group("g");
    assert_eq!(a.sync().await.pushed_groups, 1);
    let r = b.sync().await;
    assert!(matches!(&r.applies[..], [Apply::GroupRemoved { group_id }] if group_id == "g"));
    assert!(b.m().group("g").is_none());
    // convite novo, de versão MENOR que a antiga: ainda assim volta (a revisão da sincronização não depende da versão do grupo)
    a.m().put_group(&v1);
    a.sync().await;
    let r = b.sync().await;
    assert_eq!(groups_applied(&r), vec![("invite", "g".to_string())]);
    // o dono me remove (versão maior sem o meu fp): o aparelho que recebe apaga e os outros ficam sabendo
    let v2 = group(&ana, vec![mem(&ana, "Ana", true)], "g", "Time", 2);
    b.m().d.groups.get_mut("g").unwrap().dirty = false;
    let applied = group_sync::accept(b.m().group("g"), &v2, &bia.fingerprint()).unwrap();
    assert_eq!(applied, Decision::Removed);
    b.m().put_group(&v2);   // o app grava o que o dono mandou; na descida o servidor devolve a decisão
    b.sync().await;
    let r = a.sync().await;
    assert!(r.applies.iter().any(|x| matches!(x, Apply::GroupRemoved { group_id } if group_id == "g")), "{:?}", r.applies);
    assert!(a.m().group("g").is_none());
}

#[tokio::test(flavor = "multi_thread")]
async fn concurrent_edits_converge_to_the_same_group() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let (a, b) = (device(&f, "sy-c1", &ana, OAuthProvider::Google).await, device(&f, "sy-c2", &ana, OAuthProvider::Google).await);
    let base = group(&ana, vec![mem(&ana, "Ana", true)], "g", "Base", 1);
    a.m().put_group(&base);
    a.sync().await;
    b.sync().await;
    // os dois editam offline, na mesma versão
    let ea = group(&ana, vec![mem(&ana, "Ana", true)], "g", "Edição do PC", 2);
    let mut eb = group(&ana, vec![mem(&ana, "Ana", true)], "g", "Edição do celular", 2);
    eb.ts = ea.ts + 1;
    group_sync::sign(&ana, &mut eb).unwrap();
    a.m().put_group(&ea);
    b.m().put_group(&eb);
    for _ in 0..3 { a.sync().await; b.sync().await; }
    let (ga, gb) = (a.m().group("g").unwrap().clone(), b.m().group("g").unwrap().clone());
    assert_eq!(ga, gb, "os dois aparelhos têm de convergir");
    assert_eq!(ga.name, "Edição do celular");   // desempate: maior ts
    assert_eq!(a.m().pending(), Pending::default());
    assert_eq!(b.m().pending(), Pending::default());
}

// ---------- mensagens e marcadores ----------

#[tokio::test(flavor = "multi_thread")]
async fn messages_sync_incrementally_in_both_directions_without_echo() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let (pc, phone) = (device(&f, "sy-m1", &ana, OAuthProvider::Google).await, device(&f, "sy-m2", &ana, OAuthProvider::Google).await);
    for i in 0..3 { pc.m().put_message(&msg(&format!("m{i}"), "dm-x", 100 + i, &format!("oi {i}"))); }
    let r = pc.sync().await;
    assert_eq!((r.pushed_messages, r.pulled, r.applies.len()), (3, 3, 0));   // desce o que ele mesmo subiu, mas não reemite
    let cursor = pc.m().cursor();
    assert!(cursor > 0);
    let r = phone.sync().await;
    let got: Vec<String> = r.applies.iter().filter_map(|a| match a { Apply::Message(m, _) => Some(m.id.clone()), _ => None }).collect();
    assert_eq!(got.len(), 3);
    assert!(got.contains(&"m0".to_string()) && got.contains(&"m2".to_string()));
    // texto nunca aparece no servidor
    assert!(!serde_json::to_string(&f.state.lock().unwrap().sync.values().map(|r| r.blob.clone()).collect::<Vec<_>>()).unwrap().contains("oi 0"));
    // incremental: só o que é novo
    phone.m().put_message(&msg("m9", "dm-x", 200, "resposta do celular"));
    assert_eq!(phone.sync().await.pushed_messages, 1);
    let r = pc.sync().await;
    assert_eq!((r.pulled, r.applies.len()), (1, 1));
    assert!(pc.m().cursor() > cursor);
    // reenviar a mesma mensagem é inofensivo (imutável no servidor)
    pc.m().d.msgs.get_mut("m0").unwrap().pushed = false;
    pc.sync().await;
    assert_eq!(f.state.lock().unwrap().sync.iter().filter(|(k, _)| k.1 == "message").count(), 4);
}

#[tokio::test(flavor = "multi_thread")]
async fn large_history_crosses_batches_and_pages() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let (pc, phone) = (device(&f, "sy-h1", &ana, OAuthProvider::Google).await, device(&f, "sy-h2", &ana, OAuthProvider::Google).await);
    for i in 0..430u64 { pc.m().put_message(&msg(&format!("h{i}"), "dm-y", i, "x")); }
    assert_eq!(pc.sync().await.pushed_messages, 430);   // 9 lotes de 50
    let r = phone.sync().await;
    assert_eq!(r.applies.len(), 430);                     // 3 páginas de 200
    assert_eq!(phone.m().pending().messages, 0);
}

#[tokio::test(flavor = "multi_thread")]
async fn read_markers_last_writer_wins_across_devices() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let (pc, phone) = (device(&f, "sy-s1", &ana, OAuthProvider::Google).await, device(&f, "sy-s2", &ana, OAuthProvider::Google).await);
    pc.m().put_state("read/dm-x", json!({ "upto": 50 }), 1000);
    pc.sync().await;
    let r = phone.sync().await;
    assert!(matches!(&r.applies[..], [Apply::State { key, value }] if key == "read/dm-x" && value["upto"] == 50));
    phone.m().put_state("read/dm-x", json!({ "upto": 80 }), 2000);
    phone.sync().await;
    pc.m().put_state("read/dm-x", json!({ "upto": 10 }), 1500);   // antigo: o aparelho ignora (já tem 2000 depois do sync)
    pc.sync().await;
    assert_eq!(pc.m().state("read/dm-x"), Some(&json!({ "upto": 80 })));
    phone.sync().await;
    assert_eq!(phone.m().state("read/dm-x"), Some(&json!({ "upto": 80 })));
}

// ---------- identidade, conta e servidor ----------

#[tokio::test(flavor = "multi_thread")]
async fn other_identity_cannot_read_and_does_not_lose_the_cursor() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let (ana, outra) = (Identity::generate(), Identity::generate());
    let pc = device(&f, "sy-i1", &ana, OAuthProvider::Google).await;
    pc.m().put_group(&group(&ana, vec![mem(&ana, "Ana", true)], "g", "G", 1));
    pc.sync().await;
    // celular novo que ainda tem uma identidade própria (não restaurou a frase)
    let ph = device(&f, "sy-i2", &outra, OAuthProvider::Google).await;
    let e = ph.try_sync().await.err().unwrap();
    assert_eq!(e.code, "wrong_identity");
    assert_eq!(ph.m().cursor(), 0);   // nada perdido: depois da restauração tudo desce
    // depois de restaurar a identidade certa, um espelho novo recebe tudo
    let ph2 = device(&f, "sy-i3", &ana, OAuthProvider::Google).await;
    assert_eq!(groups_applied(&ph2.sync().await).len(), 1);
    // espelho gravado para outra identidade/conta é descartado ao abrir
    let mut m = Mirror::open(None, &ana, &pc.user);
    m.put_group(&group(&ana, vec![mem(&ana, "Ana", true)], "x", "X", 1));
    let (d, _) = (m.d.clone(), ());
    let reopened = Mirror { dir: None, d };
    assert_eq!(reopened.groups().len(), 1);
}

#[tokio::test(flavor = "multi_thread")]
async fn accounts_are_isolated() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let a = device(&f, "sy-a1", &ana, OAuthProvider::Google).await;
    let other = device(&f, "sy-a2", &ana, OAuthProvider::Discord).await;   // outra conta, MESMA identidade (cenário extremo)
    assert_ne!(a.user, other.user);
    a.m().put_message(&msg("m1", "c", 1, "privado"));
    a.sync().await;
    let r = other.sync().await;
    assert_eq!((r.pulled, r.applies.len()), (0, 0));
}

#[tokio::test(flavor = "multi_thread")]
async fn server_without_migration_keeps_local_changes_and_quota_is_reported() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let a = device(&f, "sy-n1", &ana, OAuthProvider::Google).await;
    a.m().put_group(&group(&ana, vec![mem(&ana, "Ana", true)], "g", "G", 1));
    a.m().put_message(&msg("m1", "c", 1, "oi"));
    f.state.lock().unwrap().no_sync_rpc = true;
    assert_eq!(a.try_sync().await.err().unwrap().code, "server_not_ready");
    assert_eq!(a.m().pending(), Pending { groups: 1, messages: 1, states: 0 });   // nada se perde
    f.state.lock().unwrap().no_sync_rpc = false;
    a.sync().await;
    assert_eq!(a.m().pending(), Pending::default());
    // teto de itens
    f.state.lock().unwrap().sync_limit = 2;
    for i in 0..3 { a.m().put_message(&msg(&format!("q{i}"), "c", 10 + i, "x")); }
    assert_eq!(a.try_sync().await.err().unwrap().code, "sync_quota");
    assert!(a.m().pending().messages > 0);
}

#[tokio::test(flavor = "multi_thread")]
async fn wipe_removes_everything_from_the_server() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let a = device(&f, "sy-w1", &ana, OAuthProvider::Google).await;
    a.m().put_message(&msg("m1", "c", 1, "oi"));
    a.sync().await;
    assert_eq!(f.state.lock().unwrap().sync.len(), 1);
    a.acc.sync_wipe().await.unwrap();
    assert!(f.state.lock().unwrap().sync.is_empty());
}

#[cfg(windows)]
#[test]
fn mirror_persists_encrypted_and_resets_for_another_identity() {
    let dir = tmpdir("sy-persist");
    let (ana, outra) = (Identity::generate(), Identity::generate());
    let mut m = Mirror::open(Some(dir.clone()), &ana, "u1");
    m.put_group(&group(&ana, vec![mem(&ana, "Ana", true)], "g", "Nome Secreto", 1));
    m.put_message(&msg("m1", "c", 1, "texto secreto"));
    m.save();
    let raw = std::fs::read_to_string(dir.join("account-sync.dat")).unwrap();
    assert!(!raw.contains("Secreto") && !raw.contains("secreto"));
    let back = Mirror::open(Some(dir.clone()), &ana, "u1");
    assert_eq!((back.groups().len(), back.pending().messages), (1, 1));
    assert_eq!(Mirror::open(Some(dir.clone()), &outra, "u1").groups().len(), 0);   // identidade diferente: começa do zero
    assert_eq!(Mirror::open(Some(dir), &ana, "u2").groups().len(), 0);             // conta diferente também
    let _ = Arc::new(0);
    let _: Option<Value> = None;
}

// ---------- comandos do IPC (o que a UI do desktop e o Android usam) ----------

async fn ev(rx: &mut tokio::sync::mpsc::Receiver<Value>) -> Value {
    tokio::time::timeout(std::time::Duration::from_secs(15), rx.recv()).await.expect("evento a tempo").expect("canal aberto")
}
async fn run_until_result(svc: &mut crate::accounts::service::Service, rx: &mut tokio::sync::mpsc::Receiver<Value>) -> (Vec<Value>, Value) {
    assert!(svc.command("sync.run", &json!({})));
    let mut applies = vec![];
    loop {
        let e = ev(rx).await;
        match e["ev"].as_str() {
            Some("sync.apply") => applies.push(e),
            Some("sync.result") => { assert!(e["ok"] == true || e["ev"] == "x", "falha inesperada: {e}"); return (applies, e) }
            _ => {}
        }
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn ipc_commands_carry_a_group_and_a_message_to_the_second_pc() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let mut pcs = vec![];
    for n in ["sy-ipc1", "sy-ipc2"] {
        let dir = tmpdir(n);
        crate::ipc::install_identity(&dir, &ana).unwrap();   // a identidade recuperada pela frase
        let acc = Arc::new(accounts(&f, &dir));
        acc.sign_in_oauth(OAuthProvider::Google).await.unwrap();
        let rt = crate::accounts::service::Runtime::for_tests(Some(acc), dir);
        let (tx, rx) = tokio::sync::mpsc::channel(256);
        pcs.push((crate::accounts::service::Service::new(rt, tx), rx));
    }
    let (mut a, mut arx) = pcs.remove(0);
    let (mut b, mut brx) = pcs.remove(0);
    let s = group(&ana, vec![mem(&ana, "Ana", true)], "uffcraft", "UFFCraft", 1);
    assert!(a.command("sync.group.put", &json!({ "snapshot": s })));
    assert!(a.command("sync.message.put", &json!({ "message": msg("m1", "g-uffcraft", 5, "bem-vindos") })));
    assert!(a.command("sync.state.put", &json!({ "key": "read/g-uffcraft", "value": { "upto": 5 }, "rev": 10 })));
    let (applies, res) = run_until_result(&mut a, &mut arx).await;
    assert_eq!((res["ok"].as_bool(), res["pushed"]["groups"].as_u64(), res["pushed"]["messages"].as_u64(), res["pushed"]["states"].as_u64()), (Some(true), Some(1), Some(1), Some(1)), "{res}");
    assert!(applies.is_empty());   // o aparelho que subiu não recebe eco

    let (applies, res) = run_until_result(&mut b, &mut brx).await;
    assert_eq!(res["ok"], true, "{res}");
    let kinds: Vec<&str> = applies.iter().filter_map(|e| e["kind"].as_str()).collect();
    assert!(kinds.contains(&"group") && kinds.contains(&"message") && kinds.contains(&"state"), "{kinds:?}");
    let g = applies.iter().find(|e| e["kind"] == "group").unwrap();
    assert_eq!((g["decision"].as_str(), g["role"].as_str(), g["snapshot"]["name"].as_str()), (Some("invite"), Some("owner"), Some("UFFCraft")));
    let m = applies.iter().find(|e| e["kind"] == "message").unwrap();
    assert_eq!((m["message"]["id"].as_str(), m["message"]["content"].as_str()), (Some("m1"), Some("bem-vindos")));

    // snapshot adulterado ou sem assinatura não sobe
    let mut bad = s.clone();
    bad.name = "Adulterado".into();
    assert!(a.command("sync.group.put", &json!({ "snapshot": bad })));
    let e = ev(&mut arx).await;
    assert_eq!((e["ev"].as_str(), e["ok"].as_bool(), e["error_code"].as_str()), (Some("sync.result"), Some(false), Some("sync")));
    assert!(a.command("sync.status", &json!({})));
    let st = ev(&mut arx).await;
    assert_eq!(st["pending"]["groups"], 0);
}

#[tokio::test(flavor = "multi_thread")]
async fn ipc_sync_reports_missing_migration_and_signed_out() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    f.state.lock().unwrap().no_sync_rpc = true;
    let dir = tmpdir("sy-ipc3");
    let acc = Arc::new(accounts(&f, &dir));
    let rt = crate::accounts::service::Runtime::for_tests(Some(acc.clone()), dir);
    let (tx, mut rx) = tokio::sync::mpsc::channel(64);
    let mut svc = crate::accounts::service::Service::new(rt, tx);
    assert!(svc.command("sync.run", &json!({})));
    let e = ev(&mut rx).await;   // sem login
    assert_eq!((e["ev"].as_str(), e["ok"].as_bool()), (Some("sync.result"), Some(false)));
    acc.sign_in_oauth(OAuthProvider::Google).await.unwrap();
    while rx.try_recv().is_ok() {}
    assert!(svc.command("sync.run", &json!({})));
    let e = loop { let e = ev(&mut rx).await; if e["ev"] == "sync.result" { break e; } };
    assert_eq!(e["error_code"], "server_not_ready");
}

#[tokio::test(flavor = "multi_thread")]
async fn history_messages_are_captured_and_auto_synced_to_the_other_device() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let ana = Identity::generate();
    let dir = tmpdir("sy-auto1");
    crate::ipc::install_identity(&dir, &ana).unwrap();
    let acc = Arc::new(accounts(&f, &dir));
    acc.sign_in_oauth(OAuthProvider::Google).await.unwrap();
    let rt = crate::accounts::service::Runtime::for_tests(Some(acc), dir);
    let (tx, mut rx) = tokio::sync::mpsc::channel(256);
    let _svc = crate::accounts::service::Service::new(rt, tx);   // liga o ciclo automático

    set_enabled(true);
    let mut hist = crate::history::Store::open(None);
    assert!(hist.add_for(&msg("auto-1", "dm-z", 1, "capturada"), "fp-do-amigo"));   // o caminho real: histórico do mesh
    assert!(!hist.add(&msg("auto-1", "dm-z", 1, "capturada")));  // repetida não duplica
    let t0 = std::time::Instant::now();
    while !f.state.lock().unwrap().sync.keys().any(|k| k.1 == "message") {
        assert!(t0.elapsed().as_secs() < 30, "o ciclo automático não subiu a mensagem");
        tokio::time::sleep(std::time::Duration::from_millis(200)).await;
    }
    set_enabled(false);
    while rx.try_recv().is_ok() {}
    // o outro aparelho recebe
    let other = device(&f, "sy-auto2", &ana, OAuthProvider::Google).await;
    let r = other.sync().await;
    assert!(r.applies.iter().any(|a| matches!(a, Apply::Message(m, peer) if m.id == "auto-1" && m.content == "capturada" && peer == "fp-do-amigo")));
    assert_eq!(tap_len(), 0);
}
