//! Áudio da transmissão: só o som dos processos escolhidos, via WASAPI *process loopback* (Windows 10 2004+).
//! Uma captura por processo (árvore de processos incluída), mixadas e codificadas em Opus estéreo numa faixa própria.
//! Modos: `Tree(pid)` = "Da fonte" (a janela transmitida); `Pids` = "Escolher apps"; `AllExcept` = tudo que toca, menos o próprio
//! Briks e o Discord (tela inteira); a lista é reavaliada a cada 2 s para pegar apps que começarem a tocar depois.
use std::collections::{HashMap, VecDeque};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use bytes::Bytes;
use serde_json::{json, Value};
use webrtc::api::media_engine::MIME_TYPE_OPUS;
use webrtc::media::Sample;
use webrtc::rtp_transceiver::rtp_codec::RTCRtpCodecCapability;
use webrtc::track::track_local::track_local_static_sample::TrackLocalStaticSample;
#[cfg(windows)]
use windows::core::{implement, Interface, Ref, HRESULT, PWSTR};
#[cfg(windows)]
use windows::Win32::Foundation::{CloseHandle, HANDLE, WAIT_OBJECT_0};
#[cfg(windows)]
use windows::Win32::Media::Audio::Endpoints::IAudioMeterInformation;
#[cfg(windows)]
use windows::Win32::Media::Audio::*;
#[cfg(windows)]
use windows::Win32::System::Com::StructuredStorage::PROPVARIANT;
#[cfg(windows)]
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, BLOB, CLSCTX_ALL, COINIT_MULTITHREADED};
#[cfg(windows)]
use windows::Win32::System::Threading::{CreateEventW, OpenProcess, QueryFullProcessImageNameW, SetEvent, WaitForSingleObject, PROCESS_NAME_FORMAT, PROCESS_QUERY_LIMITED_INFORMATION};
#[cfg(windows)]
use windows::Win32::System::Variant::VT_BLOB;

pub const RATE: u32 = 48_000;
const FRAME: usize = 960; // 20 ms

/// Processos nunca capturados no modo "tudo": o próprio Briks (a UI e o core tocam as vozes da chamada) e o Discord.
pub fn excluded_exe(exe: &str) -> bool {
    let e = exe.to_lowercase();
    e.starts_with("briks") || e.starts_with("discord")
}

#[derive(Debug, Clone, PartialEq)]
pub enum AudioMode {
    None,
    Tree(u32),
    Pids(Vec<u32>),
    AllExcept,
    /// Só testes: bipe sintético de 1 kHz por 100 ms no início de cada segundo do relógio, só no canal esquerdo (prova de estéreo
    /// e de sincronia A/V, sem depender de placa de som nem de outro processo).
    TestBeep,
}

pub fn new_audio_track() -> Arc<TrackLocalStaticSample> {
    Arc::new(TrackLocalStaticSample::new(
        RTCRtpCodecCapability { mime_type: MIME_TYPE_OPUS.to_owned(), clock_rate: RATE, channels: 2, sdp_fmtp_line: "minptime=10;useinbandfec=1;usedtx=1".into(), rtcp_feedback: vec![] },
        crate::share::AUDIO_TRACK_ID.into(),
        "briks-screen".into(),
    ))
}

#[cfg(windows)]
pub fn exe_of(pid: u32) -> String {
    unsafe {
        let Ok(h) = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) else { return String::new() };
        let mut buf = [0u16; 520];
        let mut len = buf.len() as u32;
        let ok = QueryFullProcessImageNameW(h, PROCESS_NAME_FORMAT(0), PWSTR(buf.as_mut_ptr()), &mut len).is_ok();
        let _ = CloseHandle(h);
        if !ok { return String::new(); }
        let p = String::from_utf16_lossy(&buf[..len as usize]);
        p.rsplit(['\\', '/']).next().unwrap_or("").to_string()
    }
}

#[cfg(windows)]
/// A captura por processo (WASAPI process loopback) exige Windows 10 build 20348+ / Windows 11 (build >= 20348 no número do sistema).
pub fn process_loopback_supported() -> bool { windows_build() >= 20348 }

#[cfg(windows)]
#[repr(C)]
struct OsVer { size: u32, major: u32, minor: u32, build: u32, platform: u32, csd: [u16; 128] }
#[cfg(windows)]
#[link(name = "ntdll")]
extern "system" { fn RtlGetVersion(v: *mut OsVer) -> i32; }
#[cfg(windows)]
pub fn windows_build() -> u32 {
    let mut v = OsVer { size: std::mem::size_of::<OsVer>() as u32, major: 0, minor: 0, build: 0, platform: 0, csd: [0; 128] };
    if unsafe { RtlGetVersion(&mut v) } == 0 { v.build } else { 0 }
}

#[cfg(windows)]
/// Nome do dispositivo padrão de *comunicação* do Windows (o que Discord/Teams/Zoom usam), para entrada ou saída.
/// None se não houver ou se a consulta falhar (aí vale o padrão comum do cpal).
pub fn comm_default_name(input: bool) -> Option<String> {
    use windows::Win32::Devices::FunctionDiscovery::PKEY_Device_FriendlyName;
    use windows::Win32::System::Com::{CoTaskMemFree, STGM_READ};
    use windows::Win32::System::Com::StructuredStorage::PropVariantToStringAlloc;
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let en = CoCreateInstance::<_, IMMDeviceEnumerator>(&MMDeviceEnumerator, None, CLSCTX_ALL).ok()?;
        let dev = en.GetDefaultAudioEndpoint(if input { eCapture } else { eRender }, eCommunications).ok()?;
        let store = dev.OpenPropertyStore(STGM_READ).ok()?;
        let pv = store.GetValue(&PKEY_Device_FriendlyName).ok()?;
        let w = PropVariantToStringAlloc(&pv).ok()?;
        let name = w.to_string().ok();
        CoTaskMemFree(Some(w.0 as *const _));
        name.filter(|n| !n.trim().is_empty())
    }
}

#[cfg(windows)]
/// Apps com sessão de áudio na saída padrão: [{pid, exe, name, playing}] ("playing" = som saindo agora).
pub fn list_apps() -> Vec<Value> {
    let mut out: Vec<Value> = vec![];
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let Ok(en) = CoCreateInstance::<_, IMMDeviceEnumerator>(&MMDeviceEnumerator, None, CLSCTX_ALL) else { return out };
        let Ok(dev) = en.GetDefaultAudioEndpoint(eRender, eConsole) else { return out };
        let Ok(mgr) = dev.Activate::<IAudioSessionManager2>(CLSCTX_ALL, None) else { return out };
        let Ok(list) = mgr.GetSessionEnumerator() else { return out };
        let mut seen: HashMap<u32, usize> = HashMap::new();
        for i in 0..list.GetCount().unwrap_or(0) {
            let Ok(c) = list.GetSession(i) else { continue };
            let Ok(c2) = c.cast::<IAudioSessionControl2>() else { continue };
            let pid = c2.GetProcessId().unwrap_or(0);
            if pid == 0 { continue; }
            let active = c.GetState().map(|s| s == AudioSessionStateActive).unwrap_or(false);
            let peak = c.cast::<IAudioMeterInformation>().ok().and_then(|m| m.GetPeakValue().ok()).unwrap_or(0.0);
            let playing = active && peak > 0.0005;
            let peak = if active { peak } else { 0.0 };
            let exe = exe_of(pid);
            if exe.is_empty() { continue; }
            if let Some(&k) = seen.get(&pid) { if playing { out[k]["playing"] = json!(true); } if peak as f64 > out[k]["peak"].as_f64().unwrap_or(0.0) { out[k]["peak"] = json!(peak); } continue; }
            let name = exe.trim_end_matches(".exe").trim_end_matches(".EXE").to_string();
            seen.insert(pid, out.len());
            out.push(json!({ "pid": pid, "exe": exe, "name": name, "playing": playing, "peak": peak, "excluded": excluded_exe(&exe) }));
        }
    }
    out
}

// ---------------------------------------------------------------------------------------------------------------------
// Captura de um processo
// ---------------------------------------------------------------------------------------------------------------------
#[cfg(windows)]
#[implement(IActivateAudioInterfaceCompletionHandler)]
struct Done(isize);
#[cfg(windows)]
impl IActivateAudioInterfaceCompletionHandler_Impl for Done_Impl {
    fn ActivateCompleted(&self, _op: Ref<'_, IActivateAudioInterfaceAsyncOperation>) -> windows::core::Result<()> {
        unsafe { let _ = SetEvent(HANDLE(self.0 as *mut _)); }
        Ok(())
    }
}

type Ring = Arc<Mutex<VecDeque<f32>>>; // estéreo intercalado, 48 kHz

#[cfg(windows)]
/// Captura o áudio da árvore do processo `pid` até `stop`. Bloqueante (rode numa thread).
fn capture_pid(pid: u32, ring: Ring, stop: Arc<AtomicBool>) -> Result<(), String> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let mut params = AUDIOCLIENT_ACTIVATION_PARAMS::default();
        params.ActivationType = AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK;
        params.Anonymous.ProcessLoopbackParams = AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS { TargetProcessId: pid, ProcessLoopbackMode: PROCESS_LOOPBACK_MODE_INCLUDE_TARGET_PROCESS_TREE };
        let mut pv = std::mem::ManuallyDrop::new(PROPVARIANT::default());
        {
            let a = &mut *pv.Anonymous.Anonymous;
            a.vt = VT_BLOB;
            a.Anonymous.blob = BLOB { cbSize: std::mem::size_of::<AUDIOCLIENT_ACTIVATION_PARAMS>() as u32, pBlobData: &mut params as *mut _ as *mut u8 };
        }
        let ev = CreateEventW(None, false, false, None).map_err(|e| e.to_string())?;
        let handler: IActivateAudioInterfaceCompletionHandler = Done(ev.0 as isize).into();
        let op = ActivateAudioInterfaceAsync(VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK, &IAudioClient::IID, Some(&*pv as *const PROPVARIANT), &handler).map_err(|e| format!("loopback de processo indisponível: {e}"))?;
        if WaitForSingleObject(ev, 5000) != WAIT_OBJECT_0 { let _ = CloseHandle(ev); return Err("ativação do áudio demorou demais".into()); }
        let _ = CloseHandle(ev);
        let (mut hr, mut unk) = (HRESULT(0), None);
        op.GetActivateResult(&mut hr, &mut unk).map_err(|e| e.to_string())?;
        hr.ok().map_err(|e| format!("ativação do áudio: {e}"))?;
        let client: IAudioClient = unk.ok_or("sem cliente de áudio")?.cast().map_err(|e| e.to_string())?;
        let fmt = WAVEFORMATEX { wFormatTag: 1, nChannels: 2, nSamplesPerSec: RATE, nAvgBytesPerSec: RATE * 4, nBlockAlign: 4, wBitsPerSample: 16, cbSize: 0 };
        client.Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK | AUDCLNT_STREAMFLAGS_EVENTCALLBACK | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY, 0, 0, &fmt, None).map_err(|e| format!("Initialize: {e}"))?;
        let cap: IAudioCaptureClient = client.GetService().map_err(|e| e.to_string())?;
        let tick = CreateEventW(None, false, false, None).map_err(|e| e.to_string())?;
        // a partir daqui o evento é fechado em qualquer saída (inclusive erro)
        if let Err(e) = client.SetEventHandle(tick).and_then(|_| client.Start()) { let _ = CloseHandle(tick); return Err(e.to_string()); }
        while !stop.load(Ordering::Relaxed) {
            WaitForSingleObject(tick, 100);
            loop {
                let n = match cap.GetNextPacketSize() { Ok(n) => n, Err(_) => { stop_client(&client, tick); return Ok(()); } };
                if n == 0 { break; }
                let (mut p, mut frames, mut flags) = (std::ptr::null_mut(), 0u32, 0u32);
                if cap.GetBuffer(&mut p, &mut frames, &mut flags, None, None).is_err() { break; }
                {
                    let mut r = ring.lock().unwrap();
                    if flags & (AUDCLNT_BUFFERFLAGS_SILENT.0 as u32) != 0 || p.is_null() { r.extend(std::iter::repeat(0.0).take(frames as usize * 2)); }
                    else { let s = std::slice::from_raw_parts(p as *const i16, frames as usize * 2); r.extend(s.iter().map(|v| *v as f32 / 32768.0)); }
                    let max = RATE as usize; // 0,5 s estéreo
                    if r.len() > max { let d = r.len() - max; r.drain(..d); }
                }
                let _ = cap.ReleaseBuffer(frames);
            }
        }
        stop_client(&client, tick);
        Ok(())
    }
}
#[cfg(windows)]
unsafe fn stop_client(c: &IAudioClient, tick: HANDLE) { let _ = c.Stop(); let _ = CloseHandle(tick); }

// ---------------------------------------------------------------------------------------------------------------------
// Mixagem + Opus
// ---------------------------------------------------------------------------------------------------------------------
#[derive(Default)]
pub struct AudioStats {
    pub frames: AtomicU64,
    /// pico (x1000) do último segundo
    pub peak_milli: AtomicU64,
    pub sources: AtomicU64,
}

pub struct ProcAudio {
    stop: Arc<AtomicBool>,
    mode: Arc<Mutex<AudioMode>>,
    /// 1.4.1: "Sem áudio" ao vivo. A faixa continua aberta (nada a renegociar): só deixa de sair som, na hora e sem esperar a varredura de 2 s.
    muted: Arc<AtomicBool>,
    /// troca de modo ao vivo: a próxima volta do laço reavalia as fontes na hora (só o áudio mexe; o vídeo nem sabe)
    rescan: Arc<AtomicBool>,
    pub stats: Arc<AudioStats>,
}
impl ProcAudio {
    pub fn stop(&self) { self.stop.store(true, Ordering::Relaxed); }
    pub fn set_mode(&self, m: AudioMode) { *self.mode.lock().unwrap() = m; self.rescan.store(true, Ordering::Relaxed); }
    pub fn set_muted(&self, m: bool) { self.muted.store(m, Ordering::Relaxed); }
    pub fn is_muted(&self) -> bool { self.muted.load(Ordering::Relaxed) }
}
impl Drop for ProcAudio { fn drop(&mut self) { self.stop(); } }

struct Src { ring: Ring, stop: Arc<AtomicBool>, dead: Arc<AtomicBool> }

/// Cada captura já inclui a árvore inteira do processo: se a lista tem um processo e um descendente dele (o Chrome, o Edge e muitos
/// jogos tocam por um filho do mesmo executável), o som entraria duas vezes na mistura. Fica só o ancestral.
fn drop_descendants(want: Vec<u32>, parents: &HashMap<u32, u32>) -> Vec<u32> {
    let set: std::collections::HashSet<u32> = want.iter().copied().collect();
    let mut out: Vec<u32> = vec![];
    for &pid in &want {
        let (mut p, mut covered, mut hops) = (pid, false, 0);
        // limite de passos: PIDs reaproveitados podem formar um ciclo na lista de pais
        while let Some(&up) = parents.get(&p) {
            if up == 0 || up == pid || hops >= 64 { break; }
            if set.contains(&up) { covered = true; break; }
            p = up;
            hops += 1;
        }
        if !covered && !out.contains(&pid) { out.push(pid); }
    }
    out
}

/// pid -> pid do pai, de todos os processos agora.
#[cfg(windows)]
fn parent_map() -> HashMap<u32, u32> {
    use windows::Win32::System::Diagnostics::ToolHelp::{CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W, TH32CS_SNAPPROCESS};
    let mut m = HashMap::new();
    unsafe {
        let Ok(snap) = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0) else { return m };
        let mut e = PROCESSENTRY32W { dwSize: std::mem::size_of::<PROCESSENTRY32W>() as u32, ..Default::default() };
        let mut ok = Process32FirstW(snap, &mut e).is_ok();
        while ok {
            m.insert(e.th32ProcessID, e.th32ParentProcessID);
            ok = Process32NextW(snap, &mut e).is_ok();
        }
        let _ = CloseHandle(snap);
    }
    m
}
#[cfg(not(windows))]
fn parent_map() -> HashMap<u32, u32> { HashMap::new() }

/// Processos a capturar, sem repetir o que já vem dentro da árvore de outro.
fn wanted(mode: &AudioMode) -> Vec<u32> {
    let v = listed(mode);
    if v.len() < 2 { v } else { drop_descendants(v, &parent_map()) }
}

fn listed(mode: &AudioMode) -> Vec<u32> {
    match mode {
        AudioMode::None | AudioMode::TestBeep => vec![],
        // "Da fonte" numa janela: a árvore do processo da janela e também as sessões de áudio do MESMO executável que vivem fora
        // dela (apps que tocam por um processo irmão)
        AudioMode::Tree(p) => { let exe = exe_of(*p).to_lowercase(); let mut v = vec![*p];
            if !exe.is_empty() { for a in list_apps() { if a["exe"].as_str().map(|e| e.to_lowercase()) == Some(exe.clone()) { if let Some(q) = a["pid"].as_u64() { if !v.contains(&(q as u32)) { v.push(q as u32); } } } } }
            v }
        AudioMode::Pids(v) => v.clone(),
        AudioMode::AllExcept => list_apps().iter().filter(|a| a["excluded"] != true).filter_map(|a| a["pid"].as_u64().map(|p| p as u32)).collect(),
    }
}

/// Inicia a captura/mixagem/codificação. `sink`: se dado, recebe os quadros mixados (testes) em vez de só a faixa.
pub fn start(mode: AudioMode, track: Arc<TrackLocalStaticSample>) -> ProcAudio {
    let stop = Arc::new(AtomicBool::new(false));
    let stats = Arc::new(AudioStats::default());
    let mode = Arc::new(Mutex::new(mode));
    let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel::<Vec<u8>>();
    tokio::spawn(async move { while let Some(p) = rx.recv().await { let _ = track.write_sample(&Sample { data: Bytes::from(p), duration: Duration::from_millis(20), ..Default::default() }).await; } });
    let muted = Arc::new(AtomicBool::new(false));
    let rescan = Arc::new(AtomicBool::new(false));
    let (st, sts, md, mu, rs) = (stop.clone(), stats.clone(), mode.clone(), muted.clone(), rescan.clone());
    std::thread::spawn(move || {
        let mut enc = match opus::Encoder::new(RATE, opus::Channels::Stereo, opus::Application::Audio) { Ok(e) => e, Err(_) => return };
        let _ = enc.set_bitrate(opus::Bitrate::Bits(128_000));
        let _ = enc.set_inband_fec(true);   // FEC interno do Opus: um pacote perdido é reconstruído a partir do seguinte
        let _ = enc.set_packet_loss_perc(5);
        let mut beep_phase = 0.0f32;
        let mut srcs: HashMap<u32, Src> = HashMap::new();
        let mut last_scan = Instant::now() - Duration::from_secs(10);
        let mut next = Instant::now();
        let (mut out, mut mix) = (vec![0u8; 4000], vec![0.0f32; FRAME * 2]);
        let (mut peak, mut peak_t) = (0.0f32, Instant::now());
        while !st.load(Ordering::Relaxed) {
            if last_scan.elapsed() > Duration::from_secs(2) || rs.swap(false, Ordering::Relaxed) {
                last_scan = Instant::now();
                let want = wanted(&md.lock().unwrap());
                srcs.retain(|pid, s| { let keep = want.contains(pid) && !s.dead.load(Ordering::Relaxed); if !keep { s.stop.store(true, Ordering::Relaxed); } keep });
                for pid in want {
                    if srcs.contains_key(&pid) { continue; }
                    let s = Src { ring: Arc::new(Mutex::new(VecDeque::new())), stop: Arc::new(AtomicBool::new(false)), dead: Arc::new(AtomicBool::new(false)) };
                    let (ring, sp, dead) = (s.ring.clone(), s.stop.clone(), s.dead.clone());
                    std::thread::spawn(move || { if let Err(e) = capture_pid(pid, ring, sp) { if std::env::var("BRIKS_SHARE_DEBUG").is_ok() { eprintln!("[áudio] pid {pid}: {e}"); } } dead.store(true, Ordering::Relaxed); });
                    srcs.insert(pid, s);
                }
                sts.sources.store(srcs.len() as u64, Ordering::Relaxed);
            }
            let now = Instant::now();
            if now < next { std::thread::sleep((next - now).min(Duration::from_millis(5))); continue; }
            next += Duration::from_millis(20);
            if next + Duration::from_millis(200) < now { next = now; }
            if mu.load(Ordering::Relaxed) { for s in srcs.values() { s.ring.lock().unwrap().clear(); } continue; }   // sem áudio: descarta o que chegou e não envia nada
            mix.iter_mut().for_each(|v| *v = 0.0);
            let mut any = false;
            let beep = *md.lock().unwrap() == AudioMode::TestBeep;   // lido a cada quadro: o modo também muda ao vivo (share.audio.set)
            if beep {
                // o quadro cobre os 20 ms que acabaram de passar (como numa captura de verdade)
                let ms0 = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_micros() as u64).unwrap_or(0).saturating_sub(20_000);
                for i in 0..FRAME {
                    let t_ms = (ms0 + i as u64 * 1_000_000 / RATE as u64) / 1000 % 1000;
                    if t_ms < 100 { mix[i * 2] = 0.5 * beep_phase.sin(); beep_phase += 2.0 * std::f32::consts::PI * 1000.0 / RATE as f32; any = true; } else { beep_phase = 0.0; }
                }
                any = true;   // envia também o silêncio: o receptor precisa vê-lo para detectar o início do bipe
            }
            for s in srcs.values() {
                let mut r = s.ring.lock().unwrap();
                if r.len() < FRAME * 2 { continue; }
                while r.len() > FRAME * 2 * 6 { r.drain(..FRAME * 2); } // atrasado: descarta o antigo
                for (m, v) in mix.iter_mut().zip(r.drain(..FRAME * 2)) { *m += v; }
                any = true;
            }
            if any { for v in mix.iter_mut() { *v = v.clamp(-1.0, 1.0); peak = peak.max(v.abs()); } }
            // o nível sai a cada segundo também no silêncio (senão o painel ficaria com o último valor para sempre)
            if peak_t.elapsed() > Duration::from_secs(1) { sts.peak_milli.store((peak * 1000.0) as u64, Ordering::Relaxed); peak = 0.0; peak_t = Instant::now(); }
            if !any { continue; } // silêncio: não envia nada (DTX de fato)
            if let Ok(n) = enc.encode_float(&mix, &mut out) { let _ = tx.send(out[..n].to_vec()); sts.frames.fetch_add(1, Ordering::Relaxed); }
        }
        for s in srcs.values() { s.stop.store(true, Ordering::Relaxed); }
    });
    ProcAudio { stop, mode, muted, rescan, stats }
}

#[cfg(all(test, windows))]
mod tests {
    use super::*;

    /// 1.4.1: ligar/desligar o áudio da transmissão ao vivo: mudo, nenhum quadro sai; desmutado, volta a sair; a faixa é a mesma.
    #[tokio::test(flavor = "multi_thread")]
    async fn muting_stops_frames_and_unmuting_resumes_them() {
        let track = new_audio_track();
        let pa = start(AudioMode::TestBeep, track);
        tokio::time::sleep(Duration::from_millis(700)).await;
        let f0 = pa.stats.frames.load(Ordering::Relaxed);
        assert!(f0 > 5, "com áudio saem quadros ({f0})");
        pa.set_muted(true);
        tokio::time::sleep(Duration::from_millis(150)).await;
        let f1 = pa.stats.frames.load(Ordering::Relaxed);
        tokio::time::sleep(Duration::from_millis(500)).await;
        let f2 = pa.stats.frames.load(Ordering::Relaxed);
        assert_eq!(f1, f2, "mudo: nenhum quadro novo ({f1} -> {f2})");
        assert!(pa.is_muted());
        pa.set_muted(false);
        tokio::time::sleep(Duration::from_millis(500)).await;
        let f3 = pa.stats.frames.load(Ordering::Relaxed);
        assert!(f3 > f2 + 5, "desmutado volta a sair ({f2} -> {f3})");
        pa.stop();
    }

    /// 1.6: o nível do áudio transmitido aparece enquanto toca e volta a zero quando para (o painel avisa "não está tocando nada").
    #[tokio::test(flavor = "multi_thread")]
    async fn level_follows_the_audio_and_drops_to_zero_in_silence() {
        let pa = start(AudioMode::TestBeep, new_audio_track());
        tokio::time::sleep(Duration::from_millis(2300)).await;
        assert!(pa.stats.peak_milli.load(Ordering::Relaxed) > 100, "com som o nível sobe");
        pa.set_mode(AudioMode::None);   // troca ao vivo: só o áudio muda, a faixa e o laço seguem
        tokio::time::sleep(Duration::from_millis(2600)).await;
        assert_eq!(pa.stats.peak_milli.load(Ordering::Relaxed), 0, "sem som o nível cai a zero");
        let f = pa.stats.frames.load(Ordering::Relaxed);
        pa.set_mode(AudioMode::TestBeep);
        tokio::time::sleep(Duration::from_millis(900)).await;
        assert!(pa.stats.frames.load(Ordering::Relaxed) > f + 5, "voltar a um modo com som retoma os quadros sem reiniciar");
        pa.stop();
    }

    #[test]
    fn process_loopback_support_matches_the_windows_build() {
        let b = windows_build();
        eprintln!("build do Windows: {b}");
        assert!(b > 0);
        assert_eq!(process_loopback_supported(), b >= 20348);
    }

    /// Modo janela: o processo da janela e o filho que toca o som não podem ser capturados os dois (som dobrado).
    #[test]
    fn a_child_of_a_captured_process_is_not_captured_again() {
        // 10 (janela) -> 11 -> 12 (toca o som); 20 é outro app; 30 e 31 se apontam (PIDs reaproveitados)
        let parents: HashMap<u32, u32> = [(10, 1), (11, 10), (12, 11), (20, 1), (30, 31), (31, 30)].into();
        assert_eq!(drop_descendants(vec![10, 12, 20, 12], &parents), vec![10, 20]);
        assert_eq!(drop_descendants(vec![12, 20], &parents), vec![12, 20]);
        assert_eq!(drop_descendants(vec![30], &parents), vec![30]);
    }

    /// Lista de processos de verdade: este teste aparece com o pai dele.
    #[test]
    fn parent_map_knows_this_process() {
        assert!(parent_map().get(&std::process::id()).is_some_and(|p| *p > 0));
    }

    #[test]
    fn exclusion_list_covers_briks_and_discord() {
        assert!(excluded_exe("Briks.exe") && excluded_exe("briks-core.exe") && excluded_exe("Discord.exe") && excluded_exe("DiscordPTB.exe"));
        assert!(!excluded_exe("Spotify.exe") && !excluded_exe("chrome.exe"));
    }

    /// Lista real das sessões de áudio desta máquina (não toca nada): mostra quem seria capturado e quem fica de fora.
    #[test]
    fn lists_audio_sessions_and_marks_briks_and_discord_as_excluded() {
        let apps = list_apps();
        for a in &apps { eprintln!("sessão de áudio: {} (pid {}) tocando={} excluído={}", a["exe"], a["pid"], a["playing"], a["excluded"]); }
        for a in &apps { let e = a["exe"].as_str().unwrap_or("").to_lowercase(); assert_eq!(a["excluded"] == true, e.starts_with("briks") || e.starts_with("discord"), "{a}"); }
        let all: Vec<u32> = wanted(&AudioMode::AllExcept);
        for a in apps.iter().filter(|a| a["excluded"] == true) { assert!(!all.contains(&(a["pid"].as_u64().unwrap() as u32)), "excluído entrou na captura: {a}"); }
    }

    /// Toca um WAV do Windows num processo filho (PowerShell) e mede: capturando o PID dele chega som; capturando outro PID
    /// (um irmão mudo) não chega nada. Emite som de verdade por ~3 s: não roda por padrão.
    #[test]
    #[ignore]
    fn captures_only_the_target_process() {
        let wav = r"C:\Windows\Media\Alarm01.wav";
        let mut child = std::process::Command::new("powershell").args(["-NoProfile", "-Command", &format!("$p = New-Object Media.SoundPlayer '{wav}'; $p.PlayLooping(); Start-Sleep -Seconds 5")]).spawn().expect("powershell");
        std::thread::sleep(Duration::from_millis(1500));
        let apps = list_apps();
        eprintln!("apps com áudio: {}", serde_json::to_string(&apps).unwrap());
        let measure = |pid: u32| {
            let ring: Ring = Arc::new(Mutex::new(VecDeque::new()));
            let stop = Arc::new(AtomicBool::new(false));
            let (r2, s2) = (ring.clone(), stop.clone());
            let t = std::thread::spawn(move || capture_pid(pid, r2, s2));
            let (mut peak, mut n, mut sq) = (0.0f32, 0usize, 0.0f64);
            let t0 = Instant::now();
            while t0.elapsed() < Duration::from_millis(1500) {
                std::thread::sleep(Duration::from_millis(50));
                for v in ring.lock().unwrap().drain(..) { peak = peak.max(v.abs()); sq += (v * v) as f64; n += 1; }
            }
            stop.store(true, Ordering::Relaxed);
            let r = t.join().unwrap();
            (r, n, peak, if n > 0 { (sq / n as f64).sqrt() } else { 0.0 })
        };
        let (r1, n1, peak1, rms1) = measure(child.id());
        // controle: um processo irmão que não toca nada (o próprio teste não serve: o PowerShell é filho dele e entraria na árvore)
        let mut quiet = std::process::Command::new("ping").args(["-n", "8", "127.0.0.1"]).stdout(std::process::Stdio::null()).spawn().expect("ping");
        let (r2, n2, peak2, rms2) = measure(quiet.id());
        let _ = child.kill(); let _ = quiet.kill();
        eprintln!("processo alvo (pid {}): {:?}, {n1} amostras, pico {peak1:.3}, RMS {rms1:.4}", child.id(), r1);
        eprintln!("outro processo (mudo): {:?}, {n2} amostras, pico {peak2:.3}, RMS {rms2:.4}", r2);
        assert!(r1.is_ok() && peak1 > 0.01, "não capturou o processo alvo");
        assert!(peak2 < 0.001, "vazou áudio de outro processo");
    }
}

// ---- Fora do Windows (Android): sem captura de áudio por processo ----
#[cfg(not(windows))]
pub fn exe_of(_pid: u32) -> String { String::new() }
#[cfg(not(windows))]
pub fn process_loopback_supported() -> bool { false }
#[cfg(not(windows))]
pub fn windows_build() -> u32 { 0 }
#[cfg(not(windows))]
pub fn comm_default_name(_input: bool) -> Option<String> { None }
#[cfg(not(windows))]
pub fn list_apps() -> Vec<Value> { vec![] }
#[cfg(not(windows))]
fn capture_pid(_pid: u32, _ring: Ring, _stop: Arc<AtomicBool>) -> Result<(), String> { Err("captura de áudio por processo indisponível nesta plataforma".into()) }
