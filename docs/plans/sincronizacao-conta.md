# Sincronização de conta entre aparelhos (PC e celular)

Branch `mobile-sync`, 2026-12-14. Migração 0014 aplicada no Supabase de produção em 2026-12-14 (pelo dono, via SQL Editor); nenhum teste foi feito contra o Supabase real. Código: `apps/desktop-cui/briks-core/src/acctsync.rs` (+ `accounts/` e `accounts/service.rs`); servidor: `supabase/migrations/0014_account_sync.sql` (NÃO aplicada).

## Problema
Grupos (`p2p_groups`, SQLite local) e mensagens (histórico/caixa de saída locais, cifrados com DPAPI) existem só no aparelho. Um segundo aparelho da mesma conta começa vazio; o grupo "UFFCraft" já sumiu ao trocar de PC. O pedido: mesma conta no PC e no celular = conversas e grupos iguais, como no WhatsApp.

## Fato que simplifica tudo
A identidade P2P (ECDSA P-256) já é **recuperável pela frase de 12 palavras** (`accounts/backup.rs`, migração 0005). Dois aparelhos da mesma conta, depois de recuperar a identidade, têm a **mesma impressão digital (`fp`)**. Grupos, convites, snapshots assinados e mensagens assinadas são todos amarrados ao `fp`. Logo, um grupo que o aparelho A conhece **vale sem alteração** no aparelho B: não precisa de "múltiplas identidades por conta", de re-assinatura nem de troca de chaves entre aparelhos. Só falta **levar os dados** de um aparelho ao outro.

## Opções
| | A. Envelopes cifrados no Supabase (escolhida) | B. Aparelho a aparelho (P2P/relay) | C. Servidor vê o conteúdo |
|---|---|---|---|
| Aparelho novo abre com tudo | sim, mesmo com o outro desligado | só com o outro online | sim |
| Privacidade | servidor vê tipo, revisão, tamanho, hora, contagem; **não** vê texto, ids, membros, papel | nada no servidor | tudo visível |
| Complexidade | média (1 tabela, 3 RPCs, 1 módulo) | alta (protocolo, NAT/relay celular↔PC, merge) | baixa, mas quebra a promessa de `PRIVACY.md` |
| Resolve "grupo sumiu" | sim | só se o antigo estiver ligado | sim |

**Decisão: A.** A opção "híbrida" do plano mobile (grupos na nuvem, histórico entre aparelhos) foi descartada porque o histórico P2P só funciona com ambos online, que é exatamente o caso que o usuário reclama; e como o conteúdo é cifrado no cliente, pôr o histórico na nuvem não muda o que o servidor enxerga (ainda é só texto cifrado). O que precisa do ok do dono é aplicar a migração 0014 (e aceitar metadados cifrados no servidor).

## Desenho

### Chave e envelope (tudo no aparelho)
- `sync_key = SHA-256("briks-account-sync/v1\0key\0" ‖ segredo da identidade ‖ user_id)`. Quem tem a identidade (a frase) e a conta tem a chave; o servidor nunca vê nenhum dos dois.
- Envelope `{n, c}` = XChaCha20-Poly1305, nonce aleatório de 24 bytes. O dado autenticado é `conta | tipo | id cego | revisão | lápide`: o servidor não consegue mover um item, trocar a revisão ou "ressuscitar" uma lápide sem a etiqueta falhar.
- **Id cego** = 16 bytes (32 hex) de `SHA-256(... ‖ chave ‖ tipo ‖ id)`. O servidor não vê ids de grupo nem de mensagem.

### Tabela `account_sync_items` (0014)
Uma só tabela: `(user_id, kind, item_id)` PK, `rev`, `deleted`, `blob`, `seq`. `kind`:
- `group`: um por grupo. Corpo `{snapshot}` (o snapshot assinado de `group_sync`; o papel — dono/administrador/membro — sai do próprio snapshot). Remoção = lápide `deleted=true`.
- `message`: uma por mensagem, a `ChatWire` já assinada pelo autor, imutável (`rev=1`).
- `state`: chave/valor por conversa (marcador de leitura, "entregue", fixar/silenciar...). Maior `rev` (milissegundos) vence.

RLS ligado, acesso só por `account_sync_push` / `account_sync_pull` / `account_sync_wipe` (security definer, `auth.uid()`). Limites por conta: 300 grupos, 50 000 mensagens, 2 000 marcadores; lote de até 50 itens. Um `advisory lock` por conta na gravação faz o `seq` sair em ordem de commit, então o cursor incremental (`seq > cursor`) nunca pula itens.

### Regras de reconciliação (no cliente)
- **Revisão da sincronização** (`rev`) sobe a cada gravação do mesmo item e é independente da `version` do grupo. Maior vence no servidor; igual ou menor volta como `stale` e o aparelho baixa e reconcilia. Por isso sair de um grupo e ser convidado de novo (versão menor) funciona.
- **Grupos descidos nunca são confiados cegamente**: passam por `group_sync::accept` com o estado já confiado no aparelho. Sem estado local = convite (assinado pelo dono e com o meu `fp` na lista; é o caso "troquei de PC"). Com estado = atualização por dono/administrador. Versão sem o meu `fp` = remover o grupo daqui.
- **Edição concorrente** (dois aparelhos, mesma `version`, conteúdos diferentes): desempate determinístico por `(ts, assinatura)`, igual nos dois lados, então convergem. Só vale se o snapshot do servidor tem assinatura e autoridade válidas.
- **Lápide** vs gravação posterior: o que o usuário fez por último neste aparelho vale (grupo salvo depois da lápide sobe com revisão nova; lápide ainda não enviada vence o que desce).
- **Mensagens** deduplicam por id; o aparelho que subiu não recebe eco.
- **Marcadores**: último vence.
- **Outra identidade**: se nada que desce abre (aparelho novo com identidade própria, ainda sem a frase), a sincronização falha com `wrong_identity` **sem avançar o cursor**; depois de recuperar a identidade tudo desce. Espelho gravado para outra identidade/conta é descartado ao abrir.
- Sem a migração no servidor: `server_not_ready`, e **nada local se perde** (continua pendente).

### Persistência local
`Mirror` (cursor, pendências, grupos/mensagens recentes, revisões) em `account-sync/account-sync.dat`: uma linha cifrada por `atrest` (DPAPI no Windows; sem proteção do sistema não grava, nunca cai para texto aberto; no Android entra o `SecretStore` da fachada). O espelho é só a *área de passagem*: a verdade local continua sendo a base do app (SQLite do backend desktop / Room no Android). O app informa mudanças (`sync.*.put`) e aplica o que desce (`sync.apply`).

## API do core (IPC, mesmo contrato do desktop e do Android)
Comandos (exigem conta logada; o core usa a identidade do aparelho):
- `sync.group.put {snapshot}` (só aceita snapshot íntegro e assinado), `sync.group.delete {group_id}`, `sync.message.put {message}`, `sync.state.put {key, value, rev?}`: registram no espelho; sobem no próximo `sync.run`.
- `sync.run`: sobe o sujo e desce o novo (até assentar). Eventos:
  - `sync.apply {kind:"group", decision:"invite"|"update", role, group_id, snapshot}`: o app grava o grupo;
  - `sync.apply {kind:"group_removed", group_id}`;
  - `sync.apply {kind:"message", channel_id, message}`: o app grava a mensagem (já tem id; deduplicar);
  - `sync.apply {kind:"state", key, value}`;
  - `sync.result {ok:true, pushed:{groups,messages,states}, pulled, applied, rejected, undecryptable}` ou `{ok:false, error_code, message}` (`server_not_ready`, `wrong_identity`, `sync_quota`, `network`, sessão expirada...).
- `sync.status` → `sync.state {pending:{groups,messages,states}, cursor}`; `sync.wipe` → apaga tudo do servidor (desligar).

### Como o app usa
1. Primeira vez (ou conta que já tinha grupos antes da 0014): `sync.group.put` para cada grupo local, `sync.message.put` para o histórico recente, `sync.run`.
2. Depois: a cada grupo criado/alterado/apagado e cada mensagem enviada/recebida, o `put` correspondente; `sync.run` ao abrir o app, ao voltar do segundo plano, após enviar e a cada alguns minutos (push "toque" do celular pode chamar `sync.run`).
3. Aparelho novo: entrar na conta → **recuperar a identidade pela frase** → `sync.run`. (Sem a frase o app mostra `wrong_identity` e o passo a seguir.)

## Limites e riscos
- **Metadados visíveis ao servidor**: quantidade de grupos/mensagens, tamanhos aproximados, horários de sincronização. Texto, ids, membros e papéis, não. Atualizar `PRIVACY.md`/`docs/privacidade.md` antes de ligar para usuários.
- **Perder a frase = perder o histórico na nuvem** (a chave nasce da identidade). Já é a regra do backup da identidade.
- **Troca de frase** não troca a chave (a chave vem da identidade, não da frase), então não invalida o que já está no servidor.
- **Revogar um aparelho** (`profile_keys`) não revoga o conhecimento da identidade; trocar de identidade exige novo ciclo (espelho novo + `sync.wipe` + subir de novo): fora do escopo.
- **Anexos e imagens** de grupo não sincronizam ainda (só texto/snapshots; imagem do grupo é local por design). Sons do grupo vão no snapshot (catálogo), os arquivos não.
- **Mensagens enviadas e não entregues** (caixa de saída): cada aparelho cuida das suas; o `state` de "entregue" pode ser publicado pelo app. Uma mensagem que o aparelho A escreveu e subiu aparece no B como enviada.
- **Retenção**: teto de 50 000 mensagens por conta; o app decide a janela que sobe (recomendado: 30 dias ou os últimos 2 000 por conversa).
- **Relógio**: `state.rev` usa milissegundos do aparelho; relógio muito errado pode "ganhar" marcadores. Usar a hora do servidor (`clock.rs`) quando disponível.

## Ciclo automático no core (mesmo caminho no desktop e no Android)
`Service` (accounts/service.rs) roda `auto_sync` enquanto houver conta logada: ~5 s depois de entrar, a cada 5 min, e ~6 s depois de haver algo novo. As mensagens são capturadas sozinhas em `history::Store::add` (`acctsync::tap`, ligado só com conta logada), então o app **não precisa** chamar `sync.message.put` para o histórico do core; grupos e marcadores continuam por `sync.group.put/delete` e `sync.state.put` (o app é dono dessas bases). Falha de rede = nova tentativa em ~30 s; servidor sem a migração = silêncio por ~1 h; `wrong_identity` é avisado uma vez. O app ainda pode forçar com `sync.run`. Mensagens vindas de outro aparelho chegam como `sync.apply kind:message` e são gravadas pelo app (não entram no histórico P2P do mesh).

## Ligação na CUI do desktop (C)
Os grupos do desktop são gravados pelo C (`ui_groups.c` -> backend local `/p2p/groups`), não pelo core; por isso o gancho fica no C, mínimo:
- `groups_load` termina chamando `groups_sync_put_all`: cada vez que a lista é lida do banco (inclusive depois de qualquer gravação) o `briksSnap` confiado de cada grupo vai em `sync.group.put`. É idempotente, então também **semeia** os grupos que já existiam (sem flag de "já semeou") e só sobe o que mudou. Só com conta online.
- `leave_or_delete` envia `sync.group.delete` (lápide).
- `sync.apply` (account.c -> `groups_sync_event`): grupo de outro aparelho entra na mesma fila de gravação dos convites (`pend_add` 3 = novo, 2 = atualização, 4 = sair); mensagem entra por `chat_sync_apply` -> `chat_in_message(history)` usando `peer_fp` (a outra ponta da DM, guardada pelo core) para achar o amigo.
- Marcadores (não lidas etc.): ainda NÃO ligados (a UI tem outra sessão mexendo nisso); o core já aceita `sync.state.put`.
- Limites: o documento do grupo recriado em outro aparelho sai do snapshot (como um convite aceito), então campos locais (`rendezvousSecret`, imagem) são do aparelho. O Android ainda não tem tela de grupos; o core sozinho já sincroniza o que a UI informar.

## Aplicar a migração (precisa do ok do dono)
Puramente aditiva e idempotente. No SQL Editor do Supabase de produção, colar `supabase/migrations/0014_account_sync.sql` e executar; ou `supabase db push` com o projeto linkado. Depois registrar o checksum (`supabase/migrations/checksums.json`, já feito neste branch). Reversão: `drop table public.account_sync_items cascade; drop function public.account_sync_push(jsonb), public.account_sync_pull(bigint,int), public.account_sync_wipe(), public.account_sync_limit(text); drop sequence public.account_sync_seq;`.

## O que está testado
Ver `acctsync/tests.rs` (servidor falso `accounts/fake.rs` com a mesma semântica de revisão/limite do SQL): envelope e ids cegos; "grupo sumiu ao trocar de PC" (aparelho novo recebe o grupo como convite, servidor não vê nada em claro); membro convidado em dois aparelhos; atualização; snapshot adulterado e convite alheio rejeitados; sair/ser removido/reentrar; edição concorrente converge; mensagens incrementais sem eco, 430 mensagens em lotes e páginas; marcadores; identidade errada não perde o cursor; isolamento entre contas; servidor sem migração e cota; `wipe`; espelho cifrado em disco. **Não testado**: SQL real em Postgres (a função `account_sync_push`/`pull` foi escrita para casar com o fake, mas não foi executada num Postgres), nem dois aparelhos reais.
