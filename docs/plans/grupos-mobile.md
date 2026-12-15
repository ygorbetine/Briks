# Grupos no celular (branch mobile-grupos, 2026-12-14)

## Por que os grupos do PC não apareciam
1. O app Android não tinha tela de grupos.
2. O desktop 1.6.19 instalado não tem os ganchos `sync.group.put` (só existem em `mobile-sync`/`briks-mobile`), então os grupos nunca subiram à conta (`account_sync_items`).
3. O texto dos canais de grupo do desktop só era gravado no banco local do PC (`POST /p2p/messages/<canal>`); não ia pela rede. Só DM usava `chat.send`. Não havia "mensagem de grupo em tempo real" em lugar nenhum.

## O que foi feito
- Core: `groupchat.rs` + `group.chat.watch|send|unwatch` e evento `group.chat`. Um canal Realtime por grupo (nome derivado do id do grupo), independente do modo de rede da chamada (P2P ou SFU). Quem recebe só aceita remetente que está na lista de membros entregue pela UI; texto/id/nome são limpos e há limite de 12 msgs/10 s por remetente. Mensagens enviadas e recebidas entram no espelho da conta (`peer = "g:<grupo>"`), então chegam aos outros aparelhos pela sincronização (histórico).
- Android: `ui/GroupStore.kt` (estado + disco + eventos), `ui/GroupsScreen.kt` (lista, entrar com convite, conversa por canal, membros com foto/@, convidar = copiar código, sair) e a aba "Grupos".
- Desktop (C): `ui_groups.c` observa o canal de cada grupo; `chat.c` envia `group.chat.send` ao escrever num grupo e grava `group.chat`/`sync.apply g:` no banco local.

## Limitações conhecidas
- Mensagem de membro comum não tem assinatura verificável (a lista de jwk só tem dono e administradores): a confiança é "está na lista de membros + o canal do grupo é secreto".
- Sem histórico no servidor para quem estava offline além do que a sincronização de conta já leva (alguns segundos depois de enviada).
- Canais de voz do grupo no celular: só aparecem na lista; entrar na chamada do grupo ainda não está ligado.
- Mesma conta no PC e no celular: o core descarta ecos pelo id; mensagem enviada de um aparelho chega ao outro pelo Realtime (mesmo fp) e/ou pela sincronização.

## Passo único para o usuário (PC)
Fechar o Briks e abrir `C:\Users\YgorM\briks-sync-target\Briks\Briks.exe` uma vez (conta logada). Ao carregar a lista de grupos ele manda cada grupo à conta cifrada; o celular, já logado na mesma conta, recebe sozinho na aba Grupos. A pasta é uma cópia da instalação com o `Briks.exe` e o `briks-core.exe` novos; a instalação original não foi alterada (e usa os mesmos dados). Para voltar, abrir de novo o Briks instalado. Nada foi publicado; não é release.

## Testes (feitos no PC)
- `cargo test`: `groupchat` (3), `tests_groupchat` (dois cores PC/celular com Realtime simulado, texto nos dois sentidos, não-membro descartado, falha visível sem observar o grupo), `acctsync` (grupo do PC chega ao segundo aparelho por IPC contra o servidor falso), contas, grupos.
- Render PNG da tela de Grupos com Robolectric (`GroupsRenderTest`): `A:\BRiskCall\downloads-samsung\pc-render\grupos\`.
