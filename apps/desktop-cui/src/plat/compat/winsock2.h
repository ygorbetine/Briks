/* Winsock -> BSD sockets (so o que net_state.c e netdiag.c usam). */
#ifndef BRIKS_COMPAT_WINSOCK2_H
#define BRIKS_COMPAT_WINSOCK2_H
#include "windows.h"
#include <netdb.h>
#include <sys/select.h>
#include <sys/time.h>
typedef int SOCKET;
typedef unsigned long u_long;
typedef unsigned short u_short;
#define INVALID_SOCKET (-1)
#define SOCKET_ERROR (-1)
#define closesocket close
#define MAKEWORD(a, b) ((WORD)(((BYTE)(a)) | ((WORD)((BYTE)(b))) << 8))
typedef struct { int unused; } WSADATA;
static inline int WSAStartup(WORD v, WSADATA *d) { (void)v; (void)d; return 0; }
static inline int WSAGetLastError(void) { return errno; }
#define WSAEWOULDBLOCK EINPROGRESS   /* connect() nao bloqueante no POSIX devolve EINPROGRESS */
#define FIONBIO 0x5421
static inline int ioctlsocket(SOCKET s, long cmd, u_long *arg) { (void)cmd; int fl = fcntl(s, F_GETFL, 0); if (fl < 0) return -1; return fcntl(s, F_SETFL, *arg ? (fl | O_NONBLOCK) : (fl & ~O_NONBLOCK)); }
#endif
