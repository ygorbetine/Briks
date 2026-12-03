//! Hora de referência do Briks: a do servidor de sinalização, não a do relógio do Windows.
//!
//! Sinais, convites e comandos de sala levam o horário de quem os criou e quem recebe confere a idade. Com a hora (ou o fuso) errada
//! num PC, os dois lados discordavam e tudo era descartado em silêncio ("dois universos no mesmo lugar"). Agora cada conexão com o
//! Realtime lê o cabeçalho `Date` da resposta do servidor e o app passa a contar a hora a partir dele: `server_ms + tempo decorrido`
//! num relógio MONÓTONO. Assim, mexer na hora do Windows durante o uso também não desloca nada. Sem resposta do servidor ainda, vale o
//! relógio local. A precisão (±1 s do cabeçalho) é muito menor que as janelas de validade (2 a 15 minutos).
use std::sync::Mutex;
use std::time::Instant;

static REF: Mutex<Option<(i64, Instant)>> = Mutex::new(None);

fn local_ms() -> i64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0) }

/// Hora atual em ms desde 1970 (UTC), corrigida pelo servidor quando já se conversou com ele.
pub fn now_ms() -> i64 { at(*REF.lock().unwrap()) }

fn at(r: Option<(i64, Instant)>) -> i64 {
    match r {
        Some((srv, since)) => srv + since.elapsed().as_millis() as i64,
        None => local_ms(),
    }
}

/// Versão sem sinal para quem guarda `u64`.
pub fn now_ms_u64() -> u64 { now_ms().max(0) as u64 }

/// Diferença atual entre o relógio do PC e a referência (positivo = o PC está adiantado). Zero se ainda não há referência.
pub fn skew_ms() -> i64 { if REF.lock().unwrap().is_some() { local_ms() - now_ms() } else { 0 } }

/// Guarda a hora do servidor lida do cabeçalho `Date` (formato HTTP, ex.: "Thu, 03 Dec 2026 23:47:14 GMT"). Devolve a diferença do relógio
/// do PC (ms, positivo = PC adiantado) quando ela é grande o bastante para merecer uma linha no rede.log (mais de 5 s e diferente da anterior).
pub fn sync_from_http_date(date: &str) -> Option<i64> {
    let srv = parse_http_date(date)?;
    let before = skew_ms();
    let now = Instant::now();
    // o cabeçalho tem resolução de 1 s (truncado): soma meio segundo para centrar o erro
    *REF.lock().unwrap() = Some((srv + 500, now));
    let after = local_ms() - (srv + 500);
    if after.abs() > 5_000 && (after - before).abs() > 5_000 { Some(after) } else { None }
}

/// "Sun, 06 Nov 1994 08:49:37 GMT" -> ms desde 1970. Só o formato IMF-fixdate (o que os servidores HTTP enviam).
pub fn parse_http_date(s: &str) -> Option<i64> {
    let s = s.trim();
    let rest = s.split_once(',')?.1.trim();
    let mut it = rest.split_whitespace();
    let day: i64 = it.next()?.parse().ok()?;
    let name = it.next()?;
    let month = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"].iter().position(|m| m.eq_ignore_ascii_case(name))? as i64 + 1;
    let year: i64 = it.next()?.parse().ok()?;
    let mut hms = it.next()?.split(':');
    let (h, mi, se): (i64, i64, i64) = (hms.next()?.parse().ok()?, hms.next()?.parse().ok()?, hms.next()?.parse().ok()?);
    if !(1..=31).contains(&day) || !(1970..=2100).contains(&year) || h > 23 || mi > 59 || se > 60 { return None; }
    // dias desde 1970 (algoritmo de Howard Hinnant, calendário gregoriano)
    let y = if month <= 2 { year - 1 } else { year };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (if month > 2 { month - 3 } else { month + 9 }) + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    Some(((days * 24 + h) * 60 + mi) * 60_000 + se * 1000)
}

#[cfg(test)]
mod t {
    use super::*;

    #[test]
    fn parses_the_http_date_header() {
        assert_eq!(parse_http_date("Thu, 01 Jan 1970 00:00:00 GMT"), Some(0));
        assert_eq!(parse_http_date("Sun, 06 Nov 1994 08:49:37 GMT"), Some(784_111_777_000));
        assert_eq!(parse_http_date("Thu, 03 Dec 2026 23:47:14 GMT"), Some(1_796_341_634_000));
        assert_eq!(parse_http_date("Tue, 29 Feb 2028 12:00:00 GMT"), Some(1_835_438_400_000));   // ano bissexto
        assert_eq!(parse_http_date("lixo"), None);
        assert_eq!(parse_http_date("Thu, 99 Dec 2026 23:47:14 GMT"), None);
        assert_eq!(parse_http_date("Thu, 03 Xyz 2026 23:47:14 GMT"), None);
    }

    #[test]
    fn the_reference_replaces_a_wrong_local_clock_and_keeps_counting() {
        // sem estado global (outros testes leem a hora): só a função pura
        let srv = local_ms() + 3 * 3_600_000;   // servidor 3 h à frente do PC (PC com fuso errado)
        let r = Some((srv, Instant::now()));
        let n = at(r);
        assert!((n - srv).abs() < 1_000, "usa a hora do servidor, nao a do PC: {}", n - srv);
        std::thread::sleep(std::time::Duration::from_millis(60));
        assert!(at(r) - n >= 50, "a hora continua andando");
        assert!((at(None) - local_ms()).abs() < 1_000, "sem referencia vale o relogio local");
    }
}
