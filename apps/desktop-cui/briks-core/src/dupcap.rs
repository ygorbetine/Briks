//! Captura de tela inteira por duplicação da área de trabalho (DXGI), usada onde o Windows não deixa desligar a borda amarela da
//! captura normal (Windows 10). O ponteiro não vem na imagem: é desenhado aqui. Se não der para abrir, o chamador volta para a
//! captura normal (com a borda).
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

use windows::core::Interface;
use windows::Win32::Foundation::{HMODULE, RECT};
use windows::Win32::Graphics::Direct3D::D3D_DRIVER_TYPE_UNKNOWN;
use windows::Win32::Graphics::Direct3D11::*;
use windows::Win32::Graphics::Dxgi::Common::{DXGI_MODE_ROTATION_IDENTITY, DXGI_MODE_ROTATION_UNSPECIFIED};
use windows::Win32::Graphics::Dxgi::*;
use windows::Win32::Graphics::Gdi::{DeleteObject, HGDIOBJ};
use windows::Win32::UI::HiDpi::{SetThreadDpiAwarenessContext, DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2};
use windows::Win32::UI::WindowsAndMessaging::{DrawIconEx, GetCursorInfo, GetIconInfo, CURSORINFO, CURSOR_SHOWING, DI_NORMAL, HICON, ICONINFO};

use crate::capture::Shared;

struct Dup {
    device: ID3D11Device,
    ctx: ID3D11DeviceContext,
    dup: IDXGIOutputDuplication,
    screen: RECT,
    /// última imagem da área de trabalho sem ponteiro, e a cópia onde ele é desenhado
    clean: Option<(ID3D11Texture2D, ID3D11Texture2D, u32, u32)>,
}

fn open(monitor: isize) -> windows::core::Result<Dup> {
    unsafe {
        let factory: IDXGIFactory1 = CreateDXGIFactory1()?;
        let mut a = 0;
        loop {
            let adapter = factory.EnumAdapters1(a)?;   // acabaram as placas: o monitor não existe mais
            a += 1;
            let mut o = 0;
            while let Ok(output) = adapter.EnumOutputs(o) {
                o += 1;
                let d = output.GetDesc()?;
                if d.Monitor.0 as isize != monitor { continue; }
                // tela girada vem sem a rotação aplicada: fica com a captura normal
                if d.Rotation != DXGI_MODE_ROTATION_IDENTITY && d.Rotation != DXGI_MODE_ROTATION_UNSPECIFIED { return Err(DXGI_ERROR_UNSUPPORTED.into()); }
                let (mut device, mut ctx) = (None, None);
                D3D11CreateDevice(&adapter, D3D_DRIVER_TYPE_UNKNOWN, HMODULE::default(), D3D11_CREATE_DEVICE_BGRA_SUPPORT, None, D3D11_SDK_VERSION, Some(&mut device), None, Some(&mut ctx))?;
                let (Some(device), Some(ctx)) = (device, ctx) else { return Err(DXGI_ERROR_UNSUPPORTED.into()) };
                let dup = output.cast::<IDXGIOutput1>()?.DuplicateOutput(&device)?;
                return Ok(Dup { device, ctx, dup, screen: d.DesktopCoordinates, clean: None });
            }
        }
    }
}

impl Dup {
    /// Espera até `wait_ms` por novidade. `true` = a imagem ou o ponteiro mudaram.
    fn next(&mut self, wait_ms: u32) -> windows::core::Result<bool> {
        unsafe {
            let mut info = DXGI_OUTDUPL_FRAME_INFO::default();
            let mut res = None;
            if let Err(e) = self.dup.AcquireNextFrame(wait_ms, &mut info, &mut res) {
                return if e.code() == DXGI_ERROR_WAIT_TIMEOUT { Ok(false) } else { Err(e) };
            }
            let copied = self.keep(res, info.LastPresentTime != 0);
            self.dup.ReleaseFrame()?;
            Ok(copied? || info.LastMouseUpdateTime != 0)
        }
    }

    unsafe fn keep(&mut self, res: Option<IDXGIResource>, new_image: bool) -> windows::core::Result<bool> {
        if !new_image && self.clean.is_some() { return Ok(false); }
        let Some(res) = res else { return Ok(false) };
        let tex: ID3D11Texture2D = res.cast()?;
        let mut d = D3D11_TEXTURE2D_DESC::default();
        tex.GetDesc(&mut d);
        if self.clean.as_ref().map(|c| (c.2, c.3) != (d.Width, d.Height)).unwrap_or(true) {
            let mut own = d;
            own.Usage = D3D11_USAGE_DEFAULT; own.CPUAccessFlags = 0; own.MiscFlags = 0;
            own.BindFlags = (D3D11_BIND_RENDER_TARGET.0 | D3D11_BIND_SHADER_RESOURCE.0) as u32;
            let (mut clean, mut work) = (None, None);
            self.device.CreateTexture2D(&own, None, Some(&mut clean))?;
            own.MiscFlags = D3D11_RESOURCE_MISC_GDI_COMPATIBLE.0 as u32;
            self.device.CreateTexture2D(&own, None, Some(&mut work))?;
            let (Some(clean), Some(work)) = (clean, work) else { return Ok(false) };
            self.clean = Some((clean, work, d.Width, d.Height));
        }
        if let Some(c) = &self.clean { self.ctx.CopyResource(&c.0, &tex); }
        Ok(true)
    }

    /// A imagem com o ponteiro por cima, pronta para converter.
    fn compose(&mut self) -> Option<(ID3D11Texture2D, u32, u32)> {
        let c = self.clean.as_ref()?;
        unsafe {
            self.ctx.CopyResource(&c.1, &c.0);
            let _ = draw_cursor(&c.1, self.screen);
        }
        Some((c.1.clone(), c.2, c.3))
    }
}

unsafe fn draw_cursor(tex: &ID3D11Texture2D, screen: RECT) -> windows::core::Result<()> {
    let mut ci = CURSORINFO { cbSize: std::mem::size_of::<CURSORINFO>() as u32, ..Default::default() };
    GetCursorInfo(&mut ci)?;
    if ci.flags.0 & CURSOR_SHOWING.0 == 0 { return Ok(()); }
    let p = ci.ptScreenPos;
    // margem para o ponteiro que está entrando pela borda
    if p.x < screen.left - 64 || p.x > screen.right + 64 || p.y < screen.top - 64 || p.y > screen.bottom + 64 { return Ok(()); }
    let icon = HICON(ci.hCursor.0);
    let mut ii = ICONINFO::default();
    GetIconInfo(icon, &mut ii)?;
    for bmp in [ii.hbmMask, ii.hbmColor] { if !bmp.is_invalid() { let _ = DeleteObject(HGDIOBJ(bmp.0)); } }
    let surface: IDXGISurface1 = tex.cast()?;
    let dc = surface.GetDC(false)?;
    let drawn = DrawIconEx(dc, p.x - screen.left - ii.xHotspot as i32, p.y - screen.top - ii.yHotspot as i32, icon, 0, 0, 0, None, DI_NORMAL);
    surface.ReleaseDC(None)?;
    drawn
}

/// Converte na placa; se a placa não der conta, copia para a memória e converte no processador (igual à captura normal).
fn send(shared: &Shared, dup: &Dup, gpu: &mut Option<crate::gpuconv::GpuConv>, tex: &ID3D11Texture2D, w: u32, h: u32) -> windows::core::Result<()> {
    if let Some(g) = gpu.as_mut() {
        let (tw, th) = crate::video::fit_size(w as usize, h as usize, shared.target_h.load(Ordering::Relaxed));
        let t0 = Instant::now();
        match g.convert(tex, w, h, tw as u32, th as u32) {
            Ok(yuv) => { shared.push_yuv(yuv, w as usize, h as usize, t0.elapsed()); return Ok(()); }
            Err(e) => { crate::netlog::write(&format!("transmissao: conversao na placa indisponivel ({e}), usando o processador")); *gpu = None; }
        }
    }
    unsafe {
        let mut d = D3D11_TEXTURE2D_DESC::default();
        tex.GetDesc(&mut d);
        d.Usage = D3D11_USAGE_STAGING; d.BindFlags = 0; d.MiscFlags = 0; d.CPUAccessFlags = D3D11_CPU_ACCESS_READ.0 as u32;
        let mut st = None;
        dup.device.CreateTexture2D(&d, None, Some(&mut st))?;
        let Some(st) = st else { return Ok(()) };
        dup.ctx.CopyResource(&st, tex);
        let mut m = D3D11_MAPPED_SUBRESOURCE::default();
        dup.ctx.Map(&st, 0, D3D11_MAP_READ, 0, Some(&mut m))?;
        let pitch = m.RowPitch as usize;
        let data = std::slice::from_raw_parts(m.pData as *const u8, pitch * (h as usize - 1) + w as usize * 4);
        shared.push_bgra_now(data, w as usize, h as usize, pitch);
        dup.ctx.Unmap(&st, 0);
    }
    Ok(())
}

/// Abre a duplicação numa thread própria; só devolve `Ok` depois de ela ter aberto.
pub fn start(monitor: isize, shared: Arc<Shared>, stop: Arc<AtomicBool>) -> Result<JoinHandle<()>, String> {
    let (tx, rx) = std::sync::mpsc::channel::<Result<(), String>>();
    let th = std::thread::spawn(move || {
        unsafe { SetThreadDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2); }   // ponteiro e tela nas mesmas coordenadas
        let mut dup = match open(monitor) { Ok(d) => { let _ = tx.send(Ok(())); Some(d) } Err(e) => { let _ = tx.send(Err(e.to_string())); return; } };
        let mut gpu = (std::env::var("BRIKS_CONVERT").as_deref() != Ok("cpu")).then(crate::gpuconv::GpuConv::default);
        let (mut dirty, mut lost) = (false, None::<Instant>);
        while !stop.load(Ordering::Relaxed) {
            let Some(d) = dup.as_mut() else {
                // perdida (tela de permissão do Windows, troca de resolução, jogo em tela cheia): reabre
                std::thread::sleep(Duration::from_millis(200));
                match open(monitor) {
                    Ok(d) => { dup = Some(d); gpu = gpu.map(|_| crate::gpuconv::GpuConv::default()); lost = None; }
                    Err(e) => if lost.get_or_insert_with(Instant::now).elapsed() > Duration::from_secs(30) {
                        crate::netlog::write(&format!("transmissao: a tela nao voltou ({e})"));
                        *shared.close_reason.lock().unwrap_or_else(|p| p.into_inner()) = "A tela deixou de estar disponível".into();
                        shared.closed.store(true, Ordering::Relaxed);
                        return;
                    },
                }
                continue;
            };
            match d.next(if dirty { 4 } else { 50 }) {
                Ok(changed) => dirty |= changed,
                Err(_) => { dup = None; continue; }
            }
            if dirty && shared.accept() {
                dirty = false;
                if let Some((tex, w, h)) = d.compose() { if send(&shared, d, &mut gpu, &tex, w, h).is_err() { dup = None; } }
            }
        }
    });
    match rx.recv() {
        Ok(Ok(())) => Ok(th),
        Ok(Err(e)) => { let _ = th.join(); Err(e) }
        Err(_) => Err("a captura falhou ao abrir".into()),
    }
}

#[cfg(test)]
mod tests {
    use crate::capture::{list_sources, Capture, SourceKind};
    use std::sync::atomic::Ordering;

    /// Captura real, só na 2ª tela (nunca o monitor principal). Rodar com BRIKS_CORE_DATA para conferir que não caiu na captura normal.
    #[test]
    #[ignore]
    fn duplication_delivers_frames_from_the_second_screen() {
        let dir = std::env::temp_dir().join(format!("briks-dup-{}", std::process::id()));
        let v = list_sources(&dir);
        let _ = std::fs::remove_dir_all(&dir);
        let Some(scr) = v["screens"].as_array().unwrap().iter().find(|s| s["primary"] != true) else { eprintln!("sem 2ª tela: pulado"); return };
        let id: isize = scr["id"].as_str().unwrap().parse().unwrap();
        std::env::set_var("BRIKS_WGC_LEGACY", "1");
        for round in 0..2 {   // abrir de novo depois de parar: a duplicação anterior tem de ter sido solta
            let mut c = Capture::start(SourceKind::Screen(id), 30, 720, false, false).unwrap();
            std::thread::sleep(std::time::Duration::from_millis(1500));
            let n = c.shared.frames.load(Ordering::Relaxed);
            let (w, h, dark) = { let l = c.shared.latest.lock().unwrap(); let y = l.yuv.as_ref().expect("sem quadro"); (y.w, y.h, crate::share::dark_fraction(&y.y)) };
            c.stop();
            eprintln!("duplicação {round}: {n} quadros em 1,5 s, {w}x{h}, preto {dark}");
            assert!(n >= 1 && h == 720 && dark < 0.999);
        }
    }
}
