//! Pastas de dados por sistema. Windows: `%APPDATA%` (roaming) e `%LOCALAPPDATA%` (local), como sempre foi. Linux: XDG
//! (`$XDG_DATA_HOME`, senão `~/.local/share`), onde "roaming" e "local" são a mesma pasta. A UI C usa a mesma regra (a pasta `Briks-CUI`).
use std::path::PathBuf;

/// Base dos dados que acompanham a conta do usuário (`%APPDATA%`). `None` se o sistema não informa.
pub fn roaming_base() -> Option<PathBuf> {
    #[cfg(windows)]
    { std::env::var_os("APPDATA").map(PathBuf::from) }
    #[cfg(not(windows))]
    { xdg_data_home() }
}

/// Base dos dados só desta máquina (`%LOCALAPPDATA%`).
pub fn local_base() -> Option<PathBuf> {
    #[cfg(windows)]
    { std::env::var_os("LOCALAPPDATA").map(PathBuf::from) }
    #[cfg(not(windows))]
    { xdg_data_home() }
}

#[cfg(not(windows))]
fn xdg_data_home() -> Option<PathBuf> {
    if let Some(d) = std::env::var_os("XDG_DATA_HOME").filter(|v| !v.is_empty()).map(PathBuf::from) { if d.is_absolute() { return Some(d); } }
    std::env::var_os("HOME").filter(|v| !v.is_empty()).map(|h| PathBuf::from(h).join(".local").join("share"))
}
