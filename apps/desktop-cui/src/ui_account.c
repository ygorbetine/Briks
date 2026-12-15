/* Editor da conta para o diálogo de Perfil: foto, nome e @nick. Bloco independente (só depende de app_state_t e de
 * account.c) para poder ser encaixado em qualquer layout do Perfil. */
#include "briks_ui.h"
#include <stdio.h>
#include <string.h>
#include <math.h>
#include <windows.h>
#include <shlobj.h>
#include <stdlib.h>
#include "core.h"
#include "json.h"

void ui_account_editor(cui_ctx *ui, app_state_t *s) {
    /* ao abrir, o campo começa com o nome atual */
    static double last = -10.0;   /* o bloco só roda com o diálogo aberto: uma pausa nos quadros = acabou de abrir */
    const double now = (double)cui_time(ui);
    if (now - last > 0.4) { snprintf(s->name_edit, sizeof s->name_edit, "%s", s->user_name); s->profile_msg[0] = 0; }
    last = now;

    cui_box(ui, .width = CUI_FILL, .pad = 12, .gap = 12, .radius = 16, .bg = B_GLASS_CARD, .border = 1, .border_color = B_GLASS_BORDER) {
        /* foto */
        cui_text(ui, "Foto", .size = 12, .color = B_MUTED);
        cui_row(ui, .gap = 12, .align = CUI_ALIGN_CENTER) {
            briks_avatar(ui, s->user_name, 56, s->user_photo);
            cui_column(ui, .gap = 6) {
                cui_row(ui, .gap = 8) {
                    if (cui_button(ui, "Trocar foto", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) account_pick_photo(s);
                    if (cui_button(ui, "Usar a foto da conta", .variant = CUI_BUTTON_LINK, .size = CUI_SIZE_SM)) account_reset_photo(s);
                }
                cui_text(ui, "PNG ou JPEG. A imagem é recortada em quadrado.", .size = 11, .color = B_MUTED);
                char dp[1024]; int d = briks_image_drop(ui, "photo-drop", dp, sizeof dp);
                if (d > 0) account_set_photo_path(s, dp); else if (d < 0) account_pick_photo(s);
            }
        }
        /* nome */
        cui_text(ui, "Nome", .size = 12, .color = B_MUTED);
        cui_row(ui, .gap = 8, .align = CUI_ALIGN_CENTER) {
            cui_box(ui, .width = CUI_FILL) {
                int r = cui_input(ui, "name-edit", s->name_edit, sizeof s->name_edit, .placeholder = "Como seus amigos veem você");
                if ((r & CUI_SUBMITTED) && strcmp(s->name_edit, s->user_name)) account_set_name(s);
            }
            if (cui_button(ui, "Salvar", .variant = CUI_BUTTON_PRIMARY, .size = CUI_SIZE_SM, .disabled = !s->name_edit[0] || !strcmp(s->name_edit, s->user_name))) account_set_name(s);
        }
        /* @nick */
        cui_text(ui, "@nick", .size = 12, .color = B_MUTED);
        cui_row(ui, .gap = 10, .align = CUI_ALIGN_CENTER) {
            cui_box(ui, .width = CUI_FILL) { cui_textf(ui, "@%s", s->user_nick[0] ? s->user_nick : "…"); }
            if (cui_button(ui, "Trocar @nick", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) {
                s->profile_open = false; s->nick_open = true; s->nick_msg[0] = 0;
                snprintf(s->nick_edit, sizeof s->nick_edit, "%s", s->acct_nick);
            }
        }
        if (s->profile_msg[0]) cui_text(ui, s->profile_msg, .size = 12, .color = CUI_RGB(0xd9cdea));
    }
    cui_text(ui, "Seus amigos acham você pelo @nick e veem este nome e esta foto. Mensagens e grupos ficam guardados neste computador.", .size = 12, .color = B_MUTED);
}

/* ---------- segurança: sair dos outros computadores ---------- */

/* Computadores ligados ao @nick (PRF-12): lista as instalações de profile_keys e revoga uma (o livekit-token passa a recusar o peerId).
 * Só aparece com a migração 0009 no servidor (dev_remote); sem ela o cartão some e nada quebra. */
static void ui_devices_card(cui_ctx *ui, app_state_t *s) {
    const unsigned long long now = GetTickCount64();
    if (!s->dev_asked_at || now - s->dev_asked_at > 60000) account_devices_get(s);   /* atualiza ao abrir e a cada minuto */
    if (!s->dev_have || !s->dev_remote) return;
    cui_box(ui, .width = CUI_FILL, .pad = 12, .gap = 8, .radius = 16, .bg = B_GLASS_CARD, .border = 1, .border_color = B_GLASS_BORDER) {
        cui_text(ui, "Aparelhos ligados ao seu @nick", .size = 12, .color = B_MUTED);
        if (!s->dev_n) cui_text(ui, "Nenhum aparelho registrado ainda.", .size = 12, .color = B_MUTED);
        for (int i = 0; i < s->dev_n; i++) {
            const bool cur = !strcmp(s->devs[i].peer, s->dev_current), asking = !cur && !strcmp(s->devs[i].peer, s->dev_confirm);
            cui_push_id_int(ui, 7300 + i);
            cui_box(ui, .dir = CUI_ROW, .width = CUI_FILL, .gap = 8, .align = CUI_ALIGN_CENTER) {
                if (s->devs[i].mobile) cui_box(ui, .width = CUI_PX(16), .height = CUI_PX(16), .align = CUI_ALIGN_CENTER, .justify = CUI_JUSTIFY_CENTER) { briks_phone_glyph(ui, 15, cur ? B_ONLINE : B_MUTED); }
                else cui_icon(ui, CUI_ICON_MONITOR, 16, cur ? B_ONLINE : B_MUTED);
                cui_column(ui, .gap = 1, .width = CUI_FILL) {
                    char t[120]; snprintf(t, sizeof t, "%s%s", s->devs[i].name[0] ? s->devs[i].name : s->devs[i].mobile ? "Celular sem nome" : "Computador sem nome", cur ? " (este)" : "");
                    cui_text(ui, t, .size = 13, .nowrap = true);
                    char d[80]; snprintf(d, sizeof d, s->devs[i].used[0] ? "Último uso em %s" : "Sem uso registrado", s->devs[i].used);
                    cui_text(ui, d, .size = 12, .color = B_MUTED, .nowrap = true);
                }
                if (!cur && !asking) { if (cui_button(ui, "Revogar", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) { snprintf(s->dev_confirm, sizeof s->dev_confirm, "%s", s->devs[i].peer); s->dev_msg[0] = 0; } }
                if (!cur && asking) {
                    if (cui_button(ui, "Confirmar", .variant = CUI_BUTTON_DANGER, .size = CUI_SIZE_SM)) { char id[48]; snprintf(id, sizeof id, "%s", s->devs[i].peer); s->dev_confirm[0] = 0; account_device_revoke(s, id); }
                    if (cui_button(ui, "Cancelar", .variant = CUI_BUTTON_GHOST, .size = CUI_SIZE_SM)) s->dev_confirm[0] = 0;
                }
            }
            cui_pop_id(ui);
        }
        cui_text(ui, "Revogar tira o aparelho da conta (computador ou celular): ele perde o acesso às salas de chamada. Para derrubar também o login, use Sair dos outros computadores.", .size = 12, .color = B_MUTED, .width = CUI_FILL);
        if (s->dev_msg[0]) cui_text(ui, s->dev_msg, .size = 12, .color = CUI_RGB(0xd9cdea), .width = CUI_FILL);
    }
}

void ui_others_section(cui_ctx *ui, app_state_t *s) {
    ui_devices_card(ui, s);
    /* segurança: derruba a conta nos outros computadores (perdeu um aparelho, ou esqueceu logado) */
    cui_box(ui, .width = CUI_FILL, .pad = 12, .gap = 8, .radius = 16, .bg = B_GLASS_CARD, .border = 1, .border_color = B_GLASS_BORDER) {
        cui_text(ui, "Outros computadores", .size = 12, .color = B_MUTED);
        cui_text(ui, "Se você esqueceu a conta aberta em outro computador, ou perdeu um aparelho, desconecte-a de todos os outros. Este continua conectado.", .size = 12, .width = CUI_FILL);
        if (!s->others_confirm) {
            if (cui_button(ui, "Sair dos outros computadores", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM, .loading = s->others_busy)) { s->others_confirm = true; s->others_msg[0] = 0; }
        } else {
            cui_row(ui, .gap = 8) {
                if (cui_button(ui, "Confirmar", .variant = CUI_BUTTON_DANGER, .size = CUI_SIZE_SM, .loading = s->others_busy)) account_logout_others(s);
                if (cui_button(ui, "Cancelar", .variant = CUI_BUTTON_GHOST, .size = CUI_SIZE_SM)) s->others_confirm = false;
            }
        }
        if (s->others_msg[0]) cui_text(ui, s->others_msg, .size = 12, .color = CUI_RGB(0xd9cdea), .width = CUI_FILL);
    }
}

/* ---------- cópia cifrada da identidade, recuperável por frase ---------- */

/* ---------- Ligar um celular (QR + código de 6 dígitos; core: accounts/pairing.rs, docs/plans/ligar-celular-qr.md) ----------
 * O QR e o código valem 5 minutos e uma vez. Quem escaneia leva a identidade deste computador cifrada; quem digita o código só aparece aqui como
 * "Aprovar celular X?" com 4 dígitos de conferência que o celular também mostra. */
static struct { bool open, req; int n; unsigned char mat[100 * 100]; char id[48], code[8], name[64], conf[8], err[200], done[160]; ULONGLONG t0; cui_texture tex; } g_pair;

void pair_core_event(app_state_t *s, const jval *j, const char *ev) {
    (void)s;
    if (!strcmp(ev, "pair.created")) {
        memset(&g_pair.mat, 0, sizeof g_pair.mat); g_pair.n = 0;
        const jval *m = json_get(j, "matrix"); const int n = json_len(m);
        if (n > 0 && n <= 100) for (int y = 0; y < n; y++) { const jval *r = json_at(m, y); const char *t = r && r->type == J_STR ? r->str : ""; for (int x = 0; x < n && t[x]; x++) g_pair.mat[y * 100 + x] = t[x] == '1'; }
        g_pair.n = n; g_pair.tex = 0;   /* a textura antiga é refeita no próximo quadro de desenho */
        snprintf(g_pair.id, sizeof g_pair.id, "%s", json_str(j, "id", "")); snprintf(g_pair.code, sizeof g_pair.code, "%s", json_str(j, "code", ""));
        g_pair.t0 = GetTickCount64(); g_pair.req = false; g_pair.err[0] = g_pair.done[0] = 0; g_pair.open = true;
    } else if (!strcmp(ev, "pair.request")) {
        snprintf(g_pair.name, sizeof g_pair.name, "%s", json_str(j, "name", "Celular")); snprintf(g_pair.conf, sizeof g_pair.conf, "%s", json_str(j, "confirm", ""));
        g_pair.req = true; g_pair.open = true;
    } else if (!strcmp(ev, "pair.closed")) {
        const char *r = json_str(j, "reason", ""); g_pair.req = false; g_pair.n = 0;
        snprintf(g_pair.done, sizeof g_pair.done, "%s", !strcmp(r, "approved") ? "Pronto: o celular foi ligado à sua conta." : !strcmp(r, "gone") ? "Pronto: o celular leu o QR e foi ligado à sua conta." : !strcmp(r, "denied") ? "Pedido recusado." : !strcmp(r, "expired") ? "O código venceu (5 minutos). Gere outro." : !strcmp(r, "session") ? "Sua sessão expirou. Entre de novo." : "");
    } else if (!strcmp(ev, "pair.result")) {
        { const jval *okv = json_get(j, "ok"); if (okv && okv->type == J_BOOL && okv->b) return; }
        { snprintf(g_pair.err, sizeof g_pair.err, "%s", json_str(j, "message", "Não foi possível ligar o celular.")); g_pair.open = true; }
    }
}

static void pair_start(void) { g_pair.err[0] = g_pair.done[0] = 0; g_pair.req = false; core_send("{\"cmd\":\"pair.create\"}"); }

static void ui_pair_section(cui_ctx *ui, app_state_t *s) {
    (void)s;
    cui_text(ui, "Ligar um celular", .font = CUI_FONT_MEDIUM);
    cui_box(ui, .width = CUI_FILL, .pad = 12, .gap = 10, .radius = 16, .bg = B_GLASS_CARD, .border = 1, .border_color = B_GLASS_BORDER) {
        cui_text(ui, "Mostra um QR para o Briks do celular ler. Sem digitar frase nenhuma: o celular passa a usar a sua identidade e vê seus grupos.", .size = 13, .color = B_MUTED, .width = CUI_FILL);
        if (cui_button(ui, "Ligar um celular", .variant = CUI_BUTTON_PRIMARY, .size = CUI_SIZE_SM)) pair_start();
        if (g_pair.done[0] && !g_pair.open) cui_text(ui, g_pair.done, .size = 12, .color = CUI_RGB(0xd9cdea), .width = CUI_FILL);
    }
}

static void ui_pair_dialogs(cui_ctx *ui, app_state_t *s) {
    (void)s;
    cui_vec2 vp = cui_viewport_size(ui);
    static bool was_open;
    if (was_open && !g_pair.open && g_pair.n > 0) { core_send("{\"cmd\":\"pair.cancel\"}"); g_pair.n = 0; }
    was_open = g_pair.open;
    if (g_pair.open && g_pair.n > 0 && !g_pair.tex) {   /* QR -> textura: 10 px por módulo, 4 de margem branca */
        const int mod = 10, q = 4, w = (g_pair.n + 2 * q) * mod; unsigned char *px = (unsigned char *)malloc((size_t)w * w * 4);
        if (px) {
            for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) { const int mx = x / mod - q, my = y / mod - q; const bool dark = mx >= 0 && my >= 0 && mx < g_pair.n && my < g_pair.n && g_pair.mat[my * 100 + mx]; unsigned char *p = px + ((size_t)y * w + x) * 4; p[0] = p[1] = p[2] = dark ? 0 : 255; p[3] = 255; }
            g_pair.tex = cui_image_create(ui, w, w, px); free(px);
        }
    }
    cui_dialog(ui, "Ligar um celular", &g_pair.open, .width = fminf(440.0f, fmaxf(vp.x - 48.0f, 300.0f))) {
        if (g_pair.req) {   /* pedido por código: só segue com o Sim */
            char t[160]; snprintf(t, sizeof t, "Aprovar o celular \"%s\"?", g_pair.name);
            cui_text(ui, t, .font = CUI_FONT_MEDIUM, .width = CUI_FILL);
            snprintf(t, sizeof t, "Código de conferência: %s", g_pair.conf);
            cui_text(ui, t, .size = 20, .width = CUI_FILL);
            cui_text(ui, "O celular mostra os mesmos 4 números. Se forem diferentes, ou se você não pediu isso, toque em Não.", .size = 12, .color = B_MUTED, .width = CUI_FILL);
            cui_dialog_footer(ui) {
                char cmd[160];
                if (cui_button(ui, "Não", .variant = CUI_BUTTON_SECONDARY)) { snprintf(cmd, sizeof cmd, "{\"cmd\":\"pair.approve\",\"id\":\"%s\",\"ok\":false}", g_pair.id); core_send(cmd); g_pair.open = false; g_pair.req = false; }
                if (cui_button(ui, "Sim, ligar", .variant = CUI_BUTTON_PRIMARY)) { snprintf(cmd, sizeof cmd, "{\"cmd\":\"pair.approve\",\"id\":\"%s\",\"ok\":true}", g_pair.id); core_send(cmd); }
            }
        } else if (g_pair.n > 0) {
            cui_text(ui, "No celular: Briks > Ajustes > Ligar ao meu computador, e aponte a câmera.", .size = 13, .color = B_MUTED, .width = CUI_FILL);
            if (g_pair.tex) cui_image_ex(ui, g_pair.tex, &(cui_image_opts){ .width = CUI_PX(260), .height = CUI_PX(260) });
            cui_text(ui, "Sem câmera? No celular digite o código:", .size = 12, .color = B_MUTED, .width = CUI_FILL);
            char c3[16]; snprintf(c3, sizeof c3, "%.3s %.3s", g_pair.code, g_pair.code + 3);
            cui_text(ui, c3, .size = 26, .font = CUI_FONT_MEDIUM);
            const ULONGLONG el = (GetTickCount64() - g_pair.t0) / 1000ull; char v[80]; snprintf(v, sizeof v, "Vale por mais %llu min %02llu s, uma vez só.", el >= 300 ? 0ull : (300 - el) / 60, el >= 300 ? 0ull : (300 - el) % 60);
            cui_text(ui, v, .size = 12, .color = B_MUTED, .width = CUI_FILL);
            cui_request_redraw(ui);
        } else if (g_pair.err[0]) cui_text(ui, g_pair.err, .size = 13, .color = CUI_RGB(0xff9a9a), .width = CUI_FILL);
        else if (g_pair.done[0]) cui_text(ui, g_pair.done, .size = 14, .width = CUI_FILL);
        else cui_text(ui, "Gerando o QR…", .color = B_MUTED);
    }
    if (!g_pair.open && g_pair.tex) { cui_image_destroy(ui, g_pair.tex); g_pair.tex = 0; }
}

/* ---- frase de recuperação guardada sozinha (core: backup.auto; docs/plans/frase-automatica.md) ----
 * No primeiro login sem cópia o core gera a frase, grava Documentos\Briks\frase-de-recuperacao.txt e só então envia a cópia cifrada.
 * A frase nunca vai ao servidor em texto; aqui ela só existe na memória enquanto o aviso está aberto. */
static struct {
    bool asked, auto_sent, notice_open, view_open, delete_open;
    bool has_path, file_ok;
    char path[520];
    char words[12][24]; int nwords;
    char msg[200];
} g_phr;

static void phr_wipe(void) { memset(g_phr.words, 0, sizeof g_phr.words); g_phr.nwords = 0; }
static void phr_copy(char *d, size_t n, const char *x) { snprintf(d, n, "%s", x ? x : ""); }
static void phr_words(const struct jval *w) {
    phr_wipe();
    for (int i = 0; i < 12 && i < json_len(w); i++) { const jval *x = json_at(w, i); phr_copy(g_phr.words[i], sizeof g_phr.words[i], x && x->type == J_STR ? x->str : ""); }
    g_phr.nwords = 12;
}
static void phr_clip(const char *utf8) {
    int n = MultiByteToWideChar(CP_UTF8, 0, utf8, -1, NULL, 0); if (n <= 0) return;
    HGLOBAL h = GlobalAlloc(GMEM_MOVEABLE, (size_t)n * sizeof(wchar_t)); if (!h) return;
    MultiByteToWideChar(CP_UTF8, 0, utf8, -1, (wchar_t *)GlobalLock(h), n); GlobalUnlock(h);
    if (OpenClipboard(NULL)) { EmptyClipboard(); if (!SetClipboardData(CF_UNICODETEXT, h)) GlobalFree(h); CloseClipboard(); } else GlobalFree(h);
}
static void phr_copy_words(void) {
    char t[400]; t[0] = 0;
    for (int i = 0; i < g_phr.nwords; i++) { if (i) strcat(t, " "); strncat(t, g_phr.words[i], sizeof t - strlen(t) - 1); }
    phr_clip(t); memset(t, 0, sizeof t);
}
static void phr_open_folder(void) {
    if (!g_phr.path[0]) return;
    wchar_t w[540], arg[600];
    if (!MultiByteToWideChar(CP_UTF8, 0, g_phr.path, -1, w, 540)) return;
    swprintf(arg, 600, L"/select,\"%ls\"", w);
    ShellExecuteW(NULL, L"open", L"explorer.exe", arg, NULL, SW_SHOWNORMAL);
}
static void phr_print(void) {
    wchar_t w[540];
    if (g_phr.path[0] && MultiByteToWideChar(CP_UTF8, 0, g_phr.path, -1, w, 540)) ShellExecuteW(NULL, L"print", w, NULL, NULL, SW_HIDE);
}
static void phr_documents(char *out, size_t n) {
    wchar_t w[MAX_PATH]; out[0] = 0;
    if (SHGetFolderPathW(NULL, CSIDL_PERSONAL, NULL, 0, w) == S_OK) WideCharToMultiByte(CP_UTF8, 0, w, -1, out, (int)n, NULL, NULL);
}

void phrase_on_backup_state(app_state_t *s) {
    if (getenv("BRIKS_DEV_PHRASE") && !g_phr.notice_open && !g_phr.asked) {   /* teste visual: abre o aviso com palavras de mentira, sem tocar na cópia real */
        static const char *demo[12] = { "abacate", "bondade", "cabana", "dinheiro", "elefante", "fazenda", "girafa", "hotel", "irmao", "janela", "kiwi", "lago" };
        for (int i = 0; i < 12; i++) phr_copy(g_phr.words[i], sizeof g_phr.words[i], demo[i]);
        g_phr.nwords = 12; phr_copy(g_phr.path, sizeof g_phr.path, "C:\\Users\\voce\\Documents\\Briks\\frase-de-recuperacao.txt");
        g_phr.has_path = g_phr.file_ok = g_phr.notice_open = true; g_phr.asked = true; return;
    }
    if (!g_phr.asked) { g_phr.asked = true; core_send("{\"cmd\":\"backup.file.status\"}"); }
    if (s->backup_known == BKP_NONE && !g_phr.auto_sent && core_state() == CORE_READY) {
        char dir[MAX_PATH * 3], esc[MAX_PATH * 3 + 64], line[MAX_PATH * 3 + 128];
        phr_documents(dir, sizeof dir);
        if (!dir[0]) return;
        g_phr.auto_sent = true;
        json_escape(dir, esc, sizeof esc);
        snprintf(line, sizeof line, "{\"cmd\":\"backup.auto\",\"dir\":\"%s\"}", esc);
        core_send(line);
    }
}

void phrase_core_event(app_state_t *s, const struct jval *j, const char *ev) {
    cui_request_redraw(cui_app_ui(s->app));
    if (!strcmp(ev, "backup.auto")) {
        phr_copy(g_phr.path, sizeof g_phr.path, json_str(j, "path", "")); g_phr.has_path = g_phr.path[0] != 0; g_phr.file_ok = g_phr.has_path;
        phr_words(json_get(j, "words")); g_phr.notice_open = true; g_phr.msg[0] = 0;
    } else if (!strcmp(ev, "backup.file")) {
        phr_copy(g_phr.path, sizeof g_phr.path, json_str(j, "path", "")); g_phr.has_path = g_phr.path[0] != 0; { const jval *ex = json_get(j, "exists"); g_phr.file_ok = ex && ex->type == J_BOOL && ex->b; }
    } else if (!strcmp(ev, "backup.file.words")) {
        phr_words(json_get(j, "words")); g_phr.view_open = true;
    }
}

static void phr_words_grid(cui_ctx *ui) {
    for (int row = 0; row < 4; row++) {
        cui_row(ui, .gap = 8, .width = CUI_FILL) {
            for (int col = 0; col < 3; col++) {
                const int i = row * 3 + col;
                cui_push_id_int(ui, 4300 + i);
                cui_box(ui, .dir = CUI_ROW, .width = CUI_FILL, .pad_x = 12, .pad_y = 9, .gap = 8, .radius = 12, .bg = B_GLASS_CARD, .border = 1, .border_color = B_GLASS_BORDER, .align = CUI_ALIGN_CENTER) {
                    char n[8]; snprintf(n, sizeof n, "%d", i + 1);
                    cui_text(ui, n, .size = 11, .color = B_MUTED);
                    cui_text(ui, g_phr.words[i], .font = CUI_FONT_MEDIUM, .nowrap = true);
                }
                cui_pop_id(ui);
            }
        }
    }
}

static void phr_actions(cui_ctx *ui) {
    cui_row(ui, .gap = 8) {
        if (cui_button(ui, "Abrir pasta", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) phr_open_folder();
        if (cui_button(ui, "Copiar frase", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) phr_copy_words();
        if (cui_button(ui, "Imprimir", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) phr_print();
    }
}

static void ui_phrase_dialogs(cui_ctx *ui, app_state_t *s) {
    (void)s;
    cui_vec2 vp = cui_viewport_size(ui);
    cui_dialog(ui, "Guardamos sua frase de recuperação", &g_phr.notice_open, .width = fminf(540.0f, fmaxf(vp.x - 48.0f, 300.0f))) {
        cui_text(ui, "Sua conta agora tem uma cópia de segurança da identidade, cifrada por esta frase de 12 palavras. Se você perder tudo (PC formatado, celular novo), é ela que reabre a conta.", .color = B_MUTED, .width = CUI_FILL);
        phr_words_grid(ui);
        cui_text(ui, "Arquivo guardado em:", .size = 12, .color = B_MUTED);
        cui_text(ui, g_phr.path, .size = 12, .width = CUI_FILL);
        phr_actions(ui);
        cui_box(ui, .width = CUI_FILL, .pad_x = 12, .pad_y = 9, .radius = 12, .bg = CUI_RGBA(0xe8c46a1c), .border = 1, .border_color = CUI_RGBA(0xe8c46a55)) {
            cui_text(ui, "Quem tiver este arquivo abre a sua conta em outro aparelho. Guarde uma cópia em lugar seguro (pendrive, papel) e não envie a ninguém. Em Conta você pode ver a frase de novo, trocá-la ou apagar o arquivo.", .size = 12, .color = CUI_RGB(0xf0d79a), .width = CUI_FILL);
        }
    }
    if (!g_phr.notice_open && !g_phr.view_open) phr_wipe();
    cui_dialog(ui, "Sua frase de recuperação", &g_phr.view_open, .width = fminf(540.0f, fmaxf(vp.x - 48.0f, 300.0f))) {
        phr_words_grid(ui);
        phr_actions(ui);
        cui_text(ui, "Quem tiver estas palavras abre a sua conta. Não compartilhe.", .size = 12, .color = B_MUTED, .width = CUI_FILL);
    }
    cui_dialog(ui, "Apagar o arquivo da frase", &g_phr.delete_open, .width = fminf(440.0f, fmaxf(vp.x - 48.0f, 300.0f))) {
        cui_text(ui, "O arquivo é apagado deste computador. A cópia cifrada na sua conta continua, mas sem a frase (e sem outra cópia dela) ninguém consegue abri-la. Só apague se a frase estiver guardada em outro lugar.", .color = B_MUTED, .width = CUI_FILL);
        cui_dialog_footer(ui) {
            if (cui_button(ui, "Apagar arquivo", .variant = CUI_BUTTON_DANGER)) { core_send("{\"cmd\":\"backup.file.delete\"}"); g_phr.delete_open = false; }
        }
    }
}

static void ui_phrase_file_row(cui_ctx *ui) {
    if (!g_phr.has_path) return;
    if (g_phr.file_ok) {
        cui_text(ui, "Frase guardada neste computador em:", .size = 12, .color = B_MUTED);
        cui_text(ui, g_phr.path, .size = 12, .width = CUI_FILL);
        cui_row(ui, .gap = 8) {
            if (cui_button(ui, "Ver de novo", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) core_send("{\"cmd\":\"backup.file.show\"}");
            if (cui_button(ui, "Abrir pasta", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) phr_open_folder();
            if (cui_button(ui, "Apagar arquivo", .variant = CUI_BUTTON_LINK, .size = CUI_SIZE_SM)) g_phr.delete_open = true;
        }
    } else {
        cui_text(ui, "O arquivo da frase não está mais em:", .size = 12, .color = CUI_RGB(0xf0d79a));
        cui_text(ui, g_phr.path, .size = 12, .width = CUI_FILL);
    }
}

void ui_backup_section(cui_ctx *ui, app_state_t *s) {
    ui_pair_section(ui, s);
    cui_text(ui, "Cópia de segurança da identidade", .font = CUI_FONT_MEDIUM);
    cui_box(ui, .width = CUI_FILL, .pad = 12, .gap = 10, .radius = 16, .bg = B_GLASS_CARD, .border = 1, .border_color = B_GLASS_BORDER) {
        if (s->backup_known == BKP_UNKNOWN) cui_text(ui, "Consultando…", .size = 13, .color = B_MUTED);
        else if (s->backup_known == BKP_NONE) {
            cui_text(ui, "Sem cópia. Se este computador for formatado ou trocado, sua identidade se perde e seus amigos passam a ver uma chave nova.", .size = 13, .color = B_MUTED, .width = CUI_FILL);
            if (cui_button(ui, "Criar cópia de segurança", .variant = CUI_BUTTON_PRIMARY, .size = CUI_SIZE_SM)) account_backup_create(s);
        } else if (s->backup_known == BKP_OK) {
            char t[120]; snprintf(t, sizeof t, s->backup_date[0] ? "Cópia guardada em %s. Só a sua frase consegue abri-la." : "Cópia guardada. Só a sua frase consegue abri-la.", s->backup_date);
            cui_row(ui, .gap = 8, .align = CUI_ALIGN_CENTER) {
                cui_box(ui, .width = CUI_PX(8), .height = CUI_PX(8), .radius = 4, .bg = B_ONLINE) {}
                cui_text(ui, t, .size = 13);
            }
            cui_row(ui, .gap = 8) {
                if (cui_button(ui, "Trocar frase", .variant = CUI_BUTTON_SECONDARY, .size = CUI_SIZE_SM)) account_backup_create(s);
                if (cui_button(ui, "Apagar cópia", .variant = CUI_BUTTON_LINK, .size = CUI_SIZE_SM)) s->backup_delete_open = true;
            }
            ui_phrase_file_row(ui);
        } else {
            cui_text(ui, "Esta conta tem uma cópia de outra identidade (de outro computador). Recupere-a aqui para seus amigos reconhecerem você.", .size = 13, .color = B_MUTED, .width = CUI_FILL);
            cui_row(ui, .gap = 8) {
                if (cui_button(ui, "Recuperar neste computador", .variant = CUI_BUTTON_PRIMARY, .size = CUI_SIZE_SM)) { s->backup_restore_open = true; s->backup_msg[0] = 0; }
                if (cui_button(ui, "Apagar cópia", .variant = CUI_BUTTON_LINK, .size = CUI_SIZE_SM)) s->backup_delete_open = true;
            }
        }
        if (s->backup_msg[0] && !s->backup_restore_open) cui_text(ui, s->backup_msg, .size = 12, .color = CUI_RGB(0xd9cdea), .width = CUI_FILL);
    }
    cui_text(ui, "A chave é cifrada neste computador com uma frase de 12 palavras. O servidor guarda só o pacote cifrado: sem a frase, ninguém abre, nem nós.", .size = 12, .color = B_MUTED);
}

void ui_backup_dialogs(cui_ctx *ui, app_state_t *s) {
    ui_pair_dialogs(ui, s);
    ui_phrase_dialogs(ui, s);
    cui_vec2 vp = cui_viewport_size(ui);
    /* fechar o diálogo da frase sem confirmar descarta a frase (nada foi enviado) */
    static bool phrase_was_open;
    if (phrase_was_open && !s->backup_phrase_open && s->backup_words[0][0]) account_backup_cancel(s);
    phrase_was_open = s->backup_phrase_open;

    cui_dialog(ui, "Sua frase de recuperação", &s->backup_phrase_open, .width = fminf(520.0f, fmaxf(vp.x - 48.0f, 280.0f))) {
        cui_text(ui, "Anote estas 12 palavras, na ordem, em papel ou num gerenciador de senhas. Ela aparece só agora.", .color = B_MUTED, .width = CUI_FILL);
        for (int row = 0; row < 4; row++) {
            cui_row(ui, .gap = 8, .width = CUI_FILL) {
                for (int col = 0; col < 3; col++) {
                    const int i = row * 3 + col;
                    cui_push_id_int(ui, 4100 + i);
                    cui_box(ui, .dir = CUI_ROW, .width = CUI_FILL, .pad_x = 12, .pad_y = 9, .gap = 8, .radius = 12, .bg = B_GLASS_CARD, .border = 1, .border_color = B_GLASS_BORDER, .align = CUI_ALIGN_CENTER) {
                        char n[8]; snprintf(n, sizeof n, "%d", i + 1);
                        cui_text(ui, n, .size = 11, .color = B_MUTED);
                        cui_text(ui, s->backup_words[i], .font = CUI_FONT_MEDIUM, .nowrap = true);
                    }
                    cui_pop_id(ui);
                }
            }
        }
        cui_box(ui, .width = CUI_FILL, .pad_x = 12, .pad_y = 9, .radius = 12, .bg = CUI_RGBA(0xe8c46a1c), .border = 1, .border_color = CUI_RGBA(0xe8c46a55)) {
            cui_text(ui, "Quem tiver a frase e a sua conta consegue se passar por você. Se você perder a frase, a cópia não pode ser aberta por ninguém.", .size = 12, .color = CUI_RGB(0xf0d79a), .width = CUI_FILL);
        }
        cui_switch(ui, "Anotei a frase em um lugar seguro", &s->backup_ack);
        cui_dialog_footer(ui) {
            if (cui_button(ui, "Concluir e guardar a cópia", .variant = CUI_BUTTON_PRIMARY, .disabled = !s->backup_ack, .loading = s->backup_busy)) account_backup_confirm(s);
        }
    }

    cui_dialog(ui, "Recuperar identidade", &s->backup_restore_open, .width = fminf(480.0f, fmaxf(vp.x - 48.0f, 280.0f))) {
        cui_text(ui, "Digite as 12 palavras da sua frase de recuperação, separadas por espaço.", .color = B_MUTED, .width = CUI_FILL);
        int r = cui_input(ui, "backup-phrase", s->backup_input, sizeof s->backup_input, .placeholder = "palavra1 palavra2 … palavra12", .autofocus = true);
        cui_text(ui, "A identidade atual deste computador é substituída pela recuperada (a atual fica guardada como reserva neste computador).", .size = 12, .color = B_MUTED, .width = CUI_FILL);
        if (s->backup_msg[0]) cui_text(ui, s->backup_msg, .size = 13, .color = CUI_RGB(0xff9a9a), .width = CUI_FILL);
        cui_dialog_footer(ui) {
            if (cui_button(ui, "Recuperar", .variant = CUI_BUTTON_PRIMARY, .disabled = !s->backup_input[0], .loading = s->backup_busy) || ((r & CUI_SUBMITTED) && s->backup_input[0])) account_backup_restore(s);
        }
    }
    if (!s->backup_restore_open && s->backup_input[0]) memset(s->backup_input, 0, sizeof s->backup_input);   /* fechou: a frase digitada não fica na memória */

    cui_dialog(ui, "Apagar cópia de segurança", &s->backup_delete_open, .width = fminf(420.0f, fmaxf(vp.x - 48.0f, 280.0f))) {
        cui_text(ui, "A cópia cifrada é apagada do servidor. A identidade deste computador continua funcionando, mas não poderá mais ser recuperada em outro.", .color = B_MUTED, .width = CUI_FILL);
        cui_dialog_footer(ui) {
            if (cui_button(ui, "Apagar cópia", .variant = CUI_BUTTON_DANGER, .loading = s->backup_busy)) account_backup_delete(s);
        }
    }
}
