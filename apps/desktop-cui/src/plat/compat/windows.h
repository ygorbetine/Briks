/* Compatibilidade Win32 mínima para compilar a UI no Linux. SÓ entra no include path fora do Windows (CMake), então o build do
 * Windows nunca vê este arquivo. A ideia: o que tem equivalente POSIX direto é implementado aqui (inline); o que é de janela/GDI/
 * Media Foundation NÃO é emulado: cada arquivo que usa isso tem um ramo `#ifdef _WIN32` próprio ou uma versão Linux (src/plat/linux). */
#ifndef BRIKS_COMPAT_WINDOWS_H
#define BRIKS_COMPAT_WINDOWS_H
#ifdef _WIN32
#error "compat/windows.h so existe fora do Windows"
#endif
#define _GNU_SOURCE
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <time.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <pthread.h>
#include <sched.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/mman.h>
#include <sys/random.h>
#include <sys/socket.h>
#include <sys/ioctl.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <sys/wait.h>
#include <signal.h>

/* ---- tipos ---- */
typedef int BOOL; typedef unsigned char BYTE; typedef unsigned short WORD; typedef uint32_t DWORD; typedef uint32_t UINT; typedef uint32_t ULONG;
typedef int32_t LONG; typedef int64_t LONGLONG; typedef uint64_t ULONGLONG; typedef intptr_t LONG_PTR; typedef uintptr_t ULONG_PTR; typedef size_t SIZE_T;
typedef intptr_t LPARAM; typedef uintptr_t WPARAM; typedef intptr_t LRESULT; typedef int32_t HRESULT; typedef void *HANDLE; typedef void *HWND;
typedef void *HDC; typedef void *HBITMAP; typedef void *HMONITOR; typedef void *HGLOBAL; typedef void *HFONT; typedef void *HGDIOBJ; typedef void *HINSTANCE;
typedef unsigned short WCHAR; typedef char CHAR; typedef const char *LPCSTR; typedef char *LPSTR; typedef DWORD *LPDWORD; typedef void *LPVOID;
#define TRUE 1
#define FALSE 0
#define MAX_PATH 1024
#define S_OK 0
#define FAILED(h) ((h) < 0)
#define SUCCEEDED(h) ((h) >= 0)
#define INVALID_HANDLE_VALUE ((HANDLE)(intptr_t)-1)
#define INFINITE 0xFFFFFFFFu
#define WAIT_OBJECT_0 0
#define WAIT_TIMEOUT 258
#define CP_UTF8 65001
#define CALLBACK
#define WINAPI
typedef struct { LONG left, top, right, bottom; } RECT;
typedef struct { LONG x, y; } POINT;
typedef struct { LONG cx, cy; } SIZE;
typedef struct { DWORD dwLowDateTime, dwHighDateTime; } FILETIME;
typedef struct { WORD wYear, wMonth, wDayOfWeek, wDay, wHour, wMinute, wSecond, wMilliseconds; } SYSTEMTIME;
typedef union { struct { DWORD LowPart; LONG HighPart; }; LONGLONG QuadPart; } LARGE_INTEGER;
typedef union { struct { DWORD LowPart; DWORD HighPart; }; ULONGLONG QuadPart; } ULARGE_INTEGER;
#define RGB(r, g, b) ((uint32_t)((BYTE)(r) | ((WORD)((BYTE)(g)) << 8) | ((uint32_t)((BYTE)(b)) << 16)))

/* ---- tempo ---- */
static inline ULONGLONG GetTickCount64(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (ULONGLONG)t.tv_sec * 1000u + (ULONGLONG)(t.tv_nsec / 1000000); }
static inline DWORD GetTickCount(void) { return (DWORD)GetTickCount64(); }
static inline void Sleep(DWORD ms) { struct timespec t = { ms / 1000, (long)(ms % 1000) * 1000000L }; nanosleep(&t, NULL); }
static inline BOOL QueryPerformanceCounter(LARGE_INTEGER *v) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); v->QuadPart = (LONGLONG)t.tv_sec * 1000000000LL + t.tv_nsec; return TRUE; }
static inline BOOL QueryPerformanceFrequency(LARGE_INTEGER *v) { v->QuadPart = 1000000000LL; return TRUE; }
static inline void GetSystemTimeAsFileTime(FILETIME *ft) {
    struct timespec t; clock_gettime(CLOCK_REALTIME, &t);
    ULONGLONG q = ((ULONGLONG)t.tv_sec + 11644473600ULL) * 10000000ULL + (ULONGLONG)(t.tv_nsec / 100);
    ft->dwLowDateTime = (DWORD)q; ft->dwHighDateTime = (DWORD)(q >> 32);
}
static inline void briks_tm_to_st(const struct tm *tm, long ms, SYSTEMTIME *st) {
    st->wYear = (WORD)(tm->tm_year + 1900); st->wMonth = (WORD)(tm->tm_mon + 1); st->wDayOfWeek = (WORD)tm->tm_wday; st->wDay = (WORD)tm->tm_mday;
    st->wHour = (WORD)tm->tm_hour; st->wMinute = (WORD)tm->tm_min; st->wSecond = (WORD)tm->tm_sec; st->wMilliseconds = (WORD)ms;
}
static inline void GetSystemTime(SYSTEMTIME *st) { struct timespec t; clock_gettime(CLOCK_REALTIME, &t); struct tm tm; gmtime_r(&t.tv_sec, &tm); briks_tm_to_st(&tm, t.tv_nsec / 1000000, st); }
static inline void GetLocalTime(SYSTEMTIME *st) { struct timespec t; clock_gettime(CLOCK_REALTIME, &t); struct tm tm; localtime_r(&t.tv_sec, &tm); briks_tm_to_st(&tm, t.tv_nsec / 1000000, st); }
static inline BOOL FileTimeToSystemTime(const FILETIME *ft, SYSTEMTIME *st) {
    ULONGLONG q = ((ULONGLONG)ft->dwHighDateTime << 32) | ft->dwLowDateTime; time_t s = (time_t)(q / 10000000ULL) - 11644473600LL; struct tm tm;
    gmtime_r(&s, &tm); briks_tm_to_st(&tm, (long)((q / 10000ULL) % 1000), st); return TRUE;
}
static inline BOOL SystemTimeToTzSpecificLocalTime(const void *tz, const SYSTEMTIME *u, SYSTEMTIME *l) {
    (void)tz; struct tm tm; memset(&tm, 0, sizeof tm); tm.tm_year = u->wYear - 1900; tm.tm_mon = u->wMonth - 1; tm.tm_mday = u->wDay; tm.tm_hour = u->wHour; tm.tm_min = u->wMinute; tm.tm_sec = u->wSecond;
    time_t t = timegm(&tm); struct tm lt; localtime_r(&t, &lt); briks_tm_to_st(&lt, u->wMilliseconds, l); return TRUE;
}
static inline int localtime_s(struct tm *out, const time_t *t) { return localtime_r(t, out) ? 0 : -1; }
static inline int gmtime_s(struct tm *out, const time_t *t) { return gmtime_r(t, out) ? 0 : -1; }

/* ---- CRT da Microsoft ---- */
#define _strdup strdup
#define _stricmp strcasecmp
#define _strnicmp strncasecmp
#define _fseeki64(f, o, w) fseeko((f), (off_t)(o), (w))
#define _ftelli64(f) ((long long)ftello(f))
static inline int rand_s(unsigned *v) { return getrandom(v, sizeof *v, 0) == (ssize_t)sizeof *v ? 0 : -1; }
#define sprintf_s(b, n, ...) snprintf((b), (n), __VA_ARGS__)

/* ---- processo, sincronização ---- */
static inline DWORD GetCurrentProcessId(void) { return (DWORD)getpid(); }
typedef pthread_mutex_t CRITICAL_SECTION;
static inline void InitializeCriticalSection(CRITICAL_SECTION *c) { pthread_mutexattr_t a; pthread_mutexattr_init(&a); pthread_mutexattr_settype(&a, PTHREAD_MUTEX_RECURSIVE); pthread_mutex_init(c, &a); pthread_mutexattr_destroy(&a); }
static inline void DeleteCriticalSection(CRITICAL_SECTION *c) { pthread_mutex_destroy(c); }
static inline void EnterCriticalSection(CRITICAL_SECTION *c) { pthread_mutex_lock(c); }
static inline void LeaveCriticalSection(CRITICAL_SECTION *c) { pthread_mutex_unlock(c); }
static inline LONG InterlockedExchange(volatile LONG *p, LONG v) { return __atomic_exchange_n(p, v, __ATOMIC_SEQ_CST); }
static inline LONG InterlockedCompareExchange(volatile LONG *p, LONG xchg, LONG cmp) { __atomic_compare_exchange_n(p, &cmp, xchg, 0, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST); return cmp; }
static inline LONG InterlockedIncrement(volatile LONG *p) { return __atomic_add_fetch(p, 1, __ATOMIC_SEQ_CST); }
static inline LONG InterlockedDecrement(volatile LONG *p) { return __atomic_sub_fetch(p, 1, __ATOMIC_SEQ_CST); }

/* ---- arquivos ---- */
#define INVALID_FILE_ATTRIBUTES ((DWORD)0xFFFFFFFFu)
#define FILE_ATTRIBUTE_DIRECTORY 0x10
#define FILE_ATTRIBUTE_NORMAL 0x80
#define MOVEFILE_REPLACE_EXISTING 1
static inline BOOL CreateDirectoryA(const char *p, void *sa) { (void)sa; return mkdir(p, 0755) == 0; }
static inline BOOL DeleteFileA(const char *p) { return unlink(p) == 0; }
static inline DWORD GetFileAttributesA(const char *p) { struct stat st; if (stat(p, &st) != 0) return INVALID_FILE_ATTRIBUTES; return S_ISDIR(st.st_mode) ? FILE_ATTRIBUTE_DIRECTORY : FILE_ATTRIBUTE_NORMAL; }
static inline BOOL MoveFileExA(const char *a, const char *b, DWORD fl) { (void)fl; return rename(a, b) == 0; }
static inline BOOL CopyFileA(const char *a, const char *b, BOOL fail_if_exists) {
    if (fail_if_exists && access(b, F_OK) == 0) return FALSE;
    FILE *i = fopen(a, "rb"); if (!i) return FALSE; FILE *o = fopen(b, "wb"); if (!o) { fclose(i); return FALSE; }
    char buf[65536]; size_t n; BOOL ok = TRUE; while ((n = fread(buf, 1, sizeof buf, i)) > 0) { if (fwrite(buf, 1, n, o) != n) { ok = FALSE; break; } }
    fclose(i); if (fclose(o) != 0) ok = FALSE; return ok;
}
typedef struct { DWORD dwFileAttributes; FILETIME ftCreationTime, ftLastAccessTime, ftLastWriteTime; DWORD nFileSizeHigh, nFileSizeLow; } WIN32_FILE_ATTRIBUTE_DATA;
#define GetFileExInfoStandard 0
static inline BOOL GetFileAttributesExA(const char *p, int lvl, WIN32_FILE_ATTRIBUTE_DATA *d) {
    (void)lvl; struct stat st; if (stat(p, &st) != 0) return FALSE; memset(d, 0, sizeof *d);
    d->dwFileAttributes = S_ISDIR(st.st_mode) ? FILE_ATTRIBUTE_DIRECTORY : FILE_ATTRIBUTE_NORMAL; d->nFileSizeLow = (DWORD)st.st_size; d->nFileSizeHigh = (DWORD)((ULONGLONG)st.st_size >> 32);
    ULONGLONG q = ((ULONGLONG)st.st_mtime + 11644473600ULL) * 10000000ULL; d->ftLastWriteTime.dwLowDateTime = (DWORD)q; d->ftLastWriteTime.dwHighDateTime = (DWORD)(q >> 32); return TRUE;
}
static inline DWORD GetModuleFileNameA(void *m, char *out, DWORD cap) { (void)m; ssize_t n = readlink("/proc/self/exe", out, cap ? cap - 1 : 0); if (n < 0) { if (cap) out[0] = 0; return 0; } out[n] = 0; return (DWORD)n; }
static inline DWORD GetTempPathA(DWORD cap, char *out) { const char *t = getenv("TMPDIR"); if (!t || !*t) t = "/tmp"; snprintf(out, cap, "%s/", t); return (DWORD)strlen(out); }

/* ---- pastas conhecidas (SHGetFolderPathA): APPDATA/LOCAL_APPDATA viram o XDG_DATA_HOME, como em plat_posix.c / briks-core/src/dirs.rs ---- */
#define CSIDL_APPDATA 0x1a
#define CSIDL_LOCAL_APPDATA 0x1c
#define CSIDL_PROFILE 0x28
#define SHGFP_TYPE_CURRENT 0
static inline HRESULT SHGetFolderPathA(void *w, int csidl, void *tok, DWORD fl, char *out) {
    (void)w; (void)tok; (void)fl; const char *h = getenv("HOME"); const char *x = getenv("XDG_DATA_HOME");
    if (csidl == CSIDL_PROFILE) { snprintf(out, MAX_PATH, "%s", h ? h : "."); return S_OK; }
    if (x && x[0] == '/') snprintf(out, MAX_PATH, "%s", x); else snprintf(out, MAX_PATH, "%s/.local/share", h ? h : ".");
    return S_OK;
}

/* ---- aleatório (BCrypt) ---- */
#define BCRYPT_USE_SYSTEM_PREFERRED_RNG 2
static inline LONG BCryptGenRandom(void *alg, unsigned char *buf, ULONG n, ULONG fl) { (void)alg; (void)fl; return getrandom(buf, n, 0) == (ssize_t)n ? 0 : -1; }

/* ---- UTF-8 já é o texto nativo: as conversões viram cópias ---- */
static inline int MultiByteToWideChar(UINT cp, DWORD fl, const char *s, int n, WCHAR *w, int cap) { (void)cp; (void)fl; (void)s; (void)n; (void)w; (void)cap; return 0; /* UI Linux não usa texto largo */ }

/* ---- teclado (hotkeys_rt: estado das teclas) ---- */
#define VK_SHIFT 0x10
#define VK_CONTROL 0x11
#define VK_MENU 0x12
/* GetAsyncKeyState é implementado em plat_posix.c (X11 quando houver janela; senão 0) */
short GetAsyncKeyState(int vk);

/* ---- threads e eventos (implementados em linux_ui.c com pthread): net_state.c, netdiag.c ---- */
typedef DWORD (*LPTHREAD_START_ROUTINE)(LPVOID);
HANDLE CreateThread(void *sa, size_t stack, LPTHREAD_START_ROUTINE fn, LPVOID arg, DWORD flags, DWORD *id);
HANDLE CreateEventA(void *sa, BOOL manual, BOOL initial, const char *name);
BOOL SetEvent(HANDLE e);
DWORD WaitForSingleObject(HANDLE h, DWORD ms);   /* evento: espera o sinal; thread: espera terminar */

/* ---- arquivo mapeado em memória (leitura): ui_share.c / ui_cam.c mapeiam o quadro que o core grava; implementado em linux_ui.c com mmap ---- */
#define GENERIC_READ 0x80000000u
#define FILE_SHARE_READ 1
#define FILE_SHARE_WRITE 2
#define FILE_SHARE_DELETE 4
#define OPEN_EXISTING 3
#define PAGE_READONLY 2
#define FILE_MAP_READ 4
HANDLE CreateFileA(const char *path, DWORD access, DWORD share, void *sa, DWORD disp, DWORD flags, HANDLE tmpl);
HANDLE CreateFileMappingA(HANDLE file, void *sa, DWORD prot, DWORD hi, DWORD lo, const char *name);
void *MapViewOfFile(HANDLE map, DWORD access, DWORD ohi, DWORD olo, size_t n);
BOOL UnmapViewOfFile(const void *p);
BOOL CloseHandle(HANDLE h);   /* só arquivo/mapeamento (os outros usos do Windows não existem na UI Linux) */

static inline HWND GetForegroundWindow(void) { return NULL; }   /* sem janela de fora no Linux (account.c/main.c so comparam com a propria) */

/* ---- energia ---- */
#define ES_CONTINUOUS 0x80000000u
#define ES_SYSTEM_REQUIRED 1u
#define ES_DISPLAY_REQUIRED 2u
static inline DWORD SetThreadExecutionState(DWORD f) { (void)f; return ES_CONTINUOUS; }   /* Linux: sem inibir suspensão por enquanto (D-Bus ScreenSaver.Inhibit fica para depois) */

/* ---- abrir URL/arquivo (ShellExecuteA) ---- */
#define SW_SHOWNORMAL 1
HINSTANCE ShellExecuteA(HWND h, const char *op, const char *file, const char *params, const char *dir, int show);   /* plat_posix.c: xdg-open */
#endif
