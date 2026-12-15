//! Foto da conta (Google/Discord): baixada uma vez e guardada em cache local, para a UI mostrar sem depender da rede.
//! Só https (ou loopback, nos testes), sem seguir redirects, no máximo 2 MB, e só PNG/JPEG conferidos pelos primeiros bytes.
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::Duration;

use super::provider::{AResult, AccountError};

const MAX_BYTES: u64 = 2 * 1024 * 1024;

fn bad(msg: &str) -> AccountError {
    AccountError::new("avatar", msg)
}

/// Extensão pelo conteúdo, nunca pelo nome ou pelo cabeçalho.
pub fn sniff(bytes: &[u8]) -> Option<&'static str> {
    if bytes.starts_with(&[0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a]) {
        Some("png")
    } else if bytes.starts_with(&[0xff, 0xd8, 0xff]) {
        Some("jpg")
    } else {
        None
    }
}

pub fn fetch(url: &str) -> AResult<(Vec<u8>, &'static str)> {
    if !(url.starts_with("https://") || url.starts_with("http://127.0.0.1:")) {
        return Err(bad("endereço da foto recusado"));
    }
    if crate::netmode::deny_url(url).is_some() { return Err(AccountError::network()); }
    let agent = ureq::AgentBuilder::new().redirects(0).timeout_connect(Duration::from_secs(8)).timeout(Duration::from_secs(15)).build();
    let res = agent.get(url).call().map_err(|_| AccountError::network())?;
    if res.status() != 200 {
        return Err(bad("a foto não está disponível"));
    }
    let mut bytes = Vec::new();
    res.into_reader().take(MAX_BYTES + 1).read_to_end(&mut bytes).map_err(|_| AccountError::network())?;
    if bytes.len() as u64 > MAX_BYTES {
        return Err(bad("foto grande demais"));
    }
    let ext = sniff(&bytes).ok_or_else(|| bad("formato de foto não suportado"))?;
    Ok((bytes, ext))
}

fn safe_id(user_id: &str) -> String {
    user_id.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-').take(64).collect()
}

/// Caminho do cache desta conta, se já existe.
pub fn cached(dir: &Path, user_id: &str) -> Option<PathBuf> {
    ["png", "jpg"].iter().map(|e| dir.join("avatar-cache").join(format!("{}.{e}", safe_id(user_id)))).find(|p| p.exists())
}

/// Baixa e grava `<dir>/avatar-cache/<id>.(png|jpg)`. Devolve o caminho.
pub fn cache(dir: &Path, user_id: &str, url: &str) -> AResult<PathBuf> {
    let id = safe_id(user_id);
    if id.is_empty() {
        return Err(bad("conta inválida"));
    }
    let (bytes, ext) = fetch(url)?;
    let folder = dir.join("avatar-cache");
    std::fs::create_dir_all(&folder).map_err(|_| bad("não foi possível guardar a foto"))?;
    clear(dir, user_id);
    let path = folder.join(format!("{id}.{ext}"));
    std::fs::write(&path, bytes).map_err(|_| bad("não foi possível guardar a foto"))?;
    let _ = std::fs::write(folder.join(format!("{id}.url")), url);   // de qual endereço veio: o endereço novo (?v=) invalida o cache
    Ok(path)
}

/// Endereço de onde veio a foto em cache (só fotos baixadas por `cache`; a enviada daqui não tem).
pub fn cached_url(dir: &Path, user_id: &str) -> Option<String> {
    std::fs::read_to_string(dir.join("avatar-cache").join(format!("{}.url", safe_id(user_id)))).ok()
}

pub fn clear(dir: &Path, user_id: &str) {
    for e in ["png", "jpg", "url"] {
        let _ = std::fs::remove_file(dir.join("avatar-cache").join(format!("{}.{e}", safe_id(user_id))));
    }
}

/// Prepara uma foto escolhida no computador: lê (até 15 MB), recorta o quadrado central, reduz para 256x256 e
/// devolve um JPEG. Metadados da imagem original (EXIF, localização) não passam: só os pixels são reaproveitados.
pub fn prepare(path: &Path) -> AResult<Vec<u8>> {
    let meta = std::fs::metadata(path).map_err(|_| bad("Não foi possível abrir a imagem escolhida."))?;
    if meta.len() > 15 * 1024 * 1024 {
        return Err(bad("A imagem é grande demais (máximo de 15 MB)."));
    }
    let bytes = std::fs::read(path).map_err(|_| bad("Não foi possível abrir a imagem escolhida."))?;
    if sniff(&bytes).is_none() {
        return Err(bad("Escolha uma imagem PNG ou JPEG."));
    }
    let img = image::load_from_memory(&bytes).map_err(|_| bad("A imagem escolhida está corrompida ou não é PNG/JPEG."))?;
    let side = img.width().min(img.height());
    if side < 32 {
        return Err(bad("A imagem é pequena demais (mínimo de 32 pixels)."));
    }
    let sq = img.crop_imm((img.width() - side) / 2, (img.height() - side) / 2, side, side);
    let small = if side > 256 { sq.resize_exact(256, 256, image::imageops::FilterType::Lanczos3) } else { sq };
    // fundo branco sob transparência (JPEG não tem alfa)
    let rgba = small.to_rgba8();
    let mut rgb = image::RgbImage::new(rgba.width(), rgba.height());
    for (x, y, p) in rgba.enumerate_pixels() {
        let a = p[3] as u32;
        let mix = |c: u8| ((c as u32 * a + 255 * (255 - a)) / 255) as u8;
        rgb.put_pixel(x, y, image::Rgb([mix(p[0]), mix(p[1]), mix(p[2])]));
    }
    let mut out = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 88).encode_image(&rgb).map_err(|_| bad("Não foi possível preparar a imagem."))?;
    Ok(out)
}

/// Grava no cache uma foto que já está em mãos (a que acabou de ser enviada).
pub fn store(dir: &Path, user_id: &str, bytes: &[u8]) -> AResult<PathBuf> {
    let id = safe_id(user_id);
    let ext = sniff(bytes).ok_or_else(|| bad("formato de foto não suportado"))?;
    if id.is_empty() {
        return Err(bad("conta inválida"));
    }
    let folder = dir.join("avatar-cache");
    std::fs::create_dir_all(&folder).map_err(|_| bad("não foi possível guardar a foto"))?;
    clear(dir, user_id);
    let path = folder.join(format!("{id}.{ext}"));
    std::fs::write(&path, bytes).map_err(|_| bad("não foi possível guardar a foto"))?;
    Ok(path)
}

/// Miniatura da imagem de um grupo para a sincronização de conta (cabe no limite de 4 KB de um item de estado): JPEG quadrado pequeno em base64.
/// `None` se não há imagem; tenta tamanhos e qualidades menores até caber em `max_b64` caracteres.
pub fn group_thumb_b64(file: &Path, max_b64: usize) -> Option<String> {
    use base64::{engine::general_purpose::STANDARD, Engine};
    let bytes = std::fs::read(file).ok()?;
    let img = image::load_from_memory(&bytes).ok()?;
    for (side, q) in [(72u32, 70u8), (64, 62), (56, 55), (48, 50), (40, 45)] {
        let small = img.resize_exact(side, side, image::imageops::FilterType::Lanczos3).to_rgb8();
        let mut out = Vec::new();
        if image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, q).encode_image(&small).is_err() { continue; }
        let b = STANDARD.encode(&out);
        if b.len() <= max_b64 { return Some(b); }
    }
    None
}

/// @nick provisório para mostrar enquanto o servidor não devolve o definitivo: derivado do NOME, nunca do e-mail.
pub fn nick_hint(display_name: &str) -> String {
    let mut out = String::new();
    for c in display_name.trim().to_lowercase().chars() {
        let c = match c {
            'á' | 'à' | 'â' | 'ã' | 'ä' => 'a',
            'é' | 'è' | 'ê' | 'ë' => 'e',
            'í' | 'ì' | 'î' | 'ï' => 'i',
            'ó' | 'ò' | 'ô' | 'õ' | 'ö' => 'o',
            'ú' | 'ù' | 'û' | 'ü' => 'u',
            'ç' => 'c',
            ' ' | '-' | '.' => '_',
            c => c,
        };
        if (c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_') && !(c == '_' && (out.is_empty() || out.ends_with('_'))) {
            out.push(c);
        }
        if out.len() >= 20 {
            break;
        }
    }
    let out = out.trim_end_matches('_').to_string();
    if out.len() < 3 { String::new() } else { out }
}

#[cfg(test)]
mod thumb_tests {
    use super::*;
    #[test]
    fn group_thumb_fits_state_limit() {
        let dir = std::env::temp_dir().join(format!("briks-thumb-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        // imagem "ruidosa" 256x256 (pior caso para o JPEG)
        let mut img = image::RgbImage::new(256, 256);
        for (x, y, p) in img.enumerate_pixels_mut() { *p = image::Rgb([(x * 7 + y * 13) as u8, (x ^ y) as u8, (x * y) as u8]); }
        let f = dir.join("g.jpg");
        let mut out = Vec::new();
        image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 88).encode_image(&img).unwrap();
        std::fs::write(&f, &out).unwrap();
        let b = group_thumb_b64(&f, 3400).expect("cabe");
        assert!(b.len() <= 3400);
        assert!(serde_json::json!({ "j": b }).to_string().len() <= 4096);
        assert!(group_thumb_b64(&dir.join("nao-existe.jpg"), 3400).is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
