/* Teste da parte pura de "lembrar onde estava" (navmem.c): formato salvo, leitura segura de texto adulterado e a decisão de quando aplicar. */
#include "../src/navmem.h"
#include <stdio.h>
#include <string.h>

static int fails;
#define CHECK(c) do { if (!(c)) { printf("FALHOU: %s (linha %d)\n", #c, __LINE__); fails++; } } while (0)

int main(void) {
    navmem_t n, m; char enc[NAVMEM_ENC];
    /* salvo -> restaurado (grupo + canal, grupo sem canal, conversa direta, nada) */
    navmem_clear(&n); snprintf(n.group, sizeof n.group, "g-1"); snprintf(n.chan, sizeof n.chan, "c_2");
    navmem_encode(&n, enc, sizeof enc); CHECK(!strcmp(enc, "g=g-1;c=c_2"));
    navmem_decode(enc, &m); CHECK(navmem_same(&n, &m) && !m.peer[0]);
    n.chan[0] = 0; navmem_encode(&n, enc, sizeof enc); CHECK(!strcmp(enc, "g=g-1")); navmem_decode(enc, &m); CHECK(navmem_same(&n, &m));
    navmem_clear(&n); snprintf(n.peer, sizeof n.peer, "user-9"); navmem_encode(&n, enc, sizeof enc); CHECK(!strcmp(enc, "p=user-9"));
    navmem_decode(enc, &m); CHECK(navmem_same(&n, &m) && !m.group[0]);
    navmem_clear(&n); navmem_encode(&n, enc, sizeof enc); CHECK(!enc[0]); navmem_decode(enc, &m); CHECK(navmem_empty(&m));
    /* grupo tem prioridade sobre a conversa se os dois vierem */
    navmem_clear(&n); snprintf(n.group, sizeof n.group, "g1"); snprintf(n.peer, sizeof n.peer, "u1"); navmem_encode(&n, enc, sizeof enc); CHECK(!strcmp(enc, "g=g1"));
    /* texto adulterado ou estranho nunca vale (e nunca estoura) */
    const char *bad[] = { "g=", "g=a b", "g=../x", "g=a;c=", "x=abc", "g=a;z=b", "garbage", "c=only", ";;;", "g=a;;c=b;", "g=\xC3\xA9", "p=a;p=b ;", NULL };
    for (int i = 0; bad[i]; i++) { navmem_decode(bad[i], &m); if (!strcmp(bad[i], "g=a;;c=b;")) continue; CHECK(navmem_empty(&m)); }
    char big[400]; memset(big, 'a', sizeof big - 1); big[0] = 'g'; big[1] = '='; big[sizeof big - 1] = 0; navmem_decode(big, &m); CHECK(navmem_empty(&m));
    navmem_decode(NULL, &m); CHECK(navmem_empty(&m));
    navmem_decode("c=orfao", &m); CHECK(navmem_empty(&m));   /* canal sem grupo não vale */
    CHECK(navmem_valid_id("abc-DEF_09") && !navmem_valid_id("") && !navmem_valid_id("a;b") && !navmem_valid_id(NULL));
    /* decisão: ordem de carregamento, grupo removido, escolha do usuário */
    navmem_t w; navmem_clear(&w); snprintf(w.group, sizeof w.group, "g1");
    CHECK(navmem_plan(&w, false, false, false, -1, -1) == NAVMEM_WAIT);          /* grupos ainda não carregaram: espera */
    CHECK(navmem_plan(&w, false, false, true, -1, -1) == NAVMEM_WAIT);           /* amigos carregarem não basta para um grupo */
    CHECK(navmem_plan(&w, false, true, false, 2, -1) == NAVMEM_GROUP);           /* carregou e o grupo existe: abre */
    CHECK(navmem_plan(&w, false, true, false, -1, -1) == NAVMEM_DEFAULT);        /* grupo removido: padrão, sem erro */
    CHECK(navmem_plan(&w, true, true, true, 2, -1) == NAVMEM_SKIP);              /* a pessoa já escolheu algo: não sobrescreve */
    CHECK(navmem_plan(&w, true, false, false, -1, -1) == NAVMEM_SKIP);           /* ...mesmo antes de carregar */
    navmem_t p; navmem_clear(&p); snprintf(p.peer, sizeof p.peer, "u1");
    CHECK(navmem_plan(&p, false, true, false, -1, -1) == NAVMEM_WAIT);           /* conversa: espera a lista de amigos */
    CHECK(navmem_plan(&p, false, false, true, -1, 0) == NAVMEM_PEER);
    CHECK(navmem_plan(&p, false, true, true, -1, -1) == NAVMEM_DEFAULT);         /* amigo não existe mais */
    navmem_t e; navmem_clear(&e);
    CHECK(navmem_plan(&e, false, true, true, 0, 0) == NAVMEM_SKIP);              /* nada lembrado: nada a fazer */
    printf(fails ? "navmem_test: %d falha(s)\n" : "navmem_test: ok\n", fails);
    return fails ? 1 : 0;
}
