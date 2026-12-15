//! "Ligar celular": leva a identidade deste computador para um celular da MESMA conta sem digitar a frase de 12 palavras.
//! O servidor só repassa texto cifrado (migração 0016, docs/plans/ligar-celular-qr.md).
//!
//!   QR:      o computador cifra o segredo da identidade com uma chave K aleatória de 256 bits (XChaCha20-Poly1305, dado autenticado =
//!            conta + id do pareamento). K só existe dentro do QR (`briks-pair1.<id>.<K>`). O celular lê o QR, busca a oferta (uso único) e abre.
//!   Código:  o código de 6 dígitos só LOCALIZA o pareamento. O celular manda uma chave pública efêmera (P-256) e o nome do aparelho; o computador
//!            mostra "Aprovar celular X?" com 4 dígitos de conferência (hash das duas chaves públicas, iguais nos dois lados) e só depois de
//!            aprovado responde cifrado com a chave do ECDH. Nenhum dos 6 dígitos entra em chave.
//! Tudo vale 5 minutos e é de uso único.
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
use chacha20poly1305::aead::{Aead, KeyInit, Payload};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use p256::ecdh::EphemeralSecret;
use p256::{EncodedPoint, PublicKey};
use rand_core::{OsRng, RngCore};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use tokio::sync::mpsc;

use super::provider::{AResult, AccountError};
use super::Accounts;
use crate::identity::Identity;

pub const TTL: Duration = Duration::from_secs(300);
const POLL: Duration = Duration::from_millis(1500);
pub const PREFIX: &str = "briks-pair1.";

fn err(code: &str, msg: &str) -> AccountError { AccountError::new(code, msg) }
fn bad_qr() -> AccountError { err("pair_invalid", "Esse QR não é de um pareamento do Briks. Gere um novo em Ligar um celular, no Briks do computador.") }

// ---------- criptografia (sem rede; testável) ----------
pub fn new_id() -> String { let mut b = [0u8; 16]; OsRng.fill_bytes(&mut b); B64.encode(b) }
pub fn new_code() -> String { let mut b = [0u8; 4]; OsRng.fill_bytes(&mut b); format!("{:06}", u32::from_le_bytes(b) % 1_000_000) }
pub fn new_key() -> [u8; 32] { let mut k = [0u8; 32]; OsRng.fill_bytes(&mut k); k }

fn aad(user: &str, id: &str) -> Vec<u8> { format!("briks-pair/v1|{user}|{id}").into_bytes() }

/// Cifra o segredo da identidade (texto base64 como o `secret_b64`) com a chave dada.
pub fn seal(plain: &str, key: &[u8; 32], user: &str, id: &str) -> Value {
    let mut nonce = [0u8; 24]; OsRng.fill_bytes(&mut nonce);
    let ct = XChaCha20Poly1305::new(key.into()).encrypt(XNonce::from_slice(&nonce), Payload { msg: plain.as_bytes(), aad: &aad(user, id) }).unwrap_or_default();
    json!({ "n": B64.encode(nonce), "c": B64.encode(ct) })
}

pub fn open(v: &Value, key: &[u8; 32], user: &str, id: &str) -> AResult<String> {
    let wrong = || err("pair_invalid", "Não foi possível abrir o pareamento: ele é de outra conta, foi alterado ou a chave não confere.");
    let n = B64.decode(v["n"].as_str().unwrap_or("")).map_err(|_| wrong())?;
    let c = B64.decode(v["c"].as_str().unwrap_or("")).map_err(|_| wrong())?;
    if n.len() != 24 { return Err(wrong()); }
    let p = XChaCha20Poly1305::new(key.into()).decrypt(XNonce::from_slice(&n), Payload { msg: &c, aad: &aad(user, id) }).map_err(|_| wrong())?;
    String::from_utf8(p).map_err(|_| wrong())
}

pub fn qr_text(id: &str, key: &[u8; 32]) -> String { format!("{PREFIX}{id}.{}", B64.encode(key)) }
pub fn parse_qr(text: &str) -> AResult<(String, [u8; 32])> {
    let rest = text.trim().strip_prefix(PREFIX).ok_or_else(bad_qr)?;
    let (id, k) = rest.split_once('.').ok_or_else(bad_qr)?;
    if id.len() < 16 || id.len() > 40 || !id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_') { return Err(bad_qr()); }
    let key: [u8; 32] = B64.decode(k).ok().and_then(|v| v.try_into().ok()).ok_or_else(bad_qr)?;
    Ok((id.to_string(), key))
}

pub struct Eph { sec: EphemeralSecret, pub_b64: String }
impl Eph {
    pub fn new() -> Self {
        let sec = EphemeralSecret::random(&mut OsRng);
        let pub_b64 = B64.encode(EncodedPoint::from(sec.public_key()).as_bytes());
        Eph { sec, pub_b64 }
    }
    pub fn public(&self) -> &str { &self.pub_b64 }
    /// Chave de 32 bytes do par (desktop, celular): ECDH + SHA-256 com as duas chaves públicas no contexto.
    pub fn shared(&self, other_pub_b64: &str, dpub: &str, ppub: &str) -> AResult<[u8; 32]> {
        let raw = B64.decode(other_pub_b64).map_err(|_| err("pair_invalid", "Chave de pareamento inválida."))?;
        let pk = PublicKey::from_sec1_bytes(&raw).map_err(|_| err("pair_invalid", "Chave de pareamento inválida."))?;
        let s = self.sec.diffie_hellman(&pk);
        let mut h = Sha256::new();
        h.update(b"briks-pair/v1/ecdh"); h.update(s.raw_secret_bytes()); h.update(dpub.as_bytes()); h.update(b"|"); h.update(ppub.as_bytes());
        Ok(h.finalize().into())
    }
}
/// 4 dígitos que os dois aparelhos calculam das duas chaves públicas: se um servidor trocar uma chave, não batem.
pub fn confirm_digits(dpub: &str, ppub: &str) -> String {
    let d = Sha256::new().chain_update(b"briks-pair/v1/confirm").chain_update(dpub.as_bytes()).chain_update(b"|").chain_update(ppub.as_bytes()).finalize();
    format!("{:04}", u32::from_be_bytes([d[0], d[1], d[2], d[3]]) % 10_000)
}

/// Matriz do QR (linhas de '0'/'1', sem a borda): o desenho fica por conta da interface.
pub fn qr_matrix(text: &str) -> AResult<Vec<String>> {
    use qrcode::{Color, EcLevel, QrCode};
    let q = QrCode::with_error_correction_level(text.as_bytes(), EcLevel::M).map_err(|_| err("pair_qr", "Não foi possível montar o QR."))?;
    let w = q.width();
    Ok(q.to_colors().chunks(w).map(|row| row.iter().map(|c| if *c == Color::Dark { '1' } else { '0' }).collect()).collect())
}

fn clean_name(s: &str) -> String { s.chars().filter(|c| !c.is_control()).take(40).collect::<String>().trim().to_string() }

// ---------- fluxo (computador e celular) ----------
struct Desk { id: String, code: String, key: [u8; 32], eph: Arc<Eph>, req: Option<(String, String)>, started: Instant }
struct Phone { id: String }

/// Estado do pareamento em andamento neste aparelho (um do lado do computador, um do lado do celular).
#[derive(Clone, Default)]
pub struct Pairing { desk: Arc<Mutex<Option<Desk>>>, phone: Arc<Mutex<Option<Phone>>> }

fn fail_ev(op: &str, e: &AccountError) -> Value { json!({ "ev": "pair.result", "op": op, "ok": false, "error_code": e.code, "message": e.message }) }

impl Pairing {
    /// Computador: cria o pareamento (QR + código) e fica esperando pedido de aprovação.
    pub async fn create(&self, acc: Arc<Accounts>, data_dir: std::path::PathBuf, tx: mpsc::Sender<Value>) {
        let r: AResult<(String, String, [u8; 32], Arc<Eph>, String)> = async {
            let u = acc.user().ok_or_else(AccountError::session_expired)?;
            let me = crate::ipc::load_or_create_identity(&data_dir).map_err(|_| err("pair", "Identidade deste computador indisponível."))?;
            let (id, code, key, eph) = (new_id(), new_code(), new_key(), Arc::new(Eph::new()));
            let mut offer = seal(&me.secret_b64(), &key, &u.id, &id);
            offer["v"] = json!(1); offer["fp"] = json!(me.fingerprint()); offer["dpub"] = json!(eph.public());
            acc.pairing_call("pairing_create", json!({ "p_id": id, "p_code": code, "p_offer": offer })).await?;
            Ok((id, code, key, eph, u.id))
        }.await;
        let (id, code, key, eph, _uid) = match r { Ok(x) => x, Err(e) => { let _ = tx.send(fail_ev("create", &e)).await; return; } };
        let qr = qr_text(&id, &key);
        let matrix = qr_matrix(&qr).unwrap_or_default();
        *self.desk.lock().unwrap() = Some(Desk { id: id.clone(), code: code.clone(), key, eph, req: None, started: Instant::now() });
        let _ = tx.send(json!({ "ev": "pair.created", "id": id, "code": code, "qr": qr, "matrix": matrix, "expires_in": TTL.as_secs() })).await;
        let (me, acc2, tx2) = (self.clone(), acc, tx);
        tokio::spawn(async move { me.watch(&id, acc2, tx2).await });
    }

    async fn watch(&self, id: &str, acc: Arc<Accounts>, tx: mpsc::Sender<Value>) {
        let mut announced = false;
        loop {
            tokio::time::sleep(POLL).await;
            let (alive, started) = { let g = self.desk.lock().unwrap(); (g.as_ref().is_some_and(|d| d.id == id), g.as_ref().map(|d| d.started)) };
            if !alive { return; }
            if started.is_some_and(|s| s.elapsed() > TTL + Duration::from_secs(5)) { self.close(id, "expired", &acc, &tx, false).await; return; }
            match acc.pairing_call("pairing_poll", json!({ "p_id": id })).await {
                Ok(v) => {
                    if v["replied"].as_bool() == Some(true) { return; }
                    if !announced && v["request"].is_object() {
                        announced = true;
                        let (ppub, name) = (v["request"]["ppub"].as_str().unwrap_or("").to_string(), clean_name(v["request"]["name"].as_str().unwrap_or("")));
                        let dpub = { let mut g = self.desk.lock().unwrap(); let Some(d) = g.as_mut() else { return };
                            d.req = Some((ppub.clone(), name.clone())); d.eph.public().to_string() };
                        let _ = tx.send(json!({ "ev": "pair.request", "id": id, "name": if name.is_empty() { "Celular".to_string() } else { name }, "confirm": confirm_digits(&dpub, &ppub) })).await;
                    }
                }
                Err(e) if e.code == "pair_not_found" => { self.close(id, "gone", &acc, &tx, false).await; return; }   // resgatado pelo QR ou vencido
                Err(e) if e.is_auth() => { self.close(id, "session", &acc, &tx, false).await; return; }
                Err(_) => {}   // rede: tenta de novo
            }
        }
    }

    async fn close(&self, id: &str, reason: &str, acc: &Accounts, tx: &mpsc::Sender<Value>, cancel_remote: bool) {
        { let mut g = self.desk.lock().unwrap(); if g.as_ref().is_some_and(|d| d.id == id) { *g = None; } else { return; } }
        if cancel_remote { let _ = acc.pairing_call("pairing_cancel", json!({ "p_id": id })).await; }
        let _ = tx.send(json!({ "ev": "pair.closed", "id": id, "reason": reason })).await;
    }

    /// Computador: "Sim" ou "Não" ao pedido do celular.
    pub async fn approve(&self, acc: Arc<Accounts>, data_dir: std::path::PathBuf, tx: mpsc::Sender<Value>, id: &str, yes: bool) {
        if !yes { self.close(id, "denied", &acc, &tx, true).await; return; }
        let r: AResult<()> = async {
            let u = acc.user().ok_or_else(AccountError::session_expired)?;
            let (eph, ppub) = { let g = self.desk.lock().unwrap(); let d = g.as_ref().filter(|d| d.id == id).ok_or_else(|| err("pair_not_found", "Esse pareamento já terminou. Gere outro."))?;
                (d.eph.clone(), d.req.as_ref().map(|r| r.0.clone()).ok_or_else(|| err("pair", "Ainda não chegou pedido de nenhum celular."))?) };
            let me = crate::ipc::load_or_create_identity(&data_dir).map_err(|_| err("pair", "Identidade deste computador indisponível."))?;
            let key = eph.shared(&ppub, eph.public(), &ppub)?;
            let mut reply = seal(&me.secret_b64(), &key, &u.id, id);
            reply["v"] = json!(1); reply["fp"] = json!(me.fingerprint());
            acc.pairing_call("pairing_reply", json!({ "p_id": id, "p_reply": reply })).await?;
            Ok(())
        }.await;
        match r {
            Ok(()) => self.close(id, "approved", &acc, &tx, false).await,
            Err(e) => { let _ = tx.send(fail_ev("approve", &e)).await; }
        }
    }

    pub async fn cancel(&self, acc: Arc<Accounts>, tx: mpsc::Sender<Value>) {
        let id = self.desk.lock().unwrap().as_ref().map(|d| d.id.clone());
        if let Some(id) = id { self.close(&id, "cancelled", &acc, &tx, true).await; }
    }

    /// Celular, caminho QR: lê o texto do QR e adota a identidade.
    pub async fn scan(&self, acc: Arc<Accounts>, data_dir: std::path::PathBuf, tx: mpsc::Sender<Value>, text: &str) -> Option<String> {
        let r: AResult<String> = async {
            let (id, key) = parse_qr(text)?;
            let u = acc.user().ok_or_else(AccountError::session_expired)?;
            let offer = acc.pairing_call("pairing_take", json!({ "p_id": id })).await?;
            let secret = open(&offer, &key, &u.id, &id)?;
            adopt(&data_dir, &secret, offer["fp"].as_str().unwrap_or(""))
        }.await;
        self.finish("scan", r, tx).await
    }

    /// Celular, caminho do código de 6 dígitos: pede aprovação e espera a resposta (até 5 min).
    pub async fn request(&self, acc: Arc<Accounts>, data_dir: std::path::PathBuf, tx: mpsc::Sender<Value>, code: &str, device_name: &str) -> Option<String> {
        let code = code.trim().to_string();
        if code.len() != 6 || !code.chars().all(|c| c.is_ascii_digit()) {
            let _ = tx.send(fail_ev("request", &err("pair_invalid", "O código tem 6 números."))).await; return None;
        }
        let eph = Eph::new();
        let r: AResult<(String, String, String, String)> = async {
            let u = acc.user().ok_or_else(AccountError::session_expired)?;
            let res = acc.pairing_call("pairing_request", json!({ "p_code": code, "p_req": { "v": 1, "ppub": eph.public(), "name": clean_name(device_name) } })).await?;
            let id = res["id"].as_str().unwrap_or("").to_string();
            let dpub = res["offer"]["dpub"].as_str().unwrap_or("").to_string();
            if id.is_empty() || dpub.is_empty() { return Err(err("pair_invalid", "Esse pareamento é de uma versão do Briks que não aceita código. Use o QR.")); }
            Ok((id, dpub, u.id, res["offer"]["fp"].as_str().unwrap_or("").to_string()))
        }.await;
        let (id, dpub, uid, fp) = match r { Ok(x) => x, Err(e) => { let _ = tx.send(fail_ev("request", &e)).await; return None; } };
        *self.phone.lock().unwrap() = Some(Phone { id: id.clone() });
        let _ = tx.send(json!({ "ev": "pair.waiting", "id": id, "confirm": confirm_digits(&dpub, eph.public()) })).await;
        let started = Instant::now();
        let r: AResult<String> = loop {
            tokio::time::sleep(POLL).await;
            if !self.phone.lock().unwrap().as_ref().is_some_and(|p| p.id == id) { return None; }   // cancelado
            if started.elapsed() > TTL { break Err(err("pair_not_found", "O computador não aprovou a tempo. Gere um código novo e tente de novo.")); }
            match acc.pairing_call("pairing_fetch", json!({ "p_id": id })).await {
                Ok(v) if v.is_null() => continue,
                Ok(v) => break (|| { let key = eph.shared(&dpub, &dpub, eph.public())?; let s = open(&v, &key, &uid, &id)?; adopt(&data_dir, &s, if fp.is_empty() { v["fp"].as_str().unwrap_or("") } else { &fp }) })(),
                Err(e) if e.code == "pair_not_found" => break Err(err("pair_not_found", "O computador recusou ou o código venceu. Gere um novo no Briks do computador.")),
                Err(e) if e.is_auth() => break Err(e),
                Err(_) => continue,
            }
        };
        *self.phone.lock().unwrap() = None;
        self.finish("request", r, tx).await
    }

    pub fn cancel_phone(&self) { *self.phone.lock().unwrap() = None; }

    async fn finish(&self, op: &str, r: AResult<String>, tx: mpsc::Sender<Value>) -> Option<String> {
        match r {
            Ok(fp) => { let _ = tx.send(json!({ "ev": "pair.result", "op": op, "ok": true, "fingerprint": fp })).await; Some(fp) }
            Err(e) => { let _ = tx.send(fail_ev(op, &e)).await; None }
        }
    }
}

/// Instala a identidade recebida (confere que é válida e que a impressão digital é a anunciada). Devolve a impressão digital.
fn adopt(data_dir: &std::path::Path, secret_b64: &str, expect_fp: &str) -> AResult<String> {
    let id = Identity::from_secret_b64(secret_b64).map_err(|_| err("pair_invalid", "A identidade recebida é inválida."))?;
    if !expect_fp.is_empty() && id.fingerprint() != expect_fp { return Err(err("pair_invalid", "A identidade recebida não confere com a anunciada.")); }
    crate::ipc::install_identity(data_dir, &id).map_err(|_| err("pair", "Não foi possível gravar a identidade neste aparelho."))?;
    Ok(id.fingerprint())
}

#[cfg(test)]
mod unit {
    use super::*;
    #[test]
    fn qr_roundtrip_and_tamper() {
        let key = new_key(); let id = new_id();
        let t = qr_text(&id, &key);
        assert_eq!(parse_qr(&t).unwrap(), (id.clone(), key));
        assert!(parse_qr("https://x").is_err() && parse_qr("briks-pair1.curto.AAAA").is_err());
        let blob = seal("segredo", &key, "u1", &id);
        assert_eq!(open(&blob, &key, "u1", &id).unwrap(), "segredo");
        assert!(open(&blob, &key, "u2", &id).is_err() && open(&blob, &new_key(), "u1", &id).is_err());
        assert!(!serde_json::to_string(&blob).unwrap().contains("segredo"));
    }
    #[test]
    fn ecdh_and_confirmation_match_on_both_sides() {
        let (d, p) = (Eph::new(), Eph::new());
        let k1 = d.shared(p.public(), d.public(), p.public()).unwrap();
        let k2 = p.shared(d.public(), d.public(), p.public()).unwrap();
        assert_eq!(k1, k2);
        assert_eq!(confirm_digits(d.public(), p.public()).len(), 4);
        let evil = Eph::new();   // servidor trocando a chave do celular: conferência e chave mudam
        assert_ne!(confirm_digits(d.public(), evil.public()), confirm_digits(d.public(), p.public()));
        assert!(d.shared("lixo", d.public(), p.public()).is_err());
    }
    /// Amostra para o teste do Android (ZXing lê o QR gerado aqui): `PAIR_QR_SAMPLE=<arquivo> cargo test dump_qr_sample`.
    #[test]
    fn dump_qr_sample() {
        let Ok(path) = std::env::var("PAIR_QR_SAMPLE") else { return };
        let t = qr_text(&new_id(), &new_key());
        let m = qr_matrix(&t).unwrap();
        std::fs::write(path, format!("{t}\n{}\n", m.join("\n"))).unwrap();
    }
    #[test]
    fn code_and_matrix() {
        let c = new_code(); assert!(c.len() == 6 && c.chars().all(|x| x.is_ascii_digit()));
        let m = qr_matrix(&qr_text(&new_id(), &new_key())).unwrap();
        assert!(m.len() >= 29 && m.iter().all(|r| r.len() == m.len()));
    }
}
