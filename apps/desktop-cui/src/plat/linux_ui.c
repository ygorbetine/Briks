/* Serviços da plataforma que precisam da UI (CUI): diálogo de arquivo, área de transferência, abrir URL. Só Linux. */
#ifndef _WIN32
#include "plat.h"
#include <cui/cui.h>
#include <cui/cui_app.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
#include <sys/wait.h>

bool plat_file_dialog(plat_dlg_kind kind, const char *title, const char *filter_name, const char *filter, const char *default_name, char *out, size_t cap) {
    cui_file_dialog_opts o = { .kind = kind == PLAT_DLG_SAVE ? CUI_FILE_SAVE : CUI_FILE_OPEN, .title = title, .filter_name = filter_name, .filter = filter, .default_name = default_name };
    if (cap) out[0] = 0;
    return cui_app_file_dialog(NULL, &o, out, cap) && out[0];
}

static void (*g_set)(void *, const char *);
static const char *(*g_get)(void *);
static void *g_user;
void plat_clipboard_bind(void (*set)(void *, const char *), const char *(*get)(void *), void *user) { g_set = set; g_get = get; g_user = user; }
bool plat_clipboard_set_text(const char *utf8) { if (!g_set || !utf8) return false; g_set(g_user, utf8); return true; }
bool plat_clipboard_get_text(char *out, size_t cap) {
    if (!cap) return false;
    out[0] = 0;
    if (!g_get) return false;
    const char *t = g_get(g_user);
    if (!t) return false;
    snprintf(out, cap, "%s", t);
    return true;
}
bool plat_open_url(const char *u) { return u && u[0] && cui_app_open_url(u); }
#endif

#ifndef _WIN32
#include "compat/windows.h"
/* ShellExecuteA: "explorer.exe /select,<arquivo>" abre a pasta do arquivo; "ms-settings:" não existe no Linux; o resto vai para o xdg-open. */
HINSTANCE ShellExecuteA(HWND h, const char *op, const char *file, const char *params, const char *dir, int show) {
    (void)h; (void)op; (void)dir; (void)show;
    if (!file || !file[0]) return (HINSTANCE)(intptr_t)2;
    if (strncmp(file, "ms-settings:", 12) == 0) return (HINSTANCE)(intptr_t)2;
    if (strcmp(file, "explorer.exe") == 0 && params && strncmp(params, "/select,", 8) == 0) {
        char path[4096]; snprintf(path, sizeof path, "%s", params + 8);
        size_t n = strlen(path); if (n && path[0] == '"') { memmove(path, path + 1, n); n--; } if (n && path[n - 1] == '"') path[--n] = 0;
        char *sl = strrchr(path, '/'); if (sl && sl != path) *sl = 0;
        return plat_open_url(path) ? (HINSTANCE)(intptr_t)33 : (HINSTANCE)(intptr_t)2;
    }
    return plat_open_url(file) ? (HINSTANCE)(intptr_t)33 : (HINSTANCE)(intptr_t)2;
}
/* Estado global de teclas: sem janela do sistema para consultar fora do foco, atalhos globais ficam desligados no Linux. */
short GetAsyncKeyState(int vk) { (void)vk; return 0; }
#endif

/* ---- arquivo mapeado (CreateFileA/CreateFileMappingA/MapViewOfFile -> open/mmap), só leitura ---- */
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
typedef struct { int kind; int fd; } shim_fh;   /* kind 1 = arquivo (dono do fd), 2 = mapeamento (usa o fd do arquivo) */
static struct { const void *p; size_t n; } g_maps[64];

HANDLE CreateFileA(const char *path, DWORD access, DWORD share, void *sa, DWORD disp, DWORD flags, HANDLE tmpl) {
    (void)access; (void)share; (void)sa; (void)disp; (void)flags; (void)tmpl;
    int fd = open(path, O_RDONLY | O_CLOEXEC); if (fd < 0) return INVALID_HANDLE_VALUE;
    shim_fh *h = (shim_fh *)malloc(sizeof *h); if (!h) { close(fd); return INVALID_HANDLE_VALUE; }
    h->kind = 1; h->fd = fd; return h;
}
HANDLE CreateFileMappingA(HANDLE file, void *sa, DWORD prot, DWORD hi, DWORD lo, const char *name) {
    (void)sa; (void)prot; (void)hi; (void)lo; (void)name;
    shim_fh *f = (shim_fh *)file; if (!f || f == (shim_fh *)INVALID_HANDLE_VALUE) return NULL;
    shim_fh *h = (shim_fh *)malloc(sizeof *h); if (!h) return NULL;
    h->kind = 2; h->fd = f->fd; return h;
}
void *MapViewOfFile(HANDLE map, DWORD access, DWORD ohi, DWORD olo, size_t n) {
    (void)access; (void)ohi; (void)olo;
    shim_fh *m = (shim_fh *)map; if (!m) return NULL;
    struct stat st; if (fstat(m->fd, &st) != 0) return NULL;
    size_t len = n ? n : (size_t)st.st_size; if (!len) return NULL;
    void *p = mmap(NULL, len, PROT_READ, MAP_SHARED, m->fd, 0); if (p == MAP_FAILED) return NULL;
    for (int i = 0; i < 64; i++) if (!g_maps[i].p) { g_maps[i].p = p; g_maps[i].n = len; return p; }
    munmap(p, len); return NULL;
}
BOOL UnmapViewOfFile(const void *p) {
    for (int i = 0; i < 64; i++) if (g_maps[i].p == p) { munmap((void *)p, g_maps[i].n); g_maps[i].p = NULL; return 1; }
    return 0;
}

/* ---- threads e eventos do Win32 (net_state.c, netdiag.c) ---- */
typedef struct { int kind; pthread_t th; bool done; LPTHREAD_START_ROUTINE fn; LPVOID arg; } shim_thr;     /* kind 3 */
typedef struct { int kind; pthread_mutex_t m; pthread_cond_t c; bool set, manual; } shim_evt;            /* kind 4 */
static void *thr_main(void *p) { shim_thr *t = (shim_thr *)p; t->fn(t->arg); t->done = true; return NULL; }
HANDLE CreateThread(void *sa, size_t stack, LPTHREAD_START_ROUTINE fn, LPVOID arg, DWORD flags, DWORD *id) {
    (void)sa; (void)stack; (void)flags; if (id) *id = 0;
    shim_thr *t = (shim_thr *)calloc(1, sizeof *t); if (!t) return NULL;
    t->kind = 3; t->fn = fn; t->arg = arg;
    if (pthread_create(&t->th, NULL, thr_main, t) != 0) { free(t); return NULL; }
    return t;
}
HANDLE CreateEventA(void *sa, BOOL manual, BOOL initial, const char *name) {
    (void)sa; (void)name;
    shim_evt *e = (shim_evt *)calloc(1, sizeof *e); if (!e) return NULL;
    e->kind = 4; e->manual = manual != 0; e->set = initial != 0; pthread_mutex_init(&e->m, NULL); pthread_cond_init(&e->c, NULL);
    return e;
}
BOOL SetEvent(HANDLE h) { shim_evt *e = (shim_evt *)h; if (!e || e->kind != 4) return 0; pthread_mutex_lock(&e->m); e->set = true; pthread_cond_broadcast(&e->c); pthread_mutex_unlock(&e->m); return 1; }
DWORD WaitForSingleObject(HANDLE h, DWORD ms) {
    int kind = h ? *(int *)h : 0;
    if (kind == 3) { shim_thr *t = (shim_thr *)h; if (ms == INFINITE) { pthread_join(t->th, NULL); t->done = true; return WAIT_OBJECT_0; }
        for (DWORD w = 0; w <= ms; w += 5) { if (t->done) { pthread_join(t->th, NULL); return WAIT_OBJECT_0; } Sleep(5); } return WAIT_TIMEOUT; }
    if (kind != 4) return WAIT_TIMEOUT;
    shim_evt *e = (shim_evt *)h; struct timespec at; clock_gettime(CLOCK_REALTIME, &at);
    at.tv_sec += ms / 1000; at.tv_nsec += (long)(ms % 1000) * 1000000L; if (at.tv_nsec >= 1000000000L) { at.tv_sec++; at.tv_nsec -= 1000000000L; }
    pthread_mutex_lock(&e->m); int r = 0;
    while (!e->set && r == 0) r = ms == INFINITE ? pthread_cond_wait(&e->c, &e->m) : pthread_cond_timedwait(&e->c, &e->m, &at);
    DWORD out = e->set ? WAIT_OBJECT_0 : WAIT_TIMEOUT; if (e->set && !e->manual) e->set = false;
    pthread_mutex_unlock(&e->m); return out;
}

BOOL CloseHandle(HANDLE h) {
    shim_fh *f = (shim_fh *)h; if (!f || f == (shim_fh *)INVALID_HANDLE_VALUE) return 0;
    if (f->kind == 3) { pthread_detach(((shim_thr *)h)->th); return 1; }   /* a thread segue; o bloco fica (pequeno) para ela marcar "done" */
    if (f->kind == 4) { shim_evt *e = (shim_evt *)h; pthread_mutex_destroy(&e->m); pthread_cond_destroy(&e->c); free(e); return 1; }
    if (f->kind == 1) close(f->fd);
    free(f); return 1;
}
