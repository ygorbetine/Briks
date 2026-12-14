//! Texto de canal de grupo em tempo real pelo IPC (groupchat.rs): três cores (PC, celular e um intruso) com o Realtime simulado.
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::{json, Value};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};

struct Ui { wr: tokio::net::tcp::OwnedWriteHalf, log: Arc<Mutex<Vec<Value>>>, fp: String }

impl Ui {
    async fn send(&mut self, v: Value) { let mut s = v.to_string(); s.push('\n'); self.wr.write_all(s.as_bytes()).await.unwrap(); }
    async fn wait(&self, secs: u64, what: &str, f: impl Fn(&Value) -> bool) -> Value {
        let end = Instant::now() + Duration::from_secs(secs);
        loop {
            if let Some(v) = self.log.lock().unwrap().iter().find(|v| f(v)).cloned() { return v; }
            if Instant::now() > end { let tail: Vec<String> = self.log.lock().unwrap().iter().rev().take(12).map(|v| v.to_string().chars().take(200).collect()).collect(); panic!("não chegou: {what}\núltimos eventos: {tail:#?}"); }
            tokio::time::sleep(Duration::from_millis(50)).await;
        }
    }
    fn count(&self, f: impl Fn(&Value) -> bool) -> usize { self.log.lock().unwrap().iter().filter(|v| f(v)).count() }
}

async fn app(tag: &str, rt_port: u16, name: &str) -> Ui {
    let dir = std::env::temp_dir().join(format!("briks-gchat-{tag}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir); std::fs::create_dir_all(&dir).unwrap();
    let (l, port) = crate::ipc::bind().await.unwrap();
    let cfg = crate::ipc::Config { data_dir: dir, realtime_url: Some(format!("ws://127.0.0.1:{rt_port}")), realtime_key: Some("chave-de-teste".into()) };
    tokio::spawn(crate::ipc::serve(l, "segredo".into(), cfg));
    let s = tokio::net::TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    let (rd, wr) = s.into_split();
    let log = Arc::new(Mutex::new(vec![]));
    let l2 = log.clone();
    tokio::spawn(async move { let mut lines = BufReader::new(rd).lines(); while let Ok(Some(l)) = lines.next_line().await { if let Ok(v) = serde_json::from_str::<Value>(&l) { l2.lock().unwrap().push(v); } } });
    let mut ui = Ui { wr, log, fp: String::new() };
    ui.send(json!({ "cmd": "hello", "token": "segredo" })).await;
    ui.wait(10, "hello.ok", |v| v["ev"] == "hello.ok").await;
    ui.send(json!({ "cmd": "session.start", "display_name": name })).await;
    ui.fp = ui.wait(10, "session.ready", |v| v["ev"] == "session.ready").await["fingerprint"].as_str().unwrap().to_string();
    ui
}

#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn group_text_reaches_members_only_and_both_directions_work() {
    let port = crate::mock::start(0).await.unwrap();
    let (mut pc, mut cel, mut intruso) = (app("pc", port, "Ana").await, app("cel", port, "Beto").await, app("in", port, "Zé").await);
    let members = json!([pc.fp, cel.fp]);
    for u in [&mut pc, &mut cel] { u.send(json!({ "cmd": "group.chat.watch", "group": "grupo-1", "members": members })).await; }
    // o intruso conhece o id do grupo (pior caso) mas não está na lista de membros que o PC e o celular entregaram
    intruso.send(json!({ "cmd": "group.chat.watch", "group": "grupo-1", "members": [intruso.fp] })).await;
    tokio::time::sleep(Duration::from_millis(1500)).await;

    pc.send(json!({ "cmd": "group.chat.send", "group": "grupo-1", "channel": "geral", "id": "g-pc-0001", "text": "oi do PC\nlinha 2" })).await;
    pc.wait(10, "group.chat.sent", |v| v["ev"] == "group.chat.sent" && v["id"] == "g-pc-0001" && v["ok"] == true).await;
    let m = cel.wait(20, "mensagem do PC no celular", |v| v["ev"] == "group.chat" && v["id"] == "g-pc-0001").await;
    assert_eq!((m["from_fp"].as_str(), m["author"].as_str(), m["channel"].as_str(), m["content"].as_str(), m["group"].as_str()), (Some(pc.fp.as_str()), Some("Ana"), Some("geral"), Some("oi do PC linha 2"), Some("grupo-1")));

    cel.send(json!({ "cmd": "group.chat.send", "group": "grupo-1", "channel": "geral", "id": "g-cel-0001", "text": "oi do celular" })).await;
    let r = pc.wait(20, "resposta do celular no PC", |v| v["ev"] == "group.chat" && v["id"] == "g-cel-0001").await;
    assert_eq!(r["from_fp"], cel.fp.as_str());

    // quem não é membro (pela lista de cada observador) não vê nada, e mensagem de um não membro é descartada
    intruso.send(json!({ "cmd": "group.chat.send", "group": "grupo-1", "channel": "geral", "id": "g-in-0001", "text": "intruso" })).await;
    tokio::time::sleep(Duration::from_secs(3)).await;
    assert_eq!(pc.count(|v| v["ev"] == "group.chat" && v["id"] == "g-in-0001"), 0);
    assert_eq!(cel.count(|v| v["ev"] == "group.chat" && v["id"] == "g-in-0001"), 0);
    assert_eq!(intruso.count(|v| v["ev"] == "group.chat" && v["id"] == "g-pc-0001"), 0, "o intruso não está na lista de membros dele mesmo? ele só lê quem consta nela");
    // enviar sem observar o grupo falha de forma visível
    cel.send(json!({ "cmd": "group.chat.send", "group": "outro", "channel": "geral", "id": "g-x-0001", "text": "x" })).await;
    cel.wait(10, "falha visível", |v| v["ev"] == "group.chat.sent" && v["ok"] == false).await;
}
