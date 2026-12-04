/* plat.h no Windows. O código de processo/pipes (Job Object), WinHTTP, Winsock, pastas e varredura de pastas veio de core.c, backend.c e storage.c
 * sem mudar o comportamento; o resto (kv no registro, som, threads) é fino. */
#include "plat.h"
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <winhttp.h>
#include <bcrypt.h>
#include <process.h>
#include <shlobj.h>
#include <tlhelp32.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _MSC_VER
#pragma comment(lib, "ws2_32.lib")
#pragma comment(lib, "winhttp.lib")
#pragma comment(lib, "bcrypt.lib")
#pragma comment(lib, "shell32.lib")
#pragma comment(lib, "advapi32.lib")
#pragma comment(lib, "winmm.lib")
#endif

/* ---- tempo, processo, aleatório ---- */
void plat_atomic_set(plat_atomic_t *p, long v) { InterlockedExchange((volatile LONG *)p, (LONG)v); }
unsigned long plat_tick_ms(void) { return (unsigned long)GetTickCount(); }
void plat_sleep_ms(unsigned ms) { Sleep(ms); }
unsigned long plat_pid(void) { return (unsigned long)GetCurrentProcessId(); }
bool plat_random(void *buf, size_t n) { return BCryptGenRandom(NULL, buf, (ULONG)n, BCRYPT_USE_SYSTEM_PREFERRED_RNG) == 0; }
char *plat_strdup(const char *s) { return _strdup(s); }

/* ---- threads e mutex ---- */
struct plat_thread { HANDLE h; };
struct tramp_arg { void (*fn)(void *); void *arg; };
static unsigned __stdcall thread_tramp(void *p) { struct tramp_arg ta = *(struct tramp_arg *)p; free(p); ta.fn(ta.arg); return 0; }

plat_thread *plat_thread_start(void (*fn)(void *), void *arg) {
    struct plat_thread *t = calloc(1, sizeof *t);
    struct tramp_arg *ta = malloc(sizeof *ta);
    if (!t || !ta) { free(t); free(ta); return NULL; }
    ta->fn = fn; ta->arg = arg;
    t->h = (HANDLE)_beginthreadex(NULL, 0, thread_tramp, ta, 0, NULL);
    if (!t->h) { free(t); free(ta); return NULL; }
    return t;
}
void plat_thread_join(plat_thread *t, unsigned timeout_ms) {
    if (!t) return;
    WaitForSingleObject(t->h, timeout_ms);
    CloseHandle(t->h); free(t);
}
void plat_thread_detach(plat_thread *t) { if (!t) return; CloseHandle(t->h); free(t); }

struct plat_mutex { CRITICAL_SECTION cs; };
plat_mutex *plat_mutex_create(void) {
    plat_mutex *m = malloc(sizeof *m);
    if (m) InitializeCriticalSection(&m->cs);
    return m;
}
void plat_mutex_lock(plat_mutex *m) { EnterCriticalSection(&m->cs); }
void plat_mutex_unlock(plat_mutex *m) { LeaveCriticalSection(&m->cs); }

/* ---- pastas e arquivos ---- */
bool plat_exe_dir(char *out, size_t cap) {
    DWORD n = GetModuleFileNameA(NULL, out, (DWORD)cap);
    if (!n || n >= cap) { if (cap) out[0] = 0; return false; }
    char *slash = strrchr(out, '\\'); if (slash) *slash = 0;
    return true;
}
bool plat_file_exists(const char *path) { return GetFileAttributesA(path) != INVALID_FILE_ATTRIBUTES; }
void plat_mkdir(const char *path) { CreateDirectoryA(path, NULL); }

static bool known_dir(int csidl, char *out, size_t cap) {
    char b[MAX_PATH] = "";
    bool ok = SHGetFolderPathA(NULL, csidl, NULL, 0, b) == S_OK;
    snprintf(out, cap, "%s\\Briks-CUI", b);   /* base indisponível: "\Briks-CUI", como sempre foi */
    return ok;
}
bool plat_data_dir(char *out, size_t cap) { return known_dir(CSIDL_APPDATA, out, cap); }
bool plat_local_dir(char *out, size_t cap) { return known_dir(CSIDL_LOCAL_APPDATA, out, cap); }
bool plat_config_dir(char *out, size_t cap) { return known_dir(CSIDL_APPDATA, out, cap); }

bool plat_list_dir(const char *dir, bool (*cb)(const plat_dirent *e, void *ud), void *ud) {
    char pat[MAX_PATH]; snprintf(pat, sizeof pat, "%s\\*", dir);
    WIN32_FIND_DATAA fd; HANDLE h = FindFirstFileA(pat, &fd); if (h == INVALID_HANDLE_VALUE) return false;
    do {
        if (!strcmp(fd.cFileName, ".") || !strcmp(fd.cFileName, "..")) continue;
        plat_dirent e = { fd.cFileName, (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0, (fd.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0,
                          ((unsigned long long)fd.nFileSizeHigh << 32) | fd.nFileSizeLow };
        if (!cb(&e, ud)) break;
    } while (FindNextFileA(h, &fd));
    FindClose(h);
    return true;
}
bool plat_remove_file(const char *path) { SetFileAttributesA(path, FILE_ATTRIBUTE_NORMAL); return DeleteFileA(path) != 0; }
bool plat_remove_dir(const char *path) { return RemoveDirectoryA(path) != 0; }

bool plat_path_inside(const char *dir, const char *path) {
    char a[MAX_PATH], b[MAX_PATH];
    if (!GetFullPathNameA(dir, MAX_PATH, a, NULL) || !GetFullPathNameA(path, MAX_PATH, b, NULL)) return false;
    size_t n = strlen(a); while (n > 3 && (a[n - 1] == '\\' || a[n - 1] == '/')) a[--n] = 0;
    if (n < 4) return false;   /* nunca uma raiz de disco */
    if (_strnicmp(a, b, n) != 0 || b[n] != '\\') return false;
    return !strstr(b + n, "..");
}

/* ---- configuração (registro) ---- */
#define KV_KEY "Software\\Briks-CUI"
bool plat_kv_get(const char *key, char *out, size_t cap) {
    DWORD n = (DWORD)cap;
    if (!cap) return false;
    if (RegGetValueA(HKEY_CURRENT_USER, KV_KEY, key, RRF_RT_REG_SZ, NULL, out, &n) != ERROR_SUCCESS) { out[0] = 0; return false; }
    return true;
}
bool plat_kv_set(const char *key, const char *value) {
    HKEY k;
    if (!value) { if (RegOpenKeyExA(HKEY_CURRENT_USER, KV_KEY, 0, KEY_SET_VALUE, &k) != ERROR_SUCCESS) return true; LONG r = RegDeleteValueA(k, key); RegCloseKey(k); return r == ERROR_SUCCESS || r == ERROR_FILE_NOT_FOUND; }
    if (RegCreateKeyExA(HKEY_CURRENT_USER, KV_KEY, 0, NULL, 0, KEY_SET_VALUE, NULL, &k, NULL) != ERROR_SUCCESS) return false;
    bool ok = RegSetValueExA(k, key, 0, REG_SZ, (const BYTE *)value, (DWORD)strlen(value) + 1) == ERROR_SUCCESS;
    RegCloseKey(k);
    return ok;
}

/* ---- processo filho ---- */
struct plat_proc { HANDLE proc, job, rd, in_wr; bool in_job; };

plat_proc *plat_spawn(const plat_spawn_t *sp) {
    plat_proc *p = calloc(1, sizeof *p);
    if (!p) return NULL;
    SECURITY_ATTRIBUTES sa = { sizeof sa, NULL, TRUE };
    HANDLE wr = NULL, in_rd = NULL;
    if (!CreatePipe(&p->rd, &wr, &sa, 0)) { free(p); return NULL; }
    SetHandleInformation(p->rd, HANDLE_FLAG_INHERIT, 0);
    /* o filho sai quando o stdin fecha (vigia do pai): o pipe fica aberto enquanto vivermos */
    if (!CreatePipe(&in_rd, &p->in_wr, &sa, 0)) { CloseHandle(p->rd); CloseHandle(wr); free(p); return NULL; }
    SetHandleInformation(p->in_wr, HANDLE_FLAG_INHERIT, 0);

    /* linha de comando: "exe" arg1 arg2 ... (aspas só no exe, como antes) */
    char cmd[2 * MAX_PATH + 256];
    int n = snprintf(cmd, sizeof cmd, "\"%s\"", sp->exe);
    for (int i = 0; sp->argv && sp->argv[i] && n > 0 && (size_t)n < sizeof cmd; i++) n += snprintf(cmd + n, sizeof cmd - (size_t)n, " %s", sp->argv[i]);

    /* ambiente do filho: define no processo, cria, e restaura (o token não fica no ambiente da UI) */
    enum { MAXENV = 16 };
    char names[MAXENV][64], olds[MAXENV][1024]; bool had[MAXENV]; int ne = 0;
    for (int i = 0; sp->env && sp->env[i] && ne < MAXENV; i++, ne++) {
        const char *eq = strchr(sp->env[i], '=');
        size_t nl = eq ? (size_t)(eq - sp->env[i]) : 0;
        if (!nl || nl >= sizeof names[0]) { ne--; continue; }
        memcpy(names[ne], sp->env[i], nl); names[ne][nl] = 0;
        DWORD g = GetEnvironmentVariableA(names[ne], olds[ne], sizeof olds[ne]);
        had[ne] = g > 0 && g < sizeof olds[ne];
        SetEnvironmentVariableA(names[ne], eq + 1);
    }
    STARTUPINFOA si = { sizeof si };
    si.dwFlags = STARTF_USESTDHANDLES; si.hStdOutput = wr; si.hStdError = wr; si.hStdInput = in_rd;
    PROCESS_INFORMATION pi;
    BOOL created = CreateProcessA(NULL, cmd, NULL, NULL, TRUE, CREATE_NO_WINDOW | CREATE_SUSPENDED, NULL, sp->cwd, &si, &pi);
    for (int i = 0; i < ne; i++) SetEnvironmentVariableA(names[i], had[i] ? olds[i] : NULL);
    CloseHandle(wr); CloseHandle(in_rd);   /* in_wr fica aberto até plat_proc_free */
    if (!created) { CloseHandle(p->rd); CloseHandle(p->in_wr); free(p); return NULL; }

    /* o filho morre junto com a interface, mesmo se ela travar (o Job falha se a UI já roda dentro de um job sem aninhamento) */
    p->job = CreateJobObjectA(NULL, NULL);
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION lim = { 0 };
    lim.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
    SetInformationJobObject(p->job, JobObjectExtendedLimitInformation, &lim, sizeof lim);
    p->in_job = AssignProcessToJobObject(p->job, pi.hProcess) != 0;
    ResumeThread(pi.hThread); CloseHandle(pi.hThread);
    p->proc = pi.hProcess;
    return p;
}

int plat_proc_read(plat_proc *p, void *buf, size_t cap, unsigned timeout_ms) {
    if (!p->rd) return -1;
    DWORD avail = 0;
    if (!PeekNamedPipe(p->rd, NULL, 0, NULL, &avail, NULL)) return -1;   /* processo terminou */
    if (!avail) { if (timeout_ms) Sleep(timeout_ms); return 0; }
    DWORD got = 0;
    if (!ReadFile(p->rd, buf, (DWORD)cap, &got, NULL) || !got) return -1;
    return (int)got;
}
void plat_proc_close_out(plat_proc *p) { if (p && p->rd) { CloseHandle(p->rd); p->rd = NULL; } }
bool plat_proc_in_job(const plat_proc *p) { return p && p->in_job; }

void plat_proc_stop(plat_proc *p, unsigned grace_ms, bool tree) {
    if (!p || !p->proc) return;
    if (WaitForSingleObject(p->proc, grace_ms) == WAIT_OBJECT_0) return;
    if (tree) {
        if (p->job && p->in_job) TerminateJobObject(p->job, 1);
        else {
            char c[64]; snprintf(c, sizeof c, "taskkill /F /T /PID %lu", (unsigned long)GetProcessId(p->proc));
            STARTUPINFOA si = { sizeof si }; PROCESS_INFORMATION pi;
            if (CreateProcessA(NULL, c, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &si, &pi)) { WaitForSingleObject(pi.hProcess, 3000); CloseHandle(pi.hProcess); CloseHandle(pi.hThread); }
        }
        TerminateProcess(p->proc, 1); WaitForSingleObject(p->proc, 1500);
    } else TerminateProcess(p->proc, 1);
}

void plat_proc_free(plat_proc *p) {
    if (!p) return;
    if (p->rd) CloseHandle(p->rd);
    if (p->job) CloseHandle(p->job);   /* KILL_ON_JOB_CLOSE: leva junto qualquer neto que sobrou */
    if (p->in_wr) CloseHandle(p->in_wr);
    if (p->proc) CloseHandle(p->proc);
    free(p);
}

/* Core órfão (de uma versão antiga que não vigiava o pai): um processo `image_name` DESTA pasta cujo processo pai já não existe. Encerra só esses;
 * os que têm pai vivo (outra janela do Briks) e os de outras pastas ficam como estão. */
void plat_kill_orphans(const char *exe, const char *image_name) {
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0); if (snap == INVALID_HANDLE_VALUE) return;
    PROCESSENTRY32 pe = { sizeof pe };
    for (BOOL ok = Process32First(snap, &pe); ok; ok = Process32Next(snap, &pe)) {
        if (_stricmp(pe.szExeFile, image_name) != 0 || pe.th32ProcessID == GetCurrentProcessId()) continue;
        HANDLE par = OpenProcess(SYNCHRONIZE, FALSE, pe.th32ParentProcessID);
        const bool parent_alive = par && WaitForSingleObject(par, 0) == WAIT_TIMEOUT;
        if (par) CloseHandle(par);
        if (parent_alive) continue;
        HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | PROCESS_TERMINATE, FALSE, pe.th32ProcessID); if (!h) continue;
        char path[MAX_PATH]; DWORD n = sizeof path;
        if (QueryFullProcessImageNameA(h, 0, path, &n) && _stricmp(path, exe) == 0) TerminateProcess(h, 1);
        CloseHandle(h);
    }
    CloseHandle(snap);
}

/* ---- TCP local ---- */
bool plat_net_init(void) { WSADATA wsa; return WSAStartup(MAKEWORD(2, 2), &wsa) == 0; }

plat_sock plat_tcp_connect_loopback(int port, bool nodelay) {
    SOCKET s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    struct sockaddr_in addr = { 0 };
    addr.sin_family = AF_INET; addr.sin_port = htons((u_short)port); inet_pton(AF_INET, "127.0.0.1", &addr.sin_addr);
    if (s == INVALID_SOCKET) return PLAT_BAD_SOCK;
    if (connect(s, (struct sockaddr *)&addr, sizeof addr) != 0) { closesocket(s); return PLAT_BAD_SOCK; }
    if (nodelay) { int one = 1; setsockopt(s, IPPROTO_TCP, TCP_NODELAY, (const char *)&one, sizeof one); }
    return (plat_sock)s;
}
int plat_sock_send(plat_sock s, const void *buf, int n) { return send((SOCKET)s, buf, n, 0); }
int plat_sock_recv(plat_sock s, void *buf, int cap) { return recv((SOCKET)s, buf, cap, 0); }
void plat_sock_close(plat_sock s) { closesocket((SOCKET)s); }

/* ---- HTTP (WinHTTP) ---- */
static wchar_t *widen(const char *s) {
    int n = MultiByteToWideChar(CP_UTF8, 0, s, -1, NULL, 0);
    wchar_t *w = malloc((size_t)n * sizeof *w);
    if (w) MultiByteToWideChar(CP_UTF8, 0, s, -1, w, n);
    return w;
}

bool plat_http_request(const char *host, int port, const char *method, const char *path, const char *headers,
                       const char *body, int *status, char **out_body) {
    *status = 0; *out_body = NULL;
    bool got_resp = false;
    HINTERNET ses = WinHttpOpen(L"Briks-CUI/0", WINHTTP_ACCESS_TYPE_NO_PROXY, NULL, NULL, 0);
    HINTERNET con = NULL, req = NULL;
    wchar_t *whost = widen(host), *wpath = widen(path), *wmethod = widen(method);
    if (ses && whost && wpath && wmethod) {
        WinHttpSetTimeouts(ses, 3000, 3000, 15000, 30000);
        con = WinHttpConnect(ses, whost, (INTERNET_PORT)port, 0);
        if (con) req = WinHttpOpenRequest(con, wmethod, wpath, NULL, WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES, 0);
    }
    if (req) {
        wchar_t *wh = widen(headers ? headers : "");
        DWORD blen = body ? (DWORD)strlen(body) : 0;
        if (wh && WinHttpSendRequest(req, wh, (DWORD)-1, body ? (LPVOID)body : WINHTTP_NO_REQUEST_DATA, blen, blen, 0)
            && WinHttpReceiveResponse(req, NULL)) {
            DWORD code = 0, sz = sizeof code;
            WinHttpQueryHeaders(req, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER, NULL, &code, &sz, NULL);
            *status = (int)code; got_resp = true;
            size_t cap = 4096, len = 0;
            char *out = malloc(cap);
            DWORD avail;
            while (out && WinHttpQueryDataAvailable(req, &avail) && avail) {
                if (len + avail + 1 > cap) { cap = (len + avail + 1) * 2; char *no = realloc(out, cap); if (!no) { free(out); out = NULL; break; } out = no; }
                DWORD got = 0;
                if (!WinHttpReadData(req, out + len, avail, &got) || !got) break;
                len += got;
                if (len > 8u * 1024 * 1024) break;
            }
            if (out) { out[len] = 0; *out_body = out; }
        }
        free(wh);
    }
    free(whost); free(wpath); free(wmethod);
    if (req) WinHttpCloseHandle(req);
    if (con) WinHttpCloseHandle(con);
    if (ses) WinHttpCloseHandle(ses);
    if (!*out_body) *out_body = _strdup("");
    return got_resp;
}

/* ---- som e notificação ---- */
bool plat_play_wav(const void *data, size_t len) {
    (void)len;
    return PlaySoundA((LPCSTR)data, NULL, SND_MEMORY | SND_ASYNC | SND_NODEFAULT) != 0;
}
/* As notificações do Windows são janelas próprias (toastwin.c/notify.c): sem implementação genérica aqui. */
bool plat_notify(const char *title, const char *text) { (void)title; (void)text; return false; }
