#include "navmem.h"
#include <stdio.h>
#include <string.h>

bool navmem_valid_id(const char *s) {
    if (!s || !*s || strlen(s) >= NAVMEM_ID) return false;
    for (; *s; s++) { const char c = *s; if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '-' || c == '_')) return false; }
    return true;
}
void navmem_clear(navmem_t *n) { memset(n, 0, sizeof *n); }
bool navmem_empty(const navmem_t *n) { return !n->group[0] && !n->peer[0]; }
bool navmem_same(const navmem_t *a, const navmem_t *b) { return !strcmp(a->group, b->group) && !strcmp(a->chan, b->chan) && !strcmp(a->peer, b->peer); }

void navmem_encode(const navmem_t *n, char *out, size_t cap) {
    if (!cap) return;
    out[0] = 0;
    if (n->group[0]) {
        if (n->chan[0]) snprintf(out, cap, "g=%s;c=%s", n->group, n->chan); else snprintf(out, cap, "g=%s", n->group);
    } else if (n->peer[0]) snprintf(out, cap, "p=%s", n->peer);
}

void navmem_decode(const char *enc, navmem_t *n) {
    navmem_clear(n);
    if (!enc || !*enc || strlen(enc) >= NAVMEM_ENC) return;
    char b[NAVMEM_ENC]; snprintf(b, sizeof b, "%s", enc);
    char g[NAVMEM_ID] = "", c[NAVMEM_ID] = "", p[NAVMEM_ID] = "";
    for (char *e = strtok(b, ";"); e; e = strtok(NULL, ";")) {
        if (e[0] && e[1] == '=') {
            char *v = e + 2;
            if (!navmem_valid_id(v)) return;   /* qualquer campo inválido invalida tudo */
            if (e[0] == 'g') snprintf(g, sizeof g, "%s", v); else if (e[0] == 'c') snprintf(c, sizeof c, "%s", v); else if (e[0] == 'p') snprintf(p, sizeof p, "%s", v); else return;
        } else return;
    }
    if (g[0]) { snprintf(n->group, sizeof n->group, "%s", g); snprintf(n->chan, sizeof n->chan, "%s", c); }   /* canal sem grupo não vale */
    else if (p[0]) snprintf(n->peer, sizeof n->peer, "%s", p);
}

navmem_act navmem_plan(const navmem_t *want, bool user_touched, bool groups_loaded, bool friends_loaded, int group_idx, int peer_idx) {
    if (navmem_empty(want) || user_touched) return NAVMEM_SKIP;
    if (want->group[0]) { if (!groups_loaded) return NAVMEM_WAIT; return group_idx >= 0 ? NAVMEM_GROUP : NAVMEM_DEFAULT; }
    if (!friends_loaded) return NAVMEM_WAIT;
    return peer_idx >= 0 ? NAVMEM_PEER : NAVMEM_DEFAULT;
}
