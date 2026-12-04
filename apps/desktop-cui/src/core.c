#include "core.h"
#include "plat/plat.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define Q_CAP 256
#define LINE_MAX_BYTES 65536
#ifdef _WIN32
#define CORE_EXE_NAME "briks-core.exe"
#else
#define CORE_EXE_NAME "briks-core"
#endif

static plat_atomic_t g_state = CORE_STOPPED;
static char g_error[256];
static plat_sock g_sock = PLAT_BAD_SOCK;
static plat_proc *g_proc;
static plat_mutex *g_lock;
static char *g_q[Q_CAP];
static int g_qh, g_qt;

static plat_atomic_t g_proto;
int core_proto(void) { return (int)g_proto; }
void core_set_proto(int p) { plat_atomic_set(&g_proto, p); }
core_status_t core_state(void) { return (core_status_t)g_state; }
const char *core_error(void) { return g_error; }

static void fail(const char *msg) {
    snprintf(g_error, sizeof g_error, "%s", msg);
    plat_atomic_set(&g_state, CORE_FAILED);
}

static void push_line(const char *line, size_t n) {
    char *c = malloc(n + 1);
    if (!c) return;
    memcpy(c, line, n); c[n] = 0;
    plat_mutex_lock(g_lock);
    int next = (g_qt + 1) % Q_CAP;
    if (next == g_qh) { free(g_q[g_qh]); g_q[g_qh] = NULL; g_qh = (g_qh + 1) % Q_CAP; }   /* fila cheia: descarta o mais antigo */
    g_q[g_qt] = c; g_qt = next;
    plat_mutex_unlock(g_lock);
}

bool core_next_event(char *out, size_t cap) {
    if (!g_lock) return false;
    bool ok = false;
    plat_mutex_lock(g_lock);
    if (g_qh != g_qt) {
        char *c = g_q[g_qh]; g_q[g_qh] = NULL; g_qh = (g_qh + 1) % Q_CAP;
        snprintf(out, cap, "%s", c); free(c); ok = true;
    }
    plat_mutex_unlock(g_lock);
    return ok;
}

bool core_send(const char *json_line) {
    if (g_state != CORE_READY || g_sock == PLAT_BAD_SOCK) return false;
    size_t n = strlen(json_line);
    char *buf = malloc(n + 2);
    if (!buf) return false;
    memcpy(buf, json_line, n); buf[n] = '\n';
    plat_mutex_lock(g_lock);
    bool ok = plat_sock_send(g_sock, buf, (int)n + 1) == (int)n + 1;
    plat_mutex_unlock(g_lock);
    free(buf);
    return ok;
}

static void start_thread(void *unused) {
    (void)unused;
    if (!plat_net_init()) { fail("Rede indisponível."); return; }
    unsigned char rnd[32]; char token[65];
    if (!plat_random(rnd, sizeof rnd)) { fail("Sem fonte de aleatoriedade."); return; }
    for (int i = 0; i < 32; i++) snprintf(token + i * 2, 3, "%02x", rnd[i]);

    char dir[PLAT_PATH_MAX], exe[PLAT_PATH_MAX + 32];
    plat_exe_dir(dir, sizeof dir);
    const char *over = getenv("BRIKS_CORE_EXE");
    if (over && over[0]) snprintf(exe, sizeof exe, "%s", over);
    else snprintf(exe, sizeof exe, "%s" PLAT_SEP CORE_EXE_NAME, dir);
    if (!plat_file_exists(exe)) { fail(CORE_EXE_NAME " não encontrado ao lado do executável."); return; }

    plat_kill_orphans(exe, CORE_EXE_NAME);
    /* segunda trava contra core órfão (além do Job Object, que falha se a UI já roda dentro de um job sem aninhamento):
       o core vigia este processo e sai quando ele morre, por qualquer motivo */
    char tokenv[96], pidv[48];
    snprintf(tokenv, sizeof tokenv, "BRIKS_CORE_TOKEN=%s", token);   /* o token não fica no ambiente da UI */
    snprintf(pidv, sizeof pidv, "BRIKS_PARENT_PID=%lu", plat_pid());
    const char *argv[] = { "serve-ipc", NULL }, *env[] = { tokenv, pidv, NULL };
    plat_spawn_t sp = { exe, argv, dir, env };
    g_proc = plat_spawn(&sp);
    if (!g_proc) { fail("Não foi possível iniciar o serviço de chamadas."); return; }

    char buf[2048]; size_t len = 0; int port = 0;
    const unsigned long t0 = plat_tick_ms();
    while (plat_tick_ms() - t0 < 20000 && !port) {
        int got = plat_proc_read(g_proc, buf + len, sizeof buf - 1 - len, 30);
        if (got < 0) break;
        if (!got) continue;
        len += (size_t)got; buf[len] = 0;
        char *r = strstr(buf, "BRIKS_CORE_READY");
        char *p = r ? strstr(r, "\"port\":") : NULL;
        if (p && strchr(p, '}')) port = atoi(p + 7);
        if (len >= sizeof buf - 1) break;
    }
    plat_proc_close_out(g_proc);
    if (port <= 0) { fail("O serviço de chamadas não respondeu a tempo."); return; }

    plat_sock s = plat_tcp_connect_loopback(port, true);
    if (s == PLAT_BAD_SOCK) { fail("Não foi possível conectar ao serviço de chamadas."); return; }
    char hello[160]; snprintf(hello, sizeof hello, "{\"cmd\":\"hello\",\"token\":\"%s\"}\n", token);
    if (plat_sock_send(s, hello, (int)strlen(hello)) <= 0) { fail("Falha ao conectar ao serviço de chamadas."); plat_sock_close(s); return; }
    g_sock = s;
    plat_atomic_set(&g_state, CORE_READY);

    /* leitura: acumula e entrega linha a linha */
    char *acc = malloc(LINE_MAX_BYTES); size_t alen = 0;
    char tmp[4096];
    while (acc) {
        int n = plat_sock_recv(s, tmp, sizeof tmp);
        if (n <= 0) break;
        for (int i = 0; i < n; i++) {
            if (tmp[i] == '\n') { if (alen) push_line(acc, alen); alen = 0; }
            else if (alen < LINE_MAX_BYTES - 1) acc[alen++] = tmp[i];
        }
    }
    free(acc);
    if (g_state == CORE_READY) { push_line("{\"ev\":\"core.closed\"}", 20); fail("O serviço de chamadas encerrou."); }
}

void core_start(void) {
    if (g_state != CORE_STOPPED) return;
    if (!g_lock) g_lock = plat_mutex_create();
    plat_atomic_set(&g_state, CORE_STARTING);
    plat_thread *t = g_lock ? plat_thread_start(start_thread, NULL) : NULL;
    if (t) plat_thread_detach(t); else fail("Falha ao criar a thread do core.");
}

/* 1.4.1 (item 20): encerramento do core sem sobra. Fecha o socket (o core sai sozinho), espera ~1 s e então MATA à força o core e qualquer filho dele
 * (Windows: Job Object, e, se o Job não pegou, taskkill /F /T só deste PID; Linux: grupo de processos). Rede de segurança além disto:
 * KILL_ON_JOB_CLOSE (app morto no Gerenciador de Tarefas ou por crash) e BRIKS_PARENT_PID (o próprio core vigia o pai). Nunca mexe em processo de
 * outra instalação: só no PID/Job que o app iniciou. */
void core_stop(void) {
    if (g_sock != PLAT_BAD_SOCK) { plat_sock_close(g_sock); g_sock = PLAT_BAD_SOCK; }
    if (g_proc) { plat_proc_stop(g_proc, 1000, true); plat_proc_free(g_proc); g_proc = NULL; }
    plat_atomic_set(&g_state, CORE_STOPPED);
}
