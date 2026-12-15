//! "Ligar celular": dois aparelhos simulados (computador e celular, mesma conta, identidades diferentes) falando com o servidor falso.
use std::sync::Arc;
use serde_json::Value;
use tokio::sync::mpsc::{channel, Receiver, Sender};

use super::fake::{self, Fake};
use super::pairing::{parse_qr, Pairing};
use super::tests::{accounts, tmpdir, FLOW};
use super::{Accounts, OAuthProvider};
use crate::identity::Identity;

struct Dev { acc: Arc<Accounts>, dir: std::path::PathBuf, id: Identity, p: Pairing, tx: Sender<Value>, rx: Receiver<Value> }

async fn dev(f: &Fake, name: &str, provider: OAuthProvider) -> Dev {
    let dir = tmpdir(name);
    let id = Identity::generate();
    crate::ipc::install_identity(&dir, &id).unwrap();
    let acc = Arc::new(accounts(f, &dir));
    acc.sign_in_oauth(provider).await.unwrap();
    let (tx, rx) = channel(64);
    Dev { acc, dir, id, p: Pairing::default(), tx, rx }
}
impl Dev {
    async fn next(&mut self, ev: &str) -> Value {
        loop {
            let e = tokio::time::timeout(std::time::Duration::from_secs(20), self.rx.recv()).await.expect("evento a tempo").expect("canal");
            if e["ev"] == ev { return e; }
        }
    }
    fn installed(&self) -> String { crate::ipc::load_or_create_identity(&self.dir).unwrap().fingerprint() }
}

#[tokio::test(flavor = "multi_thread")]
async fn qr_moves_the_identity_once_and_only_within_the_account() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let mut pc = dev(&f, "pr-pc1", OAuthProvider::Google).await;
    let mut ph = dev(&f, "pr-ph1", OAuthProvider::Google).await;
    assert_ne!(pc.installed(), ph.installed());
    pc.p.create(pc.acc.clone(), pc.dir.clone(), pc.tx.clone()).await;
    let c = pc.next("pair.created").await;
    let qr = c["qr"].as_str().unwrap().to_string();
    assert!(qr.starts_with("briks-pair1.") && c["code"].as_str().unwrap().len() == 6 && c["matrix"].as_array().unwrap().len() >= 29);
    // o servidor nunca vê a chave nem o segredo
    let dump = format!("{:?}", f.state.lock().unwrap().devpairs_dump());
    let (_, key) = parse_qr(&qr).unwrap();
    assert!(!dump.contains(&pc.id.secret_b64()) && !dump.contains(&base64::Engine::encode(&base64::engine::general_purpose::URL_SAFE_NO_PAD, key)));

    // outra conta não resgata
    let other = dev(&f, "pr-other", OAuthProvider::Discord).await;
    assert!(Pairing::default().scan(other.acc.clone(), other.dir.clone(), other.tx.clone(), &qr).await.is_none());
    // QR com a chave trocada falha sem gastar o pareamento? (pairing_take apaga: a oferta é de uso único)
    let fp = ph.p.scan(ph.acc.clone(), ph.dir.clone(), ph.tx.clone(), &qr).await;
    assert_eq!(fp.as_deref(), Some(pc.id.fingerprint().as_str()));
    assert_eq!(ph.installed(), pc.id.fingerprint());
    // uso único
    let again = ph.p.scan(ph.acc.clone(), ph.dir.clone(), ph.tx.clone(), &qr).await;
    assert!(again.is_none());
    let closed = pc.next("pair.closed").await;   // o computador percebe que o pareamento foi resgatado
    assert_eq!(closed["reason"], "gone");
}

#[tokio::test(flavor = "multi_thread")]
async fn qr_expires_and_garbage_is_refused() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let mut pc = dev(&f, "pr-pc2", OAuthProvider::Google).await;
    let mut ph = dev(&f, "pr-ph2", OAuthProvider::Google).await;
    pc.p.create(pc.acc.clone(), pc.dir.clone(), pc.tx.clone()).await;
    let qr = pc.next("pair.created").await["qr"].as_str().unwrap().to_string();
    assert!(ph.p.scan(ph.acc.clone(), ph.dir.clone(), ph.tx.clone(), "https://exemplo.com").await.is_none());
    assert_eq!(ph.next("pair.result").await["error_code"], "pair_invalid");
    let before = ph.installed();
    f.state.lock().unwrap().clock_skew = 400;   // passaram mais de 5 minutos
    assert!(ph.p.scan(ph.acc.clone(), ph.dir.clone(), ph.tx.clone(), &qr).await.is_none());
    assert_eq!(ph.next("pair.result").await["error_code"], "pair_not_found");
    assert_eq!(ph.installed(), before, "nada foi instalado");
}

#[tokio::test(flavor = "multi_thread")]
async fn code_needs_approval_and_matching_digits() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let mut pc = dev(&f, "pr-pc3", OAuthProvider::Google).await;
    let mut ph = dev(&f, "pr-ph3", OAuthProvider::Google).await;
    pc.p.create(pc.acc.clone(), pc.dir.clone(), pc.tx.clone()).await;
    let code = pc.next("pair.created").await["code"].as_str().unwrap().to_string();
    let (p2, acc, dir, tx, c2) = (ph.p.clone(), ph.acc.clone(), ph.dir.clone(), ph.tx.clone(), code.clone());
    let task = tokio::spawn(async move { p2.request(acc, dir, tx, &c2, "Samsung SM-S911B").await });
    let req = pc.next("pair.request").await;
    assert_eq!(req["name"], "Samsung SM-S911B");
    let waiting = ph.next("pair.waiting").await;
    assert_eq!(req["confirm"], waiting["confirm"], "os 4 dígitos batem nos dois lados");
    assert_eq!(ph.installed() == pc.id.fingerprint(), false, "antes do Sim nada muda");
    pc.p.approve(pc.acc.clone(), pc.dir.clone(), pc.tx.clone(), req["id"].as_str().unwrap(), true).await;
    let fp = task.await.unwrap();
    assert_eq!(fp.as_deref(), Some(pc.id.fingerprint().as_str()));
    assert_eq!(ph.installed(), pc.id.fingerprint());
}

#[tokio::test(flavor = "multi_thread")]
async fn denied_request_installs_nothing() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let mut pc = dev(&f, "pr-pc4", OAuthProvider::Google).await;
    let mut ph = dev(&f, "pr-ph4", OAuthProvider::Google).await;
    pc.p.create(pc.acc.clone(), pc.dir.clone(), pc.tx.clone()).await;
    let code = pc.next("pair.created").await["code"].as_str().unwrap().to_string();
    let before = ph.installed();
    let (p2, acc, dir, tx) = (ph.p.clone(), ph.acc.clone(), ph.dir.clone(), ph.tx.clone());
    let task = tokio::spawn(async move { p2.request(acc, dir, tx, &code, "Celular").await });
    let req = pc.next("pair.request").await;
    pc.p.approve(pc.acc.clone(), pc.dir.clone(), pc.tx.clone(), req["id"].as_str().unwrap(), false).await;
    assert!(task.await.unwrap().is_none());
    assert_eq!(ph.installed(), before);
    assert_eq!(ph.next("pair.result").await["ok"], false);
}

#[tokio::test(flavor = "multi_thread")]
async fn wrong_codes_lock_the_account_after_five_tries() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    let mut pc = dev(&f, "pr-pc5", OAuthProvider::Google).await;
    let mut ph = dev(&f, "pr-ph5", OAuthProvider::Google).await;
    pc.p.create(pc.acc.clone(), pc.dir.clone(), pc.tx.clone()).await;
    let code = pc.next("pair.created").await["code"].as_str().unwrap().to_string();
    let wrong = if code == "000000" { "111111" } else { "000000" };
    for _ in 0..5 {
        assert!(ph.p.request(ph.acc.clone(), ph.dir.clone(), ph.tx.clone(), wrong, "X").await.is_none());
        assert_eq!(ph.next("pair.result").await["error_code"], "pair_not_found");
    }
    // agora até o código certo é recusado (trava), sem dar pista
    assert!(ph.p.request(ph.acc.clone(), ph.dir.clone(), ph.tx.clone(), &code, "X").await.is_none());
    assert_eq!(ph.next("pair.result").await["error_code"], "pair_locked");
}

#[tokio::test(flavor = "multi_thread")]
async fn server_without_the_migration_says_so() {
    let _g = FLOW.lock().await;
    let f = fake::start(0).await.unwrap();
    f.state.lock().unwrap().no_pairing_rpc = true;
    let mut pc = dev(&f, "pr-pc6", OAuthProvider::Google).await;
    pc.p.create(pc.acc.clone(), pc.dir.clone(), pc.tx.clone()).await;
    assert_eq!(pc.next("pair.result").await["error_code"], "server_not_ready");
}
