/* Camada de plataforma do Briks (UI C). Interface mínima, implementada em plat_win32.c (Windows) e plat_posix.c (Linux/POSIX).
 * Regra: o resto do app não inclui windows.h para o que está aqui; chama plat_*. Ver docs/PORT-LINUX.md (seção 2). */
#ifndef BRIKS_PLAT_H
#define BRIKS_PLAT_H
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef _WIN32
#define PLAT_SEP "\\"
#define PLAT_PATH_MAX 260
#else
#define PLAT_SEP "/"
#define PLAT_PATH_MAX 4096
#endif

/* ---- tempo, processo, aleatório ---- */
typedef volatile long plat_atomic_t;                 /* ler direto; escrever com plat_atomic_set */
void plat_atomic_set(plat_atomic_t *p, long v);
unsigned long plat_tick_ms(void);                    /* monotônico, só para prazos */
void plat_sleep_ms(unsigned ms);
unsigned long plat_pid(void);
bool plat_random(void *buf, size_t n);               /* aleatório criptográfico */
char *plat_strdup(const char *s);

/* ---- threads e exclusão mútua ---- */
typedef struct plat_thread plat_thread;
typedef struct plat_mutex plat_mutex;
plat_thread *plat_thread_start(void (*fn)(void *), void *arg);   /* NULL se falhar */
void plat_thread_join(plat_thread *t, unsigned timeout_ms);       /* espera (até o prazo) e libera o handle */
void plat_thread_detach(plat_thread *t);
plat_mutex *plat_mutex_create(void);
void plat_mutex_lock(plat_mutex *m);
void plat_mutex_unlock(plat_mutex *m);

/* ---- pastas e arquivos ---- */
bool plat_exe_dir(char *out, size_t cap);                         /* pasta do executável, sem barra final */
bool plat_file_exists(const char *path);
void plat_mkdir(const char *path);                                /* um nível; ignora se já existe */
/* Raízes de dados do app, já com o "Briks-CUI": Windows %APPDATA%\Briks-CUI e %LOCALAPPDATA%\Briks-CUI; Linux $XDG_DATA_HOME/Briks-CUI
 * (config: $XDG_CONFIG_HOME/Briks-CUI). Mesma regra de briks-core/src/dirs.rs. Com a base indisponível, devolve false e um caminho relativo à raiz. */
bool plat_data_dir(char *out, size_t cap);
bool plat_local_dir(char *out, size_t cap);
bool plat_config_dir(char *out, size_t cap);
/* percorre `dir` (sem recursão; "." e ".." não são entregues). cb devolve false para parar. */
typedef struct { const char *name; bool is_dir; bool is_link; unsigned long long size; } plat_dirent;
bool plat_list_dir(const char *dir, bool (*cb)(const plat_dirent *e, void *ud), void *ud);   /* false se não abriu a pasta */
bool plat_remove_file(const char *path);
bool plat_remove_dir(const char *path);                           /* só pasta vazia */
bool plat_path_inside(const char *dir, const char *path);         /* path está dentro de dir (nunca raiz, nunca ".."); Windows ignora maiúsculas */

/* ---- configuração chave-valor do usuário (Windows: HKCU\Software\Briks-CUI; Linux: <config>/config.ini) ---- */
bool plat_kv_get(const char *key, char *out, size_t cap);
bool plat_kv_set(const char *key, const char *value);              /* value NULL apaga a chave */

/* ---- processo filho com pipes ---- */
typedef struct plat_proc plat_proc;
typedef struct {
    const char *exe;
    const char *const *argv;   /* argumentos depois do exe, terminado em NULL (pode ser NULL) */
    const char *cwd;           /* pode ser NULL */
    const char *const *env;    /* "NOME=valor", terminado em NULL: valem só para o filho (o ambiente da UI é restaurado) */
} plat_spawn_t;
/* stdout+stderr do filho viram um pipe de leitura; o stdin é um pipe que fica aberto até plat_proc_free (o filho sai quando fecha).
 * O filho morre junto com a UI (Windows: Job Object KILL_ON_JOB_CLOSE; Linux: o stdin fecha com a UI e o core/backend vigiam BRIKS_PARENT_PID,
 * que o chamador passa em env; PR_SET_PDEATHSIG não serve porque vale por thread e as threads de partida terminam). */
plat_proc *plat_spawn(const plat_spawn_t *sp);
int plat_proc_read(plat_proc *p, void *buf, size_t cap, unsigned timeout_ms);   /* >0 bytes; 0 = nada ainda (prazo); -1 = fim/erro */
void plat_proc_close_out(plat_proc *p);                                          /* fecha a leitura (o filho pode seguir) */
bool plat_proc_in_job(const plat_proc *p);                                       /* a garantia "morre com a UI" pegou (Windows: Job; Linux: sempre) */
/* espera `grace_ms` o filho sair; se não saiu, mata (tree: ele e os netos) e espera mais um pouco. */
void plat_proc_stop(plat_proc *p, unsigned grace_ms, bool tree);
void plat_proc_free(plat_proc *p);                                               /* fecha tudo (leva junto qualquer neto que sobrou) */
/* encerra cores órfãos (executável == exe, processo pai já morto). image_name só filtra no Windows. */
void plat_kill_orphans(const char *exe, const char *image_name);

/* ---- TCP local (127.0.0.1) ---- */
typedef intptr_t plat_sock;
#define PLAT_BAD_SOCK ((plat_sock)-1)
bool plat_net_init(void);
plat_sock plat_tcp_connect_loopback(int port, bool nodelay);
int plat_sock_send(plat_sock s, const void *buf, int n);
int plat_sock_recv(plat_sock s, void *buf, int cap);
void plat_sock_close(plat_sock s);

/* ---- HTTP simples (sem proxy, sem TLS: só o backend local) ----
 * headers: "Nome: valor\r\n" repetido. *body sai sempre alocado (malloc; "" em falha); *status 0 em falha. Devolve true se houve resposta. */
bool plat_http_request(const char *host, int port, const char *method, const char *path, const char *headers,
                       const char *body, int *status, char **out_body);

/* ---- serviços que dependem da janela/UI (Linux: plat/linux_ui.c, via CUI; Windows: o código Win32 fica nos próprios arquivos) ---- */
typedef enum { PLAT_DLG_OPEN = 0, PLAT_DLG_SAVE = 1 } plat_dlg_kind;
/* diálogo nativo de arquivo (zenity/kdialog). filter: extensões separadas por ';' ("png;jpg"). true = escolheu, caminho UTF-8 em out. */
bool plat_file_dialog(plat_dlg_kind kind, const char *title, const char *filter_name, const char *filter, const char *default_name, char *out, size_t cap);
/* área de transferência (texto UTF-8). plat_clipboard_bind liga ao CUI depois de criar a janela. */
void plat_clipboard_bind(void (*set)(void *user, const char *utf8), const char *(*get)(void *user), void *user);
bool plat_clipboard_set_text(const char *utf8);
bool plat_clipboard_get_text(char *out, size_t cap);
bool plat_open_url(const char *url_or_path);                      /* navegador/gerenciador padrão (xdg-open) */

/* ---- som e notificação ---- */
bool plat_play_wav(const void *data, size_t len);                 /* assíncrono, na memória */
bool plat_notify(const char *title, const char *text);            /* notificação do sistema; false se indisponível */

#endif
