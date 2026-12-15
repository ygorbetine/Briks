//! Frase de recuperação guardada em arquivo local legível pelo usuário (docs/plans/frase-automatica.md).
//! Só desktop. A frase NUNCA vai ao servidor em texto: lá fica apenas a cópia cifrada por ela (backup.rs).
use std::path::{Path, PathBuf};

const REC: &str = "phrase-file.path";      // dentro do data_dir: onde o arquivo foi gravado
const DONE: &str = "phrase-auto.done";      // dentro do data_dir: a criação automática não roda de novo
pub const FILE_NAME: &str = "frase-de-recuperacao.txt";

pub fn recorded(data_dir: &Path) -> Option<PathBuf> {
    let t = std::fs::read_to_string(data_dir.join(REC)).ok()?;
    let t = t.trim();
    if t.is_empty() { None } else { Some(PathBuf::from(t)) }
}
pub fn auto_done(data_dir: &Path) -> bool { data_dir.join(DONE).exists() }
pub fn mark_auto_done(data_dir: &Path) { let _ = std::fs::write(data_dir.join(DONE), b"1"); }
pub fn forget(data_dir: &Path) { let _ = std::fs::remove_file(data_dir.join(REC)); }

pub fn render(phrase: &str, fingerprint: &str) -> String {
    let fp: String = fingerprint.chars().take(12).collect();
    format!(
"FRASE DE RECUPERAÇÃO DO BRIKS
==============================

FRASE: {phrase}

ATENÇÃO: quem tiver este arquivo consegue abrir a sua conta do Briks em outro aparelho.
Guarde-o em lugar seguro (pendrive, impressão em papel, gerenciador de senhas) e não o envie a ninguém.
O Briks nunca pede esta frase por mensagem. Os servidores do Briks não têm a frase: guardam só uma cópia
da sua identidade cifrada por ela, que ninguém consegue abrir sem ela.

Para usar: no Briks (computador ou celular), em Recuperar identidade, digite ou cole as 12 palavras.
Identidade: {fp}…
Criado em {date}
", date = chrono_like_date())
}

fn chrono_like_date() -> String {
    // sem dependência de calendário: segundos desde 1970 viram data civil (algoritmo de Howard Hinnant)
    let secs = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0) as i64;
    let z = secs.div_euclid(86400) + 719468;
    let era = z.div_euclid(146097);
    let doe = z.rem_euclid(146097);
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    format!("{:02}/{:02}/{}", d, m, if m <= 2 { y + 1 } else { y })
}

/// Grava em `<dir>/Briks/frase-de-recuperacao.txt` (cria a pasta) e lembra o caminho. Falha se já existir um arquivo lá.
pub fn write_new(data_dir: &Path, dir: &Path, phrase: &str, fingerprint: &str) -> std::io::Result<PathBuf> {
    let folder = dir.join("Briks");
    std::fs::create_dir_all(&folder)?;
    let path = folder.join(FILE_NAME);
    use std::io::Write;
    let mut f = std::fs::OpenOptions::new().write(true).create_new(true).open(&path)?;
    f.write_all(render(phrase, fingerprint).as_bytes())?;
    std::fs::write(data_dir.join(REC), path.to_string_lossy().as_bytes())?;
    Ok(path)
}
/// Reescreve o arquivo já registrado (frase trocada).
pub fn rewrite(path: &Path, phrase: &str, fingerprint: &str) -> std::io::Result<()> { std::fs::write(path, render(phrase, fingerprint)) }

/// As palavras guardadas no arquivo (linha `FRASE:`), se o arquivo ainda existir.
pub fn read_words(path: &Path) -> Option<Vec<String>> {
    let t = std::fs::read_to_string(path).ok()?;
    let p = super::backup::extract_phrase(&t)?;
    let w: Vec<String> = p.split_whitespace().map(|s| s.to_lowercase()).collect();
    if w.len() == 12 { Some(w) } else { None }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn file_roundtrip_and_phrase_extraction() {
        let d = std::env::temp_dir().join(format!("briks-phr-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        let data = d.join("data"); std::fs::create_dir_all(&data).unwrap();
        let phrase = super::super::backup::new_phrase();
        let p = write_new(&data, &d.join("Docs"), &phrase, "abcdef0123456789").unwrap();
        assert_eq!(recorded(&data), Some(p.clone()));
        assert_eq!(read_words(&p).unwrap().join(" "), phrase);
        // segunda gravação não sobrescreve
        assert!(write_new(&data, &d.join("Docs"), "outra", "x").is_err());
        // o texto inteiro do arquivo colado no celular vale como frase
        let all = std::fs::read_to_string(&p).unwrap();
        assert_eq!(super::super::backup::check_phrase(&all).unwrap(), phrase);
        rewrite(&p, &phrase, "x").unwrap();
        forget(&data); assert!(recorded(&data).is_none());
        let _ = std::fs::remove_dir_all(&d);
    }
}
