/* Linux: o pacote "janela e sistema" e os módulos que só têm sentido no Windows.
 *
 * No CMake do Linux os arquivos winstate.c, tray.c, toastwin.c, titlebar.c, overlay_host.c, hotkeys_win.c, hotkeys_ovl.c, firewall.c, glass.c,
 * media_preview.c e sons.c NÃO entram (são Win32/GDI/Media Foundation do começo ao fim); este arquivo dá a mesma interface com o que dá para
 * fazer hoje no Linux e, no resto, um "não existe aqui" claro (a tela mostra a função desligada em vez de quebrar). O que NÃO existe no Linux ainda:
 *   bandeja do sistema, cartão de aviso fora da janela, instância única/briks://, iniciar com a sessão, atalhos globais, sobreposição (overlay) de jogo,
 *   barra de título própria (a janela usa a moldura do gerenciador), desfoque de vidro (GL), prévia de áudio/vídeo na conversa, painel de sons.
 * Ver docs/PORT-LINUX.md. O que existe: configuração (sistema.cfg), abrir link, aviso nativo via notify-send (plat_notify), arquivos. */
#include "sysint.h"
#include "hotkeys.h"
#include "sons.h"
#include "media_preview.h"
#include "update.h"
#include "plat.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

/* ---------------- configuração (mesmo arquivo e chaves de winstate.c) ---------------- */
sys_cfg_t g_sys = { .intro_on = true, .close_to_tray = false, .nt_msg = true, .sounds = true, .sound_vol = 70, .mic_on = true, .nudge_on = true, .nudge_sound = true };
static bool g_automation, g_headless, g_quitting;
static app_state_t *g_s;
static char g_cfg_file[MAX_PATH];

static bool cfg_path(char *out, size_t cap) {
    const char *o = getenv("BRIKS_SYS_FILE");
    if (o && o[0]) { snprintf(out, cap, "%s", o); return true; }
    if (g_automation) return false;   /* teste nunca grava na pasta de dados real */
    char dir[MAX_PATH]; if (!plat_data_dir(dir, sizeof dir)) return false;
    snprintf(out, cap, "%s" PLAT_SEP "sistema.cfg", dir); return true;
}
static const struct { const char *k; char t; void *p; } CF[] = {
    { "intro_on", 'b', &g_sys.intro_on }, { "close_to_tray", 'b', &g_sys.close_to_tray }, { "autostart", 'b', &g_sys.autostart }, { "nt_msg", 'b', &g_sys.nt_msg }, { "sounds", 'b', &g_sys.sounds },
    { "sound_vol", 'i', &g_sys.sound_vol }, { "mic_on", 'b', &g_sys.mic_on }, { "deaf", 'b', &g_sys.deaf }, { "tray_hint", 'b', &g_sys.tray_hint_shown }, { "win_x", 'i', &g_sys.win_x }, { "win_y", 'i', &g_sys.win_y },
    { "win_w", 'i', &g_sys.win_w }, { "win_h", 'i', &g_sys.win_h }, { "win_max", 'b', &g_sys.win_max }, { "win_valid", 'b', &g_sys.win_valid },
    { "nudge_on", 'b', &g_sys.nudge_on }, { "nudge_mode", 'i', &g_sys.nudge_mode }, { "nudge_sound", 'b', &g_sys.nudge_sound }, { "dnd_until", 'l', &g_sys.dnd_until }, { "dnd_calls", 'b', &g_sys.dnd_calls },
};
static void cfg_load(void) {
    if (!cfg_path(g_cfg_file, sizeof g_cfg_file)) return;
    FILE *f = fopen(g_cfg_file, "rb"); if (!f) return;
    char ln[160];
    while (fgets(ln, sizeof ln, f)) {
        char *eq = strchr(ln, '='); if (!eq) continue; *eq = 0; char *v = eq + 1; v[strcspn(v, "\r\n")] = 0;
        for (size_t i = 0; i < sizeof CF / sizeof *CF; i++) if (!strcmp(CF[i].k, ln)) { if (CF[i].t == 'i') *(int *)CF[i].p = atoi(v); else if (CF[i].t == 'l') *(long long *)CF[i].p = atoll(v); else *(bool *)CF[i].p = atoi(v) != 0; }
    }
    fclose(f);
    if (g_sys.nudge_mode < 0 || g_sys.nudge_mode > 2) g_sys.nudge_mode = 0;
    if (g_sys.dnd_until < -1) g_sys.dnd_until = 0;
    if (g_sys.sound_vol < 0) g_sys.sound_vol = 0;
    if (g_sys.sound_vol > 100) g_sys.sound_vol = 100;
    g_sys.close_to_tray = false;   /* sem bandeja no Linux: fechar a janela encerra */
}
void sys_cfg_save(void) {
    if (!g_cfg_file[0]) return;
    FILE *f = fopen(g_cfg_file, "wb"); if (!f) return;
    for (size_t i = 0; i < sizeof CF / sizeof *CF; i++) { if (CF[i].t == 'i') fprintf(f, "%s=%d\n", CF[i].k, *(int *)CF[i].p); else if (CF[i].t == 'l') fprintf(f, "%s=%lld\n", CF[i].k, *(long long *)CF[i].p); else fprintf(f, "%s=%d\n", CF[i].k, *(bool *)CF[i].p ? 1 : 0); }
    fclose(f);
}

/* ---------------- sys_* ---------------- */
bool sys_is_headless(void) { return g_headless; }
bool sys_in_tray(void) { return false; }
void *sys_hwnd(void) { return NULL; }
app_state_t *sys_state(void) { return g_s; }
bool sys_start_minimized(void) { return false; }
bool sys_intro_on(void) { return g_sys.intro_on; }
bool sys_window_focused(void) { int f = notify_force_focus(); return f >= 0 ? f != 0 : !g_headless; }   /* sem consulta ao gerenciador de janelas ainda: assume em foco */
bool sys_open_url(const char *url) {
    if (!sm_url_ok(url)) return false;
    if (g_headless && !getenv("BRIKS_SYS_OPEN_REAL")) return true;
    return plat_open_url(url);
}
bool sys_autostart_get(void) { return false; }
bool sys_autostart_set(bool on) { (void)on; return false; }   /* .desktop em ~/.config/autostart fica para depois */
bool sys_protocol_register(void) { return false; }            /* briks:// via .desktop + xdg-mime fica para depois */
bool sys_startup(const char *cmd, bool automation) {
    (void)cmd; g_automation = automation; g_headless = automation && !getenv("BRIKS_SHOW");
    cfg_load();
    return true;   /* instância única não existe no Linux ainda: sempre segue */
}
void sys_show_window(void) { }
void sys_request_quit(void) { g_quitting = true; if (g_s && g_s->app) cui_app_quit(g_s->app); }
void sys_restart(void) {
    char exe[MAX_PATH]; if (!plat_exe_dir(exe, sizeof exe)) return;
    char p[MAX_PATH]; snprintf(p, sizeof p, "%s" PLAT_SEP "briks_cui", exe);
    plat_spawn_t sp = { p, NULL, NULL, NULL };
    plat_proc *c = plat_spawn(&sp); if (c) { plat_proc_close_out(c); sys_request_quit(); }
}
void sys_attach(app_state_t *s, bool automation) { g_s = s; g_automation = automation; g_headless = automation && !getenv("BRIKS_SHOW"); }
void sys_tick(app_state_t *s) { g_s = s; notify_tick(s); }
void sys_before_destroy(app_state_t *s) { (void)s; sys_cfg_save(); }
int sys_probe(const char *n) {
    if (!strcmp(n, "quitting")) return g_quitting;
    if (!strcmp(n, "tray")) return 0;
    if (!strcmp(n, "to_tray")) return 0;
    if (!strcmp(n, "close_tray")) return g_sys.close_to_tray;
    if (!strcmp(n, "sounds")) return g_sound_played;
    if (!strcmp(n, "unread")) return notify_unread_total();
    if (!strcmp(n, "notif")) return g_notify_shown;
    if (!strcmp(n, "blocked")) return g_notify_blocked;
    if (!strcmp(n, "sys_mic")) return g_sys.mic_on;
    if (!strcmp(n, "sys_deaf")) return g_sys.deaf;
    if (!strncmp(n, "nudge_", 6)) { int np = nudge_probe(n + 6); if (np != -9999) return np; }
    return -1;
}
bool sys_script(const char *args) {
    if (!args) return false;
    if (!strncmp(args, "nudge ", 6)) return nudge_script(args + 6);
    if (!strncmp(args, "focus ", 6)) { notify_set_force_focus(!strcmp(args + 6, "auto") ? -1 : atoi(args + 6)); return true; }
    if (!strncmp(args, "grace ", 6)) { notify_set_grace_ms((unsigned)atoi(args + 6)); return true; }
    if (!strncmp(args, "sound ", 6)) { sound_play((sound_kind_t)atoi(args + 6)); return true; }
    if (!strncmp(args, "room ", 5) && g_s) { g_s->in_room = atoi(args + 5) != 0; return true; }
    return false;
}

/* ---- Configurações: os cartões do pacote (só o que funciona no Linux) ---- */
#define SYS_CARD(ui, title) CUI__SCOPE((cui_box_begin((ui), CUI__OPTS(cui_box, .width = CUI_FILL, .pad = 14, .gap = 10, .radius = 16, .bg = B_GLASS_CARD, \
    .border = 1, .border_color = B_GLASS_BORDER)), cui_text((ui), (title), .font = CUI_FONT_MEDIUM, .size = 13, .color = B_C3)), cui_box_end(ui))
static void hint(cui_ctx *ui, const char *t) { cui_text(ui, t, .size = 12, .color = B_MUTED); }
void sys_settings_notifications(cui_ctx *ui) {
    SYS_CARD(ui, "AVISOS DO SISTEMA") {
        if (cui_switch(ui, "Nova mensagem", &g_sys.nt_msg)) sys_cfg_save();
        hint(ui, "Aparece como notificação do sistema (notify-send) quando o Briks não está em foco. Nada é avisado durante uma chamada nem nos primeiros segundos depois de abrir.");
    }
    SYS_CARD(ui, "SONS") {
        if (cui_switch(ui, "Sons de aviso e da chamada", &g_sys.sounds)) sys_cfg_save();
        hint(ui, "Toca ao receber um aviso e quando você ou alguém entra ou sai da chamada.");
        cui_textf(ui, "Volume dos sons: %d%%", g_sys.sound_vol);
        if (cui_button(ui, "Testar som", .variant = CUI_BUTTON_SECONDARY)) sound_play(SND_NOTIFY);
    }
}
void sys_settings_system(cui_ctx *ui) {
    SYS_CARD(ui, "SISTEMA") {
        if (cui_switch(ui, "Abertura animada ao abrir", &g_sys.intro_on)) sys_cfg_save();
        hint(ui, "Toca uma vinheta curta quando o Briks abre. Clique ou Esc para pular.");
        hint(ui, "Bandeja do sistema, iniciar com a sessão e links briks:// ainda não existem na versão Linux.");
    }
}

/* ---------------- bandeja e balão ---------------- */
int g_tray_balloons, g_tray_badge_ok, g_tray_icon_badged;
bool tray_create(void *hwnd, unsigned callback_msg) { (void)hwnd; (void)callback_msg; return false; }
void tray_destroy(void) { }
bool tray_present(void) { return false; }
bool tray_visible(void) { return false; }
bool tray_readd(void) { return false; }
void tray_taskbar_invalidate(void) { }
void tray_update(const char *tip, int unread) { (void)tip; (void)unread; }
bool tray_balloon(const char *title, const char *text) { g_tray_balloons++; return plat_notify(title, text); }
void tray_handle(unsigned ev, void *hwnd, int *cmd_out) { (void)ev; (void)hwnd; if (cmd_out) *cmd_out = 0; }
void tray_menu_state(bool in_call, bool mic_on) { (void)in_call; (void)mic_on; }
void tray_taskbar_badge(void *hwnd, int n, uint32_t rgb) { (void)hwnd; (void)n; (void)rgb; }

/* ---------------- cartão de aviso fora da janela ---------------- */
int g_toastwin_shown, g_toastwin_serial;
bool toastwin_show(const char *id, const char *name, const char *what, bool call, const char *photo_path) { (void)id; (void)name; (void)what; (void)call; (void)photo_path; return false; }   /* false: quem chama cai no aviso nativo */
bool toastwin_script(const char *name, const char *what, bool call, const char *photo_path) { (void)name; (void)what; (void)call; (void)photo_path; return false; }
bool toastwin_take_click(char *id, size_t cap) { (void)id; (void)cap; return false; }
bool toastwin_visible(void) { return false; }
void toastwin_close(void) { }
bool toastwin_dump(const char *path) { (void)path; return false; }
int toastwin_probe(const char *n) { (void)n; return -9999; }

/* ---------------- barra de título própria ---------------- */
float titlebar_height(void) { return 0.0f; }   /* a moldura é do gerenciador de janelas */
void titlebar_draw(cui_ctx *ui, app_state_t *s) { (void)ui; (void)s; }
void titlebar_set_fullscreen(bool on) { (void)on; }
bool titlebar_fullscreen(void) { return false; }
int titlebar_probe(const char *n) { (void)n; return -1; }
void briks_open_kofi(void) {
    const char *u = getenv("BRIKS_KOFI_URL"); if (!u || strncmp(u, "https://", 8)) u = "https://ko-fi.com/ygorbetine/goal?g=0";
    if (getenv("BRIKS_HIDDEN") || getenv("BRIKS_SCRIPT")) return;
    plat_open_url(u);
}

/* ---------------- firewall do Windows ---------------- */
void fw_maybe_prompt(void) { }
void fw_tick(void) { }
void fw_dialog(cui_ctx *ui, app_state_t *s) { (void)ui; (void)s; }
void fw_request(bool add) { (void)add; }
void fw_refresh(void) { }
bool fw_busy(void) { return false; }
bool fw_open(void) { return false; }
int fw_exists(void) { return 1; }   /* "liberado": no Linux o Briks não mexe no firewall (ufw/nftables são do administrador) */
const char *fw_msg(void) { return ""; }
const char *fw_state_text(void) { return "No Linux o Briks não altera o firewall. Se as chamadas diretas falharem, libere a saída UDP."; }

/* ---------------- atalhos globais ---------------- */
void hkw_set(const char *const acc[HK_N], int status[HK_N]) { (void)acc; if (status) for (int i = 0; i < HK_N; i++) status[i] = HKS_NONE; }
unsigned hkw_take(int i) { (void)i; return 0; }
void hkw_shutdown(void) { }
bool hkw_probe(unsigned mods, int vk) { (void)mods; (void)vk; return true; }
static char g_cap_inject[64];
void hkw_capture_begin(bool allow_mouse) { (void)allow_mouse; g_cap_inject[0] = 0; }
int hkw_capture_poll(char *out, size_t cap) {
    if (!g_cap_inject[0]) return 0;
    snprintf(out, cap, "%s", g_cap_inject); g_cap_inject[0] = 0; return 1;
}
void hkw_capture_inject(const char *acc) { snprintf(g_cap_inject, sizeof g_cap_inject, "%s", acc ? acc : ""); }
void ovlkey_set(bool on) { (void)on; }
int ovlkey_take(void) { return 0; }
int ovlkey_status(void) { return 0; }
void ovlkey_shutdown(void) { }

/* ---------------- sobreposição (overlay) de jogo ---------------- */
int overlay_state(void) { return 0; }
int overlay_probe(const char *n) { (void)n; return -9999; }
bool overlay_script(const char *args) { (void)args; return false; }
void overlay_tick(cui_ctx *ui, app_state_t *s) { (void)ui; (void)s; }
int overlay_tile_count(void) { return 0; }
const char *overlay_tile_name(int j) { (void)j; return ""; }
bool overlay_tile_enabled(int j) { (void)j; return false; }
void overlay_tile_enable(int j, bool on) { (void)j; (void)on; }
bool overlay_edit_active(void) { return false; }
void overlay_edit_toggle(void) { }
void overlay_edit_set(bool on) { (void)on; }
bool overlay_live_wanted(int slot, bool second) { (void)slot; (void)second; return false; }

/* ---------------- vidro (desfoque GL) ---------------- */
bool briks_glass_init(cui_app *app) { (void)app; return false; }   /* sem gancho: o app fica só translúcido, como com BRIKS_GLASS=0 */
void briks_glass_shutdown(void) { }
void briks_pile_set(int g, float px, float py, float ang_deg, float scale, float alpha) { (void)g; (void)px; (void)py; (void)ang_deg; (void)scale; (void)alpha; }

/* ---------------- prévia de áudio/vídeo na conversa ---------------- */
int media_kind_of(const char *name) { (void)name; return MEDIA_NONE; }
bool media_inline(cui_ctx *ui, app_state_t *s, const char *id, const char *path, const char *name, bool mine, float max_w) { (void)ui; (void)s; (void)id; (void)path; (void)name; (void)mine; (void)max_w; return false; }
void media_frame(cui_ctx *ui) { (void)ui; }
void media_shutdown(void) { }
int media_probe(const char *name) { (void)name; return -9999; }
void media_script(const char *cmd) { (void)cmd; }

/* ---------------- painel de sons da chamada ---------------- */
void sons_core_event(app_state_t *s, const jval *j, const char *ev) { (void)s; (void)j; (void)ev; }
void sons_on_room_joined(app_state_t *s) { (void)s; }
void sons_catalog_sync(const char *snapshot_json) { (void)snapshot_json; }
char *sons_group_catalog_json(const char *gid, const char *stored_snapshot_json) { (void)gid; (void)stored_snapshot_json; return NULL; }
void sons_note_snapshot(const char *gid, const jval *snapshot) { (void)gid; (void)snapshot; }
void sons_ask_missing(void) { }
void sons_popover(cui_ctx *ui, app_state_t *s) { (void)s; cui_text(ui, "O painel de sons ainda não existe na versão Linux.", .size = 12, .color = B_MUTED); }
void sons_dialogs(cui_ctx *ui, app_state_t *s) { (void)ui; (void)s; }
bool sons_panel_open(void) { return false; }
void sons_stop_all(void) { }
void sons_shutdown(void) { }
void sons_script(app_state_t *s, const char *cmd, const char *arg) { (void)s; (void)cmd; (void)arg; }
int sons_probe(const char *name) { (void)name; return -1; }
