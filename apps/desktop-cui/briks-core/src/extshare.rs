//! Fonte EXTERNA de vídeo/áudio e gancho de saída do receptor, usados pelo app Android (ver docs/plans/mobile-transmissao.md).
//! * Envio: o Kotlin captura (MediaProjection), codifica H.264 por hardware (MediaCodec) e entrega cada unidade de acesso aqui;
//!   daqui ela segue o MESMO caminho do desktop (`VideoOut::publish`: pacer RTP, NACK, FEC), em P2P e em SFU.
//! * Recepção: com um "tap" instalado, a thread de decodificação entrega a unidade de acesso crua ao Kotlin (MediaCodec por hardware) em
//!   vez de decodificar em software.
//! * Áudio do sistema: PCM estéreo 48 kHz entregue pelo Kotlin entra na mixagem de `procaudio` como a fonte 0.
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::{json, Value};
use tokio::sync::mpsc;

use crate::codec::Codec;
use crate::share::{Sender, VideoOut};

struct Ext {
    out: VideoOut,
    idr: Arc<AtomicBool>,
    ev: mpsc::Sender<Value>,
    gen: u64,
    label: String,
    fps: u32,
    kbps: u32,
    max_h: usize,
    last: Mutex<Option<Instant>>,
    dims: Mutex<(usize, usize)>,
    bytes: AtomicU64,
    frames: AtomicU64,
}

static CUR: Mutex<Option<Arc<Ext>>> = Mutex::new(None);

fn cur() -> Option<Arc<Ext>> { CUR.lock().unwrap_or_else(|e| e.into_inner()).clone() }

/// Chamado por `share::start_sender` quando a fonte é `SourceKind::External`.
pub fn start(gen: u64, idr: Arc<AtomicBool>, cfg: crate::share::ShareCfg, out: VideoOut, ev: mpsc::Sender<Value>) -> Result<Sender, String> {
    let stop = Arc::new(AtomicBool::new(false));
    idr.store(true, Ordering::Relaxed);
    let e = Arc::new(Ext { out, idr: idr.clone(), ev: ev.clone(), gen, label: cfg.label.clone(), fps: cfg.fps, kbps: cfg.kbps, max_h: cfg.height,
        last: Mutex::new(None), dims: Mutex::new((0, 0)), bytes: AtomicU64::new(0), frames: AtomicU64::new(0) });
    *CUR.lock().unwrap_or_else(|x| x.into_inner()) = Some(e.clone());
    let st = stop.clone();
    std::thread::Builder::new().name("briks-extshare".into()).spawn(move || {
        let mut win = Instant::now();
        while !st.load(Ordering::Relaxed) {
            std::thread::sleep(Duration::from_millis(100));
            if win.elapsed() >= Duration::from_secs(1) {
                let secs = win.elapsed().as_secs_f64(); win = Instant::now();
                let (f, b) = (e.frames.swap(0, Ordering::Relaxed), e.bytes.swap(0, Ordering::Relaxed));
                let (w, h) = *e.dims.lock().unwrap_or_else(|x| x.into_inner());
                let _ = e.ev.try_send(json!({ "ev": "share.stats", "gen": e.gen, "fps": (f as f64 / secs * 10.0).round() / 10.0, "kbps": (b as f64 * 8.0 / 1000.0 / secs).round(), "w": w, "h": h, "external": true }));
            }
        }
        { let mut g = CUR.lock().unwrap_or_else(|x| x.into_inner()); if g.as_ref().is_some_and(|c| Arc::ptr_eq(c, &e)) { *g = None; } }
        let _ = e.ev.try_send(json!({ "ev": "share.local", "gen": e.gen, "state": "off", "reason": "" }));
    }).map_err(|x| x.to_string())?;
    Ok(Sender::external(stop, idr))
}

/// Uma unidade de acesso H.264 (Annex-B, com SPS/PPS no quadro-chave) vinda do codificador do Android. `false` = não há transmissão externa ativa.
pub fn push(au: Vec<u8>, w: usize, h: usize) -> bool {
    let Some(e) = cur() else { return false };
    if au.is_empty() { return true; }
    let samples = {
        let mut l = e.last.lock().unwrap_or_else(|x| x.into_inner());
        let s = l.map(|t| (t.elapsed().as_secs_f64().min(1.0) * 90_000.0) as u32).unwrap_or(90_000 / e.fps.max(1));
        *l = Some(Instant::now()); s
    };
    let first = { let mut d = e.dims.lock().unwrap_or_else(|x| x.into_inner()); let f = *d == (0, 0) || *d != (w, h); *d = (w, h); f };
    if first {
        let _ = e.ev.try_send(json!({ "ev": "share.local", "gen": e.gen, "state": "on", "w": w, "h": h, "fps": e.fps, "kbps": e.kbps, "src_w": w, "src_h": h,
            "label": e.label, "encoder": "MediaCodec", "codec": "h264", "hardware": true, "max_h": e.max_h, "max_fps": e.fps }));
    }
    e.bytes.fetch_add(au.len() as u64, Ordering::Relaxed); e.frames.fetch_add(1, Ordering::Relaxed);
    let pace = ((e.kbps.max(600) as f64) * 1000.0 * 2.5) as u32;
    e.out.publish(au, samples, pace);
    true
}

/// O Kotlin consulta isto ~10x/s: houve PLI/novo espectador, então o próximo quadro deve ser um quadro-chave.
pub fn take_idr() -> bool { cur().map(|e| e.idr.swap(false, Ordering::Relaxed)).unwrap_or(false) }

// ---------------------------------------------------------------- gancho de saída do receptor (assistir)
/// (peer, codec, unidade de acesso crua). Unidade vazia = o decodificador foi reiniciado (voltou a assistir): o MediaCodec deve dar flush.
pub type AuTap = Arc<dyn Fn(&str, Codec, &[u8]) + Send + Sync>;
static TAP: Mutex<Option<AuTap>> = Mutex::new(None);
pub fn set_tap(t: Option<AuTap>) { *TAP.lock().unwrap_or_else(|e| e.into_inner()) = t; }
pub fn tap() -> Option<AuTap> { TAP.lock().unwrap_or_else(|e| e.into_inner()).clone() }

// ---------------------------------------------------------------- áudio do sistema (AudioPlaybackCapture)
static AUDIO: Mutex<Option<Arc<Mutex<std::collections::VecDeque<f32>>>>> = Mutex::new(None);

/// PCM s16 estéreo intercalado a 48 kHz.
pub fn push_audio(pcm: &[i16]) {
    let g = AUDIO.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(r) = g.as_ref() { let mut r = r.lock().unwrap_or_else(|e| e.into_inner()); if r.len() < 48_000 * 2 { r.extend(pcm.iter().map(|s| *s as f32 / 32768.0)); } }
}

/// Registra o anel da fonte de áudio 0 do `procaudio` e espera até `stop` (a thread da fonte vive enquanto a mixagem pedir).
pub fn run_audio_source(ring: Arc<Mutex<std::collections::VecDeque<f32>>>, stop: Arc<AtomicBool>) {
    *AUDIO.lock().unwrap_or_else(|e| e.into_inner()) = Some(ring.clone());
    while !stop.load(Ordering::Relaxed) { std::thread::sleep(Duration::from_millis(50)); }
    let mut g = AUDIO.lock().unwrap_or_else(|e| e.into_inner());
    if g.as_ref().is_some_and(|r| Arc::ptr_eq(r, &ring)) { *g = None; }
}
