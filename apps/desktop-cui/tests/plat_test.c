/* Camada de plataforma (src/plat): aleatório, pastas, config, threads, processo filho com pipes. Sem janela, sem rede. Vale no Windows e no Linux. */
#include "../src/plat/plat.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int fails;
#define OK(c, name) do { if (!(c)) { fails++; printf("FALHOU: %s\n", name); } else printf("ok: %s\n", name); } while (0)

static int g_counter;
static plat_mutex *g_mx;
static void bump(void *arg) { (void)arg; for (int i = 0; i < 1000; i++) { plat_mutex_lock(g_mx); g_counter++; plat_mutex_unlock(g_mx); } }

typedef struct { int files, dirs; } cnt_t;
static bool count_cb(const plat_dirent *e, void *ud) { cnt_t *c = ud; if (e->is_dir) c->dirs++; else c->files++; return true; }

static void write_file(const char *p, const char *txt) { FILE *f = fopen(p, "wb"); if (f) { fputs(txt, f); fclose(f); } }

int main(int argc, char **argv) {
    if (argc > 1 && !strcmp(argv[1], "--child")) {   /* filho: anuncia e fica vivo até o pai matar */
        printf("BRIKS_TEST_READY {\"port\":1234}\n"); fflush(stdout);
        plat_sleep_ms(30000);
        return 0;
    }
    unsigned char a[16] = { 0 }, b[16] = { 0 };
    OK(plat_random(a, sizeof a) && plat_random(b, sizeof b) && memcmp(a, b, sizeof a) != 0, "aleatorio: duas leituras diferem");
    OK(plat_pid() != 0, "pid");
    { unsigned long t0 = plat_tick_ms(); plat_sleep_ms(30); OK(plat_tick_ms() - t0 >= 20, "tick e sleep"); }

    g_mx = plat_mutex_create();
    plat_thread *t[4];
    for (int i = 0; i < 4; i++) t[i] = plat_thread_start(bump, NULL);
    for (int i = 0; i < 4; i++) plat_thread_join(t[i], 5000);
    OK(g_counter == 4000, "threads + mutex");

    char dir[PLAT_PATH_MAX], d1[PLAT_PATH_MAX], d2[PLAT_PATH_MAX], f1[PLAT_PATH_MAX], f2[PLAT_PATH_MAX];
    const char *tmp = getenv("TEMP"); if (!tmp) tmp = getenv("TMPDIR"); if (!tmp) tmp = "/tmp";
    snprintf(dir, sizeof dir, "%s" PLAT_SEP "briks-plat-test-%lu", tmp, plat_pid());
    plat_mkdir(dir);
    snprintf(d1, sizeof d1, "%s" PLAT_SEP "sub", dir); plat_mkdir(d1);
    snprintf(f1, sizeof f1, "%s" PLAT_SEP "a.txt", dir); write_file(f1, "12345");
    snprintf(f2, sizeof f2, "%s" PLAT_SEP "sub" PLAT_SEP "b.txt", dir); write_file(f2, "x");
    OK(plat_file_exists(f1) && plat_file_exists(d1), "mkdir e arquivo existem");
    cnt_t c = { 0, 0 };
    OK(plat_list_dir(dir, count_cb, &c) && c.files == 1 && c.dirs == 1, "list_dir: 1 arquivo e 1 pasta");
    OK(!plat_list_dir(f2 /* arquivo, nao pasta */, count_cb, &c), "list_dir em arquivo falha");
    snprintf(d2, sizeof d2, "%s" PLAT_SEP "sub" PLAT_SEP "b.txt", dir);
    OK(plat_path_inside(dir, d2), "path_inside: dentro");
    { char out[PLAT_PATH_MAX]; snprintf(out, sizeof out, "%s" PLAT_SEP ".." PLAT_SEP "x", dir);
      OK(!plat_path_inside(dir, out), "path_inside: .. nao conta");
      snprintf(out, sizeof out, "%s", dir); OK(!plat_path_inside(dir, out), "path_inside: a propria pasta nao conta"); }
    OK(plat_remove_file(f2) && plat_remove_dir(d1) && plat_remove_file(f1) && plat_remove_dir(dir) && !plat_file_exists(dir), "remove arquivo e pastas");

    { char dd[PLAT_PATH_MAX], ld[PLAT_PATH_MAX], cd[PLAT_PATH_MAX];
      plat_data_dir(dd, sizeof dd); plat_local_dir(ld, sizeof ld); plat_config_dir(cd, sizeof cd);
      OK(strstr(dd, "Briks-CUI") && strstr(ld, "Briks-CUI") && strstr(cd, "Briks-CUI"), "pastas de dados terminam em Briks-CUI"); }
    { char ex[PLAT_PATH_MAX]; OK(plat_exe_dir(ex, sizeof ex) && plat_file_exists(ex), "exe_dir"); }

    { char v[64]; const char *k = "plat_test_chave";
      OK(plat_kv_set(k, "valor 1") && plat_kv_get(k, v, sizeof v) && !strcmp(v, "valor 1"), "kv: grava e le");
      OK(plat_kv_set(k, "valor 2") && plat_kv_get(k, v, sizeof v) && !strcmp(v, "valor 2"), "kv: sobrescreve");
      OK(plat_kv_set(k, NULL) && !plat_kv_get(k, v, sizeof v), "kv: apaga"); }

    /* processo filho: este mesmo executável com --child */
    { const char *ca[] = { "--child", NULL }; const char *env[] = { "BRIKS_TEST_VAR=1", NULL };
      plat_spawn_t sp = { argv[0], ca, NULL, env };
      plat_proc *p = plat_spawn(&sp);
      OK(p != NULL, "spawn");
      if (p) {
          char buf[256] = ""; size_t len = 0; unsigned long t0 = plat_tick_ms();
          while (plat_tick_ms() - t0 < 10000 && !strstr(buf, "READY")) {
              int n = plat_proc_read(p, buf + len, sizeof buf - 1 - len, 30);
              if (n < 0) break;
              if (n > 0) { len += (size_t)n; buf[len] = 0; }
          }
          OK(len && strstr(buf, "BRIKS_TEST_READY") && strstr(buf, "\"port\":1234"), "filho: le a linha de pronto pelo pipe");
          OK(plat_proc_in_job(p), "filho: garantia de morrer com a UI");
          t0 = plat_tick_ms(); plat_proc_stop(p, 100, true);
          OK(plat_tick_ms() - t0 < 5000, "filho: stop mata sem esperar os 30 s");
          plat_proc_free(p);
      } }
    { const char *bad[] = { NULL }; (void)bad; plat_spawn_t sp = { "/nao/existe/briks-xyz", NULL, NULL, NULL };
      plat_proc *p = plat_spawn(&sp);
      if (p) { char b2[16]; int n = plat_proc_read(p, b2, sizeof b2, 2000); OK(n < 0, "exe inexistente: o pipe fecha (Linux: exit 127)"); plat_proc_free(p); } else OK(true, "exe inexistente: spawn falha (Windows)"); }

    printf(fails ? "%d FALHA(S)\n" : "tudo certo\n", fails);
    return fails ? 1 : 0;
}
