//! briks-core para Android: o MESMO código do core desktop (módulos incluídos de ../../desktop-cui/briks-core/src),
//! exposto à casca Kotlin por JNI. O protocolo continua o do desktop: TCP em 127.0.0.1 + uma linha JSON por mensagem,
//! com `{"cmd":"hello","token":...}` na primeira linha (ver ipc.rs). A casca só liga o core e abre o socket.
#![allow(dead_code, unused_imports, unused_variables)]

include!("mods.rs");

use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use std::sync::OnceLock;

struct Running { port: u16 }
static RUNNING: OnceLock<Running> = OnceLock::new();

fn start_core(data_dir: String, token: String, url: Option<String>, key: Option<String>) -> Result<u16, String> {
    if let Some(r) = RUNNING.get() { return Ok(r.port); }
    android_logger::init_once(android_logger::Config::default().with_max_level(log::LevelFilter::Info).with_tag("briks-core"));
    std::panic::set_hook(Box::new(|i| log::error!("PANIC no core: {i}")));
    std::env::set_var("BRIKS_CORE_DATA", &data_dir);
    std::env::set_var("BRIKS_CORE_TOKEN", &token);
    std::env::set_var("HOME", &data_dir);
    if let (Some(u), Some(k)) = (&url, &key) { std::env::set_var("BRIKS_REALTIME_URL", u); std::env::set_var("BRIKS_REALTIME_KEY", k); }
    let (tx, rx) = std::sync::mpsc::channel::<Result<u16, String>>();
    std::thread::Builder::new().name("briks-core".into()).spawn(move || {
        let low = std::env::var_os("BRIKS_LOW_END").is_some_and(|v| v == "1");
        let mut rtb = tokio::runtime::Builder::new_multi_thread(); rtb.enable_all();
        if low { rtb.worker_threads(2); }
        let rt = match rtb.thread_name("briks-rt").build() {
            Ok(r) => r, Err(e) => { let _ = tx.send(Err(e.to_string())); return; }
        };
        rt.block_on(async move {
            match ipc::bind().await {
                Ok((l, port)) => {
                    let _ = tx.send(Ok(port));
                    if let Err(e) = ipc::serve(l, token, ipc::config_from_env()).await { log::error!("core encerrou: {e}"); }
                }
                Err(e) => { let _ = tx.send(Err(e.to_string())); }
            }
        });
    }).map_err(|e| e.to_string())?;
    let port = rx.recv().map_err(|e| e.to_string())??;
    let _ = RUNNING.set(Running { port });
    Ok(port)
}

fn jstr(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() { return None; }
    env.get_string(s).ok().map(|x| x.into()).filter(|x: &String| !x.is_empty())
}

/// Kotlin: `external fun nativeStart(dataDir: String, token: String, url: String?, key: String?): Int` — porta do IPC (ou -1).
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativeStart(mut env: JNIEnv, _c: JClass, data_dir: JString, token: JString, url: JString, key: JString) -> jint {
    let (Some(d), Some(t)) = (jstr(&mut env, &data_dir), jstr(&mut env, &token)) else { return -1 };
    let (u, k) = (jstr(&mut env, &url), jstr(&mut env, &key));
    match start_core(d, t, u, k) { Ok(p) => p as jint, Err(e) => { log::error!("nativeStart: {e}"); -1 } }
}

/// Kotlin: `nativeSetDataKey(key: ByteArray): Boolean` — chave de 32 bytes (guardada no Keystore) que cifra a sessão e os segredos em disco. Chamar antes de `nativeStart`.
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativeSetDataKey(env: JNIEnv, _c: JClass, key: jni::objects::JByteArray) -> jni::sys::jboolean {
    match env.convert_byte_array(&key) { Ok(b) if crate::accounts::store::set_android_key(&b) => 1, _ => 0 }
}

/// Versão do core embutido (diagnóstico).
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativeVersion(env: JNIEnv, _c: JClass) -> jstring {
    env.new_string(concat!("briks-core-android ", env!("CARGO_PKG_VERSION"))).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// Kotlin: `nativeInit(context)` — entrega JavaVM e Context ao `ndk-context` (cpal/oboe precisam dele para o áudio). Chamar antes de `nativeStart`.
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativeInit(env: JNIEnv, _c: JClass, ctx: jni::objects::JObject) {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        let (Ok(vm), Ok(g)) = (env.get_java_vm(), env.new_global_ref(&ctx)) else { return };
        unsafe { ndk_context::initialize_android_context(vm.get_java_vm_pointer() as *mut _, g.as_obj().as_raw() as *mut _); }
        std::mem::forget(g);
        std::mem::forget(vm);
    });
}

// ---------------------------------------------------------------------------------------------------------------------
// Transmissão de tela (docs/plans/mobile-transmissao.md): ganchos JNI do `extshare`.
// ---------------------------------------------------------------------------------------------------------------------

/// Kotlin: `nativeSetVideoTap(on: Boolean)` — liga/desliga a entrega das unidades de vídeo recebidas ao Kotlin (`Core.onVideoAu`, MediaCodec).
/// Desligado, o core decodifica por software e grava o arquivo mapeado, como no desktop.
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativeSetVideoTap(mut env: JNIEnv, _c: JClass, on: jni::sys::jboolean) {
    if on == 0 { extshare::set_tap(None); return; }
    let (Ok(vm), Ok(cls)) = (env.get_java_vm(), env.find_class("app/briks/mobile/Core")) else { return };
    let Ok(gcls) = env.new_global_ref(cls) else { return };
    let tap: extshare::AuTap = std::sync::Arc::new(move |peer: &str, codec: codec::Codec, au: &[u8]| {
        let Ok(mut env) = vm.attach_current_thread() else { return };
        let ci = match codec { codec::Codec::H264 => 0, codec::Codec::Vp8 => 1, codec::Codec::Vp9 => 2 };
        let _ = env.with_local_frame::<_, (), jni::errors::Error>(8, |env| {
            let js = env.new_string(peer)?;
            let arr = env.byte_array_from_slice(au)?;
            let cls = unsafe { JClass::from_raw(gcls.as_obj().as_raw()) };
            env.call_static_method(&cls, "onVideoAu", "(Ljava/lang/String;I[B)V", &[(&js).into(), jni::objects::JValue::Int(ci), (&arr).into()])?;
            std::mem::forget(cls);   // é a referência global: não pode ser apagada ao sair do quadro
            Ok(())
        });
        if env.exception_check().unwrap_or(false) { let _ = env.exception_clear(); }
    });
    extshare::set_tap(Some(tap));
}

/// Kotlin: `nativePushVideo(au: ByteArray, w: Int, h: Int): Boolean` — uma unidade de acesso H.264 (Annex-B) do codificador do Android.
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativePushVideo(env: JNIEnv, _c: JClass, au: jni::objects::JByteArray, w: jint, h: jint) -> jni::sys::jboolean {
    match env.convert_byte_array(&au) { Ok(b) => extshare::push(b, w.max(0) as usize, h.max(0) as usize) as jni::sys::jboolean, Err(_) => 0 }
}

/// Kotlin: `nativePollIdr(): Boolean` — true quando o próximo quadro enviado deve ser um quadro-chave (PLI / novo espectador).
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativePollIdr(_env: JNIEnv, _c: JClass) -> jni::sys::jboolean { extshare::take_idr() as jni::sys::jboolean }

/// Kotlin: `nativePushAudio(pcm: ShortArray, n: Int)` — PCM estéreo intercalado 48 kHz do áudio do sistema (AudioPlaybackCapture).
#[no_mangle]
pub extern "system" fn Java_app_briks_mobile_Core_nativePushAudio(env: JNIEnv, _c: JClass, pcm: jni::objects::JShortArray, n: jint) {
    let n = n.max(0) as usize; let mut buf = vec![0i16; n];
    if env.get_short_array_region(&pcm, 0, &mut buf).is_ok() { extshare::push_audio(&buf); }
}
