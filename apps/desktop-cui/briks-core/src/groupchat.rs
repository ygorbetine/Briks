//! Conversa de texto dos canais de grupo, em tempo real e fora de qualquer sala de voz.
//!
//! O texto do grupo andava só no banco local de cada PC (nunca na rede). Aqui cada grupo tem um canal Realtime próprio
//! (nome derivado do id do grupo, que só os membros conhecem) onde as mensagens vão em broadcast. Não depende do modo de rede da
//! chamada (P2P ou SFU): é o mesmo caminho nos dois. Quem recebe confere que o remetente consta na lista de membros que a UI entregou;
//! nome e texto são limpos e limitados como no chat da sala (`roomchat`). Não há histórico no servidor: quem estava offline recupera
//! pela sincronização de conta (`acctsync`, as mensagens entram no espelho com `peer = "g:<grupo>"`).
use crate::realtime::{self, Realtime, RealtimeCfg, RtEvent};
use crate::signaling::{secure_room_id, topic_name};
use serde_json::{json, Value};
use std::collections::HashSet;
use tokio::sync::mpsc;

pub const MAX_GROUPS: usize = 8;
pub const MAX_MEMBERS: usize = 64;

pub fn topic(group_id: &str) -> String { topic_name("group", &secure_room_id("group", &format!("chat:{group_id}"))) }
pub fn peer_tag(group_id: &str) -> String { format!("g:{group_id}") }

/// Mensagem do broadcast já validada: `(canal, fp, autor, texto, id, ts)`.
pub fn parse(payload: &Value, members: &HashSet<String>, now: u64) -> Option<(String, String, String, String, String, u64)> {
    let fp = payload["fp"].as_str()?;
    if !members.contains(fp) { return None; }
    let channel = payload["channel"].as_str().filter(|c| crate::grouproster::valid_id(c))?.to_string();
    let id = crate::roomchat::clean_id(payload["id"].as_str()?)?;
    let content = crate::roomchat::clean(payload["content"].as_str()?)?;
    let author: String = payload["author"].as_str().unwrap_or("").chars().filter(|c| !c.is_control()).take(64).collect();
    let ts = payload["ts"].as_u64().filter(|t| t.abs_diff(now) < 24 * 3600 * 1000).unwrap_or(now);
    Some((channel, fp.to_string(), if author.trim().is_empty() { "Membro".into() } else { author }, content, id, ts))
}

/// Abre o canal do grupo; cada mensagem válida de outro membro vira um `group.chat` em `tx`.
pub fn spawn(cfg: RealtimeCfg, group_id: String, my_fp: String, members: Vec<String>, tx: mpsc::Sender<Value>) -> Realtime {
    let me = uuid::Uuid::new_v4().to_string();
    let (rt, mut rx) = realtime::connect(cfg, topic(&group_id), me, json!({ "fp": my_fp }));
    let set: HashSet<String> = members.into_iter().collect();
    tokio::spawn(async move {
        let mut limiter = crate::roomchat::Limiter::default();
        while let Some(e) = rx.recv().await {
            let RtEvent::Broadcast { event, payload } = e else { continue };
            if event != "msg" { continue; }
            let now = crate::mesh::now_ms() as u64;
            let Some((channel, fp, author, content, id, ts)) = parse(&payload, &set, now) else { continue };
            if !limiter.allow(&format!("{group_id}|{fp}"), now, 10_000, 12) { continue; }
            // vai para o espelho da conta (outros aparelhos recebem pela sincronização); sem assinatura verificável: só os meus aparelhos leem
            crate::acctsync::tap(&crate::identity::ChatWire { version: 2, kind: "chat.message".into(), channel_id: channel.clone(), id: id.clone(), author_peer_id: fp.clone(), author: author.clone(), content: content.clone(), timestamp: ts, signature: String::new(), package: None }, &peer_tag(&group_id));
            let ev = json!({ "ev": "group.chat", "group": group_id, "channel": channel, "from_fp": fp, "author": author, "content": content, "id": id, "ts": ts });
            if tx.send(ev).await.is_err() { return; }
        }
    });
    rt
}

#[cfg(test)]
mod t {
    use super::*;
    fn mem() -> HashSet<String> { ["fa".to_string(), "fb".to_string()].into_iter().collect() }

    #[test]
    fn accepts_members_and_cleans_text() {
        let p = json!({ "fp": "fa", "channel": "c1", "id": "m-1", "content": "oi\nmundo", "author": "Ana", "ts": 1000 });
        let (ch, fp, au, ct, id, ts) = parse(&p, &mem(), 1000).unwrap();
        assert_eq!((ch.as_str(), fp.as_str(), au.as_str(), ct.as_str(), id.as_str(), ts), ("c1", "fa", "Ana", "oi mundo", "m-1", 1000));
    }

    #[test]
    fn rejects_strangers_bad_ids_and_empty_text() {
        assert!(parse(&json!({ "fp": "intruso", "channel": "c1", "id": "m", "content": "x" }), &mem(), 5).is_none());
        assert!(parse(&json!({ "fp": "fa", "channel": "c 1", "id": "m", "content": "x" }), &mem(), 5).is_none());
        assert!(parse(&json!({ "fp": "fa", "channel": "c1", "id": "m x", "content": "x" }), &mem(), 5).is_none());
        assert!(parse(&json!({ "fp": "fa", "channel": "c1", "id": "m", "content": "  " }), &mem(), 5).is_none());
    }

    #[test]
    fn absurd_timestamps_fall_back_to_now_and_topic_hides_the_group_id() {
        let p = json!({ "fp": "fb", "channel": "c1", "id": "m", "content": "x", "ts": 1 });
        assert_eq!(parse(&p, &mem(), 9_000_000_000_000).unwrap().5, 9_000_000_000_000);
        assert!(!topic("grupo-secreto").contains("grupo-secreto"));
        assert_ne!(topic("a"), crate::grouproster::topic("a"));
    }
}
