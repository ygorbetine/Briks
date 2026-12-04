#include "backend.h"
#include "plat/plat.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32
#define BK_EXE_REL "backend" PLAT_SEP "briks-desktop-backend.exe"
#else
#define BK_EXE_REL "backend" PLAT_SEP "briks-desktop-backend"
#endif

static plat_atomic_t g_status = BK_STOPPED;
static char g_error[256];
static char g_host[64];
static int g_port;
static char g_token[65];
static plat_proc *g_proc;

bk_status_t bk_status(void) { return (bk_status_t)g_status; }
const char *bk_error(void) { return g_error; }

static void fail(const char *msg) {
    snprintf(g_error, sizeof g_error, "%s", msg);
    plat_atomic_set(&g_status, BK_FAILED);
}

static void start_thread(void *unused) {
    (void)unused;
    unsigned char rnd[32];
    if (!plat_random(rnd, sizeof rnd)) { fail("Sem fonte de aleatoriedade."); return; }
    for (int i = 0; i < 32; i++) snprintf(g_token + i * 2, 3, "%02x", rnd[i]);

    char dir[PLAT_PATH_MAX], exe[PLAT_PATH_MAX + 64], data[PLAT_PATH_MAX];
    plat_exe_dir(dir, sizeof dir);
    snprintf(exe, sizeof exe, "%s" PLAT_SEP BK_EXE_REL, dir);
    if (!plat_file_exists(exe)) { fail("backend" PLAT_SEP "briks-desktop-backend não encontrado ao lado do executável."); return; }
    /* Pasta própria do experimento: nunca toca nos dados do Briks de produção (@briks\desktop). */
    if (!plat_data_dir(data, sizeof data)) { fail("Pasta de dados indisponível."); return; }
    { const char *o = getenv("BRIKS_CUI_DATA"); if (o && o[0]) snprintf(data, sizeof data, "%s", o); }   /* testes: pasta isolada (use junto com BRIKS_CORE_DATA) */
    plat_mkdir(data);

    char e_tok[96], e_dat[PLAT_PATH_MAX + 32];
    snprintf(e_tok, sizeof e_tok, "BRIKS_LOCAL_TOKEN=%s", g_token);
    snprintf(e_dat, sizeof e_dat, "BRIKS_DATA_DIR=%s", data);
    /* O backend sai quando o stdin fecha (vigia do processo pai): plat_spawn entrega um pipe que fica aberto enquanto vivermos. */
    const char *env[] = { e_tok, e_dat, "BRIKS_WEB_ORIGIN=http://localhost:5173", "BRIKS_BACKEND_BIND=127.0.0.1:0", NULL };
    plat_spawn_t sp = { exe, NULL, dir, env };
    g_proc = plat_spawn(&sp);
    if (!g_proc) { fail("Não foi possível iniciar o serviço local do Briks."); return; }

    char buf[4096]; size_t len = 0;
    const unsigned long t0 = plat_tick_ms();
    while (plat_tick_ms() - t0 < 20000) {
        int got = plat_proc_read(g_proc, buf + len, sizeof buf - 1 - len, 30);
        if (got < 0) break;      /* processo terminou */
        if (!got) continue;
        len += (size_t)got; buf[len] = 0;
        char *ready = strstr(buf, "BRIKS_BACKEND_READY");
        if (ready) {
            char *url = strstr(ready, "http://");
            char *end = url ? strpbrk(url, "\"\r\n") : NULL;
            if (url && end) {
                *end = 0;
                char *colon = strrchr(url + 7, ':');
                if (colon) {
                    g_port = atoi(colon + 1);
                    size_t hl = (size_t)(colon - (url + 7));
                    if (hl >= sizeof g_host) hl = sizeof g_host - 1;
                    memcpy(g_host, url + 7, hl); g_host[hl] = 0;
                    plat_proc_close_out(g_proc);
                    plat_atomic_set(&g_status, BK_READY);
                    return;
                }
            }
        }
        if (len >= sizeof buf - 1) break;
    }
    plat_proc_close_out(g_proc);
    fail("O serviço local do Briks não respondeu a tempo.");
}

void bk_start(void) {
    if (g_status != BK_STOPPED) return;
    plat_atomic_set(&g_status, BK_STARTING);
    plat_thread *t = plat_thread_start(start_thread, NULL);
    if (t) plat_thread_detach(t); else fail("Falha ao iniciar o serviço local do Briks.");
}

void bk_stop(void) {
    if (g_proc) { plat_proc_stop(g_proc, 300, false); plat_proc_free(g_proc); g_proc = NULL; }   /* 1.4.1: força o fim do backend local (o Job/grupo leva os netos) */
    plat_atomic_set(&g_status, BK_STOPPED);
}

struct bk_call {
    plat_atomic_t done;
    int status;
    char *body;
    char method[8], path[192], bearer[512];
    char *req;
    plat_thread *thread;
};

static void call_thread(void *arg) {
    bk_call *c = arg;
    char hdr[1024];
    int n = snprintf(hdr, sizeof hdr, "X-Briks-Desktop-Token: %s\r\nContent-Type: application/json\r\n", g_token);
    if (c->bearer[0]) n += snprintf(hdr + n, sizeof hdr - (size_t)n, "Authorization: Bearer %s\r\n", c->bearer);
    plat_http_request(g_host, g_port, c->method, c->path, hdr, c->req, &c->status, &c->body);
    plat_atomic_set(&c->done, 1);
}

bk_call *bk_request(const char *method, const char *path, const char *body, const char *bearer) {
    bk_call *c = calloc(1, sizeof *c);
    if (!c) return NULL;
    snprintf(c->method, sizeof c->method, "%s", method);
    snprintf(c->path, sizeof c->path, "%s", path);
    if (bearer) snprintf(c->bearer, sizeof c->bearer, "%s", bearer);
    if (body) c->req = plat_strdup(body);
    c->thread = plat_thread_start(call_thread, c);
    if (!c->thread) { c->body = plat_strdup(""); c->done = 1; }
    return c;
}

bool bk_done(const bk_call *c) { return c && c->done; }
int bk_http_status(const bk_call *c) { return c ? c->status : 0; }
const char *bk_body(const bk_call *c) { return c && c->body ? c->body : ""; }

void bk_free(bk_call *c) {
    if (!c) return;
    if (c->thread) plat_thread_join(c->thread, 35000);
    free(c->body); free(c->req); free(c);
}
