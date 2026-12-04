/* plat.h em Linux/POSIX: fork/exec com pipes, sockets BSD (HTTP simples só para o backend local, sem libcurl), getrandom, XDG.
 * Não foi executado em Linux nesta máquina (sem WSL): compilado só por compilação cruzada (scripts/linux-check.ps1 -Ui). */
#define _GNU_SOURCE
#include "plat.h"
#include <arpa/inet.h>
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/random.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

extern char **environ;

/* ---- tempo, processo, aleatório ---- */
void plat_atomic_set(plat_atomic_t *p, long v) { __atomic_store_n(p, v, __ATOMIC_SEQ_CST); }
unsigned long plat_tick_ms(void) {
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    return (unsigned long)(ts.tv_sec * 1000UL + (unsigned long)ts.tv_nsec / 1000000UL);
}
void plat_sleep_ms(unsigned ms) { struct timespec ts = { ms / 1000, (long)(ms % 1000) * 1000000L }; while (nanosleep(&ts, &ts) == -1 && errno == EINTR) {} }
unsigned long plat_pid(void) { return (unsigned long)getpid(); }
bool plat_random(void *buf, size_t n) {
    unsigned char *p = buf;
    while (n) {
        ssize_t r = getrandom(p, n, 0);
        if (r < 0) { if (errno == EINTR) continue; return false; }
        p += r; n -= (size_t)r;
    }
    return true;
}
char *plat_strdup(const char *s) { return strdup(s); }

/* ---- threads e mutex ---- */
struct plat_thread { pthread_t t; };
struct tramp_arg { void (*fn)(void *); void *arg; };
static void *thread_tramp(void *p) { struct tramp_arg ta = *(struct tramp_arg *)p; free(p); ta.fn(ta.arg); return NULL; }

plat_thread *plat_thread_start(void (*fn)(void *), void *arg) {
    struct plat_thread *t = calloc(1, sizeof *t);
    struct tramp_arg *ta = malloc(sizeof *ta);
    if (!t || !ta) { free(t); free(ta); return NULL; }
    ta->fn = fn; ta->arg = arg;
    if (pthread_create(&t->t, NULL, thread_tramp, ta) != 0) { free(t); free(ta); return NULL; }
    return t;
}
void plat_thread_join(plat_thread *t, unsigned timeout_ms) {
    if (!t) return;
    struct timespec dl; clock_gettime(CLOCK_REALTIME, &dl);
    dl.tv_sec += timeout_ms / 1000; dl.tv_nsec += (long)(timeout_ms % 1000) * 1000000L;
    if (dl.tv_nsec >= 1000000000L) { dl.tv_sec++; dl.tv_nsec -= 1000000000L; }
    if (pthread_timedjoin_np(t->t, NULL, &dl) != 0) pthread_detach(t->t);
    free(t);
}
void plat_thread_detach(plat_thread *t) { if (!t) return; pthread_detach(t->t); free(t); }

struct plat_mutex { pthread_mutex_t m; };
plat_mutex *plat_mutex_create(void) {
    plat_mutex *m = malloc(sizeof *m);
    if (m) pthread_mutex_init(&m->m, NULL);
    return m;
}
void plat_mutex_lock(plat_mutex *m) { pthread_mutex_lock(&m->m); }
void plat_mutex_unlock(plat_mutex *m) { pthread_mutex_unlock(&m->m); }

/* ---- pastas e arquivos ---- */
bool plat_exe_dir(char *out, size_t cap) {
    ssize_t n = readlink("/proc/self/exe", out, cap - 1);
    if (n <= 0) { if (cap) out[0] = 0; return false; }
    out[n] = 0;
    char *slash = strrchr(out, '/'); if (slash) *slash = 0;
    return true;
}
bool plat_file_exists(const char *path) { return access(path, F_OK) == 0; }
void plat_mkdir(const char *path) { mkdir(path, 0700); }

static bool xdg_dir(const char *env, const char *home_rel, char *out, size_t cap) {
    const char *x = getenv(env), *h = getenv("HOME");
    if (x && x[0] == '/') { snprintf(out, cap, "%s/Briks-CUI", x); return true; }
    if (h && h[0]) { snprintf(out, cap, "%s/%s/Briks-CUI", h, home_rel); return true; }
    snprintf(out, cap, "Briks-CUI");
    return false;
}
bool plat_data_dir(char *out, size_t cap) { return xdg_dir("XDG_DATA_HOME", ".local/share", out, cap); }
bool plat_local_dir(char *out, size_t cap) { return xdg_dir("XDG_DATA_HOME", ".local/share", out, cap); }   /* "roaming" e "local" são a mesma pasta (como em dirs.rs) */
bool plat_config_dir(char *out, size_t cap) { return xdg_dir("XDG_CONFIG_HOME", ".config", out, cap); }

static void mkdir_p(const char *path) {
    char b[PLAT_PATH_MAX]; snprintf(b, sizeof b, "%s", path);
    for (char *p = b + 1; *p; p++) if (*p == '/') { *p = 0; mkdir(b, 0700); *p = '/'; }
    mkdir(b, 0700);
}

bool plat_list_dir(const char *dir, bool (*cb)(const plat_dirent *e, void *ud), void *ud) {
    DIR *d = opendir(dir); if (!d) return false;
    struct dirent *de;
    while ((de = readdir(d))) {
        if (!strcmp(de->d_name, ".") || !strcmp(de->d_name, "..")) continue;
        char p[PLAT_PATH_MAX]; snprintf(p, sizeof p, "%s/%s", dir, de->d_name);
        struct stat st;
        if (lstat(p, &st) != 0) continue;
        plat_dirent e = { de->d_name, S_ISDIR(st.st_mode), S_ISLNK(st.st_mode), (unsigned long long)st.st_size };
        if (!cb(&e, ud)) break;
    }
    closedir(d);
    return true;
}
bool plat_remove_file(const char *path) { return unlink(path) == 0; }
bool plat_remove_dir(const char *path) { return rmdir(path) == 0; }

bool plat_path_inside(const char *dir, const char *path) {
    char a[PLAT_PATH_MAX], b[PLAT_PATH_MAX];
    if (!realpath(dir, a)) snprintf(a, sizeof a, "%s", dir);
    if (!realpath(path, b)) snprintf(b, sizeof b, "%s", path);
    size_t n = strlen(a); while (n > 1 && a[n - 1] == '/') a[--n] = 0;
    if (n < 2) return false;   /* nunca a raiz */
    if (strncmp(a, b, n) != 0 || b[n] != '/') return false;
    return !strstr(b + n, "..");
}

/* ---- configuração: <config>/config.ini, uma linha chave=valor ---- */
static bool kv_path(char *out, size_t cap) {
    char d[PLAT_PATH_MAX]; plat_config_dir(d, sizeof d);
    snprintf(out, cap, "%s/config.ini", d);
    return true;
}
bool plat_kv_get(const char *key, char *out, size_t cap) {
    if (!cap) return false;
    out[0] = 0;
    char path[PLAT_PATH_MAX + 16]; kv_path(path, sizeof path);
    FILE *f = fopen(path, "r"); if (!f) return false;
    char line[4096]; size_t kl = strlen(key); bool found = false;
    while (fgets(line, sizeof line, f)) {
        if (strncmp(line, key, kl) == 0 && line[kl] == '=') {
            size_t n = strcspn(line + kl + 1, "\r\n");
            snprintf(out, cap, "%.*s", (int)n, line + kl + 1); found = true;
        }
    }
    fclose(f);
    return found;
}
bool plat_kv_set(const char *key, const char *value) {
    char path[PLAT_PATH_MAX + 16], tmp[PLAT_PATH_MAX + 32]; kv_path(path, sizeof path);
    { char d[PLAT_PATH_MAX]; plat_config_dir(d, sizeof d); mkdir_p(d); }
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    FILE *o = fopen(tmp, "w"); if (!o) return false;
    FILE *f = fopen(path, "r");
    size_t kl = strlen(key);
    if (f) {
        char line[4096];
        while (fgets(line, sizeof line, f)) if (!(strncmp(line, key, kl) == 0 && line[kl] == '=')) fputs(line, o);
        fclose(f);
    }
    if (value) {
        fprintf(o, "%s=", key);
        for (const char *p = value; *p; p++) fputc(*p == '\n' || *p == '\r' ? ' ' : *p, o);
        fputc('\n', o);
    }
    bool ok = fclose(o) == 0;
    return ok && rename(tmp, path) == 0;
}

/* ---- processo filho ---- */
struct plat_proc { pid_t pid; int rd, in_wr; bool reaped; };

plat_proc *plat_spawn(const plat_spawn_t *sp) {
    int out[2], in[2];
    if (pipe2(out, O_CLOEXEC) != 0) return NULL;
    if (pipe2(in, O_CLOEXEC) != 0) { close(out[0]); close(out[1]); return NULL; }
    /* tudo que precisa de malloc fica antes do fork */
    size_t nargv = 2, nenv = 0, nover = 0;
    for (int i = 0; sp->argv && sp->argv[i]; i++) nargv++;
    for (int i = 0; sp->env && sp->env[i]; i++) nover++;
    for (char **e = environ; e && *e; e++) nenv++;
    char **argv = calloc(nargv, sizeof *argv), **envp = calloc(nenv + nover + 1, sizeof *envp);
    if (!argv || !envp) { free(argv); free(envp); close(out[0]); close(out[1]); close(in[0]); close(in[1]); return NULL; }
    argv[0] = (char *)sp->exe;
    for (int i = 0; sp->argv && sp->argv[i]; i++) argv[i + 1] = (char *)sp->argv[i];
    size_t k = 0;
    for (char **e = environ; e && *e; e++) {   /* ambiente atual menos o que o filho sobrescreve */
        bool over = false;
        for (int i = 0; sp->env && sp->env[i]; i++) { const char *eq = strchr(sp->env[i], '='); size_t nl = eq ? (size_t)(eq - sp->env[i]) : 0; if (nl && !strncmp(*e, sp->env[i], nl) && (*e)[nl] == '=') over = true; }
        if (!over) envp[k++] = *e;
    }
    for (int i = 0; sp->env && sp->env[i]; i++) envp[k++] = (char *)sp->env[i];
    plat_proc *p = calloc(1, sizeof *p);
    pid_t pid = p ? fork() : -1;
    if (pid == 0) {
        setpgid(0, 0);   /* grupo próprio: plat_proc_stop(tree) mata o filho e os netos */
        if (dup2(in[0], 0) < 0 || dup2(out[1], 1) < 0 || dup2(out[1], 2) < 0) _exit(127);
        if (sp->cwd && chdir(sp->cwd) != 0) _exit(127);
        execve(sp->exe, argv, envp);
        _exit(127);
    }
    free(argv); free(envp);
    close(out[1]); close(in[0]);
    if (pid < 0) { close(out[0]); close(in[1]); free(p); return NULL; }
    p->pid = pid; p->rd = out[0]; p->in_wr = in[1];
    return p;
}

int plat_proc_read(plat_proc *p, void *buf, size_t cap, unsigned timeout_ms) {
    if (p->rd < 0) return -1;
    struct pollfd pf = { p->rd, POLLIN, 0 };
    int r = poll(&pf, 1, (int)timeout_ms);
    if (r < 0) return errno == EINTR ? 0 : -1;
    if (r == 0) return 0;
    ssize_t n = read(p->rd, buf, cap);
    if (n < 0) return errno == EINTR || errno == EAGAIN ? 0 : -1;
    return n == 0 ? -1 : (int)n;
}
void plat_proc_close_out(plat_proc *p) { if (p && p->rd >= 0) { close(p->rd); p->rd = -1; } }
/* No Linux a garantia "morre com a UI" é o pipe de stdin (EOF quando a UI some) mais o BRIKS_PARENT_PID que o core/backend vigiam: sempre vale. */
bool plat_proc_in_job(const plat_proc *p) { return p != NULL; }

static bool reap(plat_proc *p, unsigned wait_ms) {
    if (p->reaped) return true;
    for (unsigned t = 0;; t += 10) {
        pid_t r = waitpid(p->pid, NULL, WNOHANG);
        if (r == p->pid || (r < 0 && errno == ECHILD)) { p->reaped = true; return true; }
        if (t >= wait_ms) return false;
        plat_sleep_ms(10);
    }
}
void plat_proc_stop(plat_proc *p, unsigned grace_ms, bool tree) {
    if (!p || !p->pid) return;
    if (reap(p, grace_ms)) return;
    if (tree) kill(-p->pid, SIGKILL);
    kill(p->pid, SIGKILL);
    reap(p, 1500);
}
void plat_proc_free(plat_proc *p) {
    if (!p) return;
    if (p->rd >= 0) close(p->rd);
    if (p->in_wr >= 0) close(p->in_wr);
    if (!p->reaped) { kill(-p->pid, SIGKILL); kill(p->pid, SIGKILL); reap(p, 1000); }   /* leva junto qualquer neto que sobrou */
    free(p);
}

/* Órfão = processo cujo executável é `exe` e cujo pai é o init (1) ou já não existe. Pai "subreaper" (systemd --user) não é detectado: nesse
 * caso vale o BRIKS_PARENT_PID, que o próprio core vigia. */
void plat_kill_orphans(const char *exe, const char *image_name) {
    (void)image_name;
    DIR *d = opendir("/proc"); if (!d) return;
    struct dirent *de;
    while ((de = readdir(d))) {
        char *end; long pid = strtol(de->d_name, &end, 10);
        if (*end || pid <= 1 || pid == (long)getpid()) continue;
        char p[64], link[PLAT_PATH_MAX];
        snprintf(p, sizeof p, "/proc/%ld/exe", pid);
        ssize_t n = readlink(p, link, sizeof link - 1); if (n <= 0) continue;
        link[n] = 0;
        if (strcmp(link, exe) != 0) continue;
        snprintf(p, sizeof p, "/proc/%ld/stat", pid);
        FILE *f = fopen(p, "r"); if (!f) continue;
        char st[1024]; size_t m = fread(st, 1, sizeof st - 1, f); fclose(f); st[m] = 0;
        char *rp = strrchr(st, ')'); long ppid = -1;
        if (rp) sscanf(rp + 1, " %*c %ld", &ppid);
        if (ppid < 0) continue;
        if (ppid == 1 || (kill((pid_t)ppid, 0) != 0 && errno == ESRCH)) kill((pid_t)pid, SIGKILL);
    }
    closedir(d);
}

/* ---- TCP local ---- */
bool plat_net_init(void) { return true; }

plat_sock plat_tcp_connect_loopback(int port, bool nodelay) {
    int s = socket(AF_INET, SOCK_STREAM, 0);
    if (s < 0) return PLAT_BAD_SOCK;
    struct sockaddr_in addr = { 0 };
    addr.sin_family = AF_INET; addr.sin_port = htons((uint16_t)port); inet_pton(AF_INET, "127.0.0.1", &addr.sin_addr);
    if (connect(s, (struct sockaddr *)&addr, sizeof addr) != 0) { close(s); return PLAT_BAD_SOCK; }
    if (nodelay) { int one = 1; setsockopt(s, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one); }
    return (plat_sock)s;
}
int plat_sock_send(plat_sock s, const void *buf, int n) { return (int)send((int)s, buf, (size_t)n, MSG_NOSIGNAL); }
int plat_sock_recv(plat_sock s, void *buf, int cap) { return (int)recv((int)s, buf, (size_t)cap, 0); }
void plat_sock_close(plat_sock s) { shutdown((int)s, SHUT_RDWR); close((int)s); }   /* shutdown acorda o recv() de outra thread */

/* ---- HTTP/1.1 simples (Connection: close) ---- */
static bool send_all(int s, const char *b, size_t n) {
    while (n) { ssize_t w = send(s, b, n, MSG_NOSIGNAL); if (w <= 0) { if (w < 0 && errno == EINTR) continue; return false; } b += w; n -= (size_t)w; }
    return true;
}

/* decodifica Transfer-Encoding: chunked in-place; devolve o novo tamanho */
static size_t dechunk(char *b, size_t n) {
    size_t r = 0, w = 0;
    while (r < n) {
        char *e; unsigned long sz = strtoul(b + r, &e, 16);
        char *nl = memchr(e, '\n', n - (size_t)(e - b)); if (!nl) break;
        r = (size_t)(nl - b) + 1;
        if (sz == 0 || r + sz > n) { if (sz && r < n) { memmove(b + w, b + r, n - r); w += n - r; } break; }
        memmove(b + w, b + r, sz); w += sz; r += sz;
        if (r < n && b[r] == '\r') r++;
        if (r < n && b[r] == '\n') r++;
    }
    return w;
}

bool plat_http_request(const char *host, int port, const char *method, const char *path, const char *headers,
                       const char *body, int *status, char **out_body) {
    *status = 0; *out_body = NULL;
    bool got_resp = false;
    char portstr[16]; snprintf(portstr, sizeof portstr, "%d", port);
    struct addrinfo hints = { 0 }, *ai = NULL;
    hints.ai_family = AF_UNSPEC; hints.ai_socktype = SOCK_STREAM;
    int s = -1;
    if (getaddrinfo(host, portstr, &hints, &ai) == 0) {
        for (struct addrinfo *a = ai; a && s < 0; a = a->ai_next) {
            int fd = socket(a->ai_family, a->ai_socktype, a->ai_protocol);
            if (fd < 0) continue;
            struct timeval tv = { 3, 0 };
            setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);   /* também limita o connect */
            if (connect(fd, a->ai_addr, a->ai_addrlen) == 0) { tv.tv_sec = 15; setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv); s = fd; } else close(fd);
        }
        freeaddrinfo(ai);
    }
    size_t blen = body ? strlen(body) : 0;
    if (s >= 0) {
        size_t hl = strlen(path) + strlen(method) + strlen(host) + (headers ? strlen(headers) : 0) + 128;
        char *req = malloc(hl + blen);
        if (req) {
            int n = snprintf(req, hl, "%s %s HTTP/1.1\r\nHost: %s:%d\r\nConnection: close\r\nContent-Length: %zu\r\n%s\r\n", method, path, host, port, blen, headers ? headers : "");
            if (blen) { memcpy(req + n, body, blen); }
            if (send_all(s, req, (size_t)n + blen)) {
                size_t cap = 8192, len = 0, limit = 8u * 1024 * 1024 + 8192;
                char *buf = malloc(cap);
                while (buf) {
                    if (len + 4096 + 1 > cap) { if (cap > limit) break; cap *= 2; char *nb = realloc(buf, cap); if (!nb) { free(buf); buf = NULL; break; } buf = nb; }
                    ssize_t r = recv(s, buf + len, cap - len - 1, 0);
                    if (r < 0 && errno == EINTR) continue;
                    if (r <= 0) break;
                    len += (size_t)r;
                    if (len > limit) break;
                }
                if (buf) {
                    buf[len] = 0;
                    char *he = strstr(buf, "\r\n\r\n");
                    if (he && !strncmp(buf, "HTTP/", 5)) {
                        char *sp = strchr(buf, ' ');
                        *status = sp ? atoi(sp + 1) : 0; got_resp = *status > 0;
                        *he = 0;   /* termina os cabeçalhos para procurar o chunked */
                        bool chunked = false;
                        for (char *h = buf; *h; h++) if ((h == buf || h[-1] == '\n') && !strncasecmp(h, "Transfer-Encoding:", 18) && strcasestr(h, "chunked")) { chunked = true; break; }
                        size_t off = (size_t)(he - buf) + 4, blen2 = len - off;
                        memmove(buf, buf + off, blen2 + 1);
                        if (chunked) { blen2 = dechunk(buf, blen2); buf[blen2] = 0; }
                        else if (blen2 > 8u * 1024 * 1024) { blen2 = 8u * 1024 * 1024; buf[blen2] = 0; }
                        *out_body = buf; buf = NULL;
                    }
                    free(buf);
                }
            }
            free(req);
        }
        close(s);
    }
    if (!*out_body) *out_body = strdup("");
    return got_resp;
}

/* ---- som e notificação (programas do sistema; sem dependência de biblioteca) ---- */
/* executa argv desanexado (duplo fork: não deixa zumbi); devolve false se não conseguiu nem criar o processo */
static bool run_detached(char *const argv[]) {
    pid_t a = fork();
    if (a < 0) return false;
    if (a == 0) {
        if (fork() == 0) {
            int nul = open("/dev/null", O_RDWR); if (nul >= 0) { dup2(nul, 0); dup2(nul, 1); dup2(nul, 2); }
            setsid();
            execvp(argv[0], argv);
            _exit(127);
        }
        _exit(0);
    }
    waitpid(a, NULL, 0);
    return true;
}

bool plat_play_wav(const void *data, size_t len) {
    const char *dir = getenv("XDG_RUNTIME_DIR"); if (!dir || !dir[0]) dir = "/tmp";
    char f[PLAT_PATH_MAX]; snprintf(f, sizeof f, "%s/briks-snd-XXXXXX", dir);
    int fd = mkstemp(f); if (fd < 0) return false;
    const char *p = data; size_t left = len;
    while (left) { ssize_t w = write(fd, p, left); if (w <= 0) { if (w < 0 && errno == EINTR) continue; break; } p += w; left -= (size_t)w; }
    close(fd);
    if (left) { unlink(f); return false; }
    char *argv[] = { "sh", "-c", "paplay \"$1\" || pw-play \"$1\" || aplay -q \"$1\"; rm -f \"$1\"", "sh", f, NULL };
    return run_detached(argv);
}

bool plat_notify(const char *title, const char *text) {
    char *argv[] = { "notify-send", "-a", "Briks", (char *)title, (char *)text, NULL };
    return run_detached(argv);
}
