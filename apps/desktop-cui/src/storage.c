#include "storage.h"
#include "plat/plat.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int attach_forget_under(const char *dir);   /* attach.c */

void storage_dirs(char *data, char *hist, char *recv, size_t cap) {
    char ad[PLAT_PATH_MAX], la[PLAT_PATH_MAX];   /* já com a pasta Briks-CUI */
    plat_data_dir(ad, sizeof ad); plat_local_dir(la, sizeof la);
    const char *e;
    if ((e = getenv("BRIKS_CUI_DATA")) && e[0]) snprintf(data, cap, "%s", e); else snprintf(data, cap, "%s", ad);
    if ((e = getenv("BRIKS_HIST_DIR")) && e[0]) snprintf(hist, cap, "%s", e); else snprintf(hist, cap, "%s" PLAT_SEP "historico", la);
    if ((e = getenv("BRIKS_RECV_DIR")) && e[0]) snprintf(recv, cap, "%s", e); else snprintf(recv, cap, "%s" PLAT_SEP "recebidos", la);
}

typedef struct { const char *dir; int depth; const char *only_prefix; unsigned long long total; } size_ctx;
static unsigned long long dir_size(const char *dir, int depth, const char *only_prefix);
static bool size_cb(const plat_dirent *e, void *ud) {
    size_ctx *c = ud;
    if (e->is_link) return true;   /* nunca segue atalhos/junções */
    if (e->is_dir) { if (c->depth < 6 && !c->only_prefix) { char sub[PLAT_PATH_MAX]; snprintf(sub, sizeof sub, "%s" PLAT_SEP "%s", c->dir, e->name); c->total += dir_size(sub, c->depth + 1, NULL); } }
    else if (!c->only_prefix || !strncmp(e->name, c->only_prefix, strlen(c->only_prefix))) c->total += e->size;
    return true;
}
static unsigned long long dir_size(const char *dir, int depth, const char *only_prefix) {
    size_ctx c = { dir, depth, only_prefix, 0 };
    plat_list_dir(dir, size_cb, &c);
    return c.total;
}

void storage_measure(store_sizes_t *o) {
    char d[PLAT_PATH_MAX], h[PLAT_PATH_MAX], r[PLAT_PATH_MAX]; storage_dirs(d, h, r, PLAT_PATH_MAX);
    memset(o, 0, sizeof *o);
    o->msgs = dir_size(d, 0, "risk.sqlite3");
    const unsigned long long all = dir_size(d, 0, NULL);
    o->other = all > o->msgs ? all - o->msgs : 0;
    o->hist = dir_size(h, 0, NULL); o->files = dir_size(r, 0, NULL);
    o->total = o->msgs + o->other + o->hist + o->files;
}

void storage_fmt(unsigned long long b, char *o, size_t cap) {
    if (b < 1024) snprintf(o, cap, "%llu B", b); else if (b < 1048576) snprintf(o, cap, "%.1f KB", b / 1024.0);
    else if (b < 1073741824ULL) snprintf(o, cap, "%.1f MB", b / 1048576.0); else snprintf(o, cap, "%.2f GB", b / 1073741824.0);
}

bool storage_inside(const char *dir, const char *path) { return plat_path_inside(dir, path); }

typedef struct { const char *dir; int depth; unsigned long long *freed; int n; } wipe_ctx;
static int wipe(const char *dir, int depth, unsigned long long *freed);
static bool wipe_cb(const plat_dirent *e, void *ud) {
    wipe_ctx *c = ud;
    char p[PLAT_PATH_MAX]; snprintf(p, sizeof p, "%s" PLAT_SEP "%s", c->dir, e->name);
    if (e->is_link) return true;
    if (e->is_dir) { if (c->depth < 6) { c->n += wipe(p, c->depth + 1, c->freed); plat_remove_dir(p); } }
    else if (plat_remove_file(p)) { c->n++; if (c->freed) *c->freed += e->size; }
    return true;
}
/* apaga os arquivos e subpastas de `dir` (mantém a própria pasta) */
static int wipe(const char *dir, int depth, unsigned long long *freed) {
    wipe_ctx c = { dir, depth, freed, 0 };
    plat_list_dir(dir, wipe_cb, &c);
    return c.n;
}

int storage_clear_attachments(unsigned long long *freed) {
    char d[PLAT_PATH_MAX], h[PLAT_PATH_MAX], r[PLAT_PATH_MAX]; storage_dirs(d, h, r, PLAT_PATH_MAX);
    if (freed) *freed = 0;
    int n = 0;
    if (strlen(r) > 8) n = wipe(r, 0, freed);
    attach_forget_under(r);
    return n;
}

int storage_clear_history_files(unsigned long long *freed) {
    char d[PLAT_PATH_MAX], h[PLAT_PATH_MAX], r[PLAT_PATH_MAX]; storage_dirs(d, h, r, PLAT_PATH_MAX);
    if (freed) *freed = 0;
    return strlen(h) > 8 ? wipe(h, 0, freed) : 0;
}
