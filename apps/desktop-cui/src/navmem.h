/* Lembrar onde a pessoa estava (1.6.21): o grupo aberto + o canal de texto, ou a conversa direta, para reabrir ao iniciar.
 * Parte pura (sem janela e sem rede): formato salvo no settings.cfg, leitura segura e a decisão de quando aplicar. Chamadas nunca são reabertas. */
#ifndef BRIKS_NAVMEM_H
#define BRIKS_NAVMEM_H
#include <stdbool.h>
#include <stddef.h>

#define NAVMEM_ID 48
#define NAVMEM_ENC 160   /* tamanho do texto salvo ("g=<id>;c=<id>" ou "p=<id>") */

typedef struct { char group[NAVMEM_ID], chan[NAVMEM_ID], peer[NAVMEM_ID]; } navmem_t;   /* group+chan OU peer (conversa direta); tudo vazio = Contatos/nada aberto */

typedef enum { NAVMEM_WAIT, NAVMEM_SKIP, NAVMEM_GROUP, NAVMEM_PEER, NAVMEM_DEFAULT } navmem_act;
/* WAIT: ainda não deu (a lista não carregou); SKIP: nada a fazer (nada lembrado, ou a pessoa já escolheu algo: não sobrescreve);
 * GROUP/PEER: abrir; DEFAULT: o lembrado não existe mais (grupo removido, amigo que saiu) -> padrão, sem erro. SKIP/GROUP/PEER/DEFAULT encerram a restauração. */

bool navmem_valid_id(const char *s);
void navmem_clear(navmem_t *n);
void navmem_encode(const navmem_t *n, char *out, size_t cap);
void navmem_decode(const char *enc, navmem_t *n);    /* texto inválido/adulterado vira "nada lembrado" */
bool navmem_same(const navmem_t *a, const navmem_t *b);
bool navmem_empty(const navmem_t *n);
navmem_act navmem_plan(const navmem_t *want, bool user_touched, bool groups_loaded, bool friends_loaded, int group_idx, int peer_idx);
#endif
