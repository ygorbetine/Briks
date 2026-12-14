# Paridade desktop → app Android

Base: módulos de `apps/desktop-cui/src`. Prioridade: **P0** necessário para o app ser "o Briks no bolso"; **P1** logo depois; **P2** quando sobrar tempo.
Esforço: **S** (≤1 dia), **M** (2–4 dias), **L** (1–2 semanas), **XL** (mais). "Rede" diz se vale em **P2P**, **SFU** ou ambos (o core `briks-core` é o mesmo; o app só precisa de UI e dos mesmos comandos IPC).
Estado: ✅ feito no `mobile-ui-app`, 🟡 parcial, ⬜ falta.

| Prioridade | Recurso (módulo desktop) | No app | Esforço | Rede | Observações |
|---|---|---|---|---|---|
| P0 | Amigos + presença (`ui_friends`, `ppres`, `account`) | ✅ lista, busca, online/offline (`presence.friends`) | S | ambos | falta enviar `presence.beat` (aparecer online) e adicionar/remover amigo, pedidos pendentes |
| P0 | DM texto (`chat`, `msgui`) | ✅ bolhas, envio | S | ambos | falta indicador de entrega (`outbox.state`), histórico persistido, não lidas |
| P0 | Sala de voz: mudo/ensurdecer/sair (`ui_voice`, `ui_call`) | ✅ | S | ambos | falta volume por pessoa (`peer.volume`), dono silenciar/expulsar (`peer.mute`, `peer.kick`) |
| P0 | Seletor Direto/Servidor (`net_state`) | ✅ | S | ambos | modo automático ao entrar (`net.auto`) já tratado |
| P0 | Temas (`themes`, `theme`, `theme_cfg`) | ✅ presets do desktop + vibrante + Aparência | M | — | sync pela chave `theme` (`sync.state.put`) |
| P0 | Notificações (`notify`, `toastwin`) | ⬜ | M | ambos | canal Android, mensagem nova e convite de sala; precisa serviço em primeiro plano para o core ficar vivo |
| P0 | Sincronização com o PC (`account` + `acctsync`) | 🟡 core liga; UI só lê | M | ambos | histórico e grupos via `sync.apply`; tema via `sync.state.put` |
| P1 | Grupos e convites (`ui_groups`, `ginvite`) | ⬜ | L | ambos | snapshots assinados; convite por sinal; mesma lógica do core |
| P1 | DM rica: emoji, anexos, imagens (`richtext`, `attach`, `msgui`) | ⬜ emoji do teclado já entra | L | ambos | picker de arquivos/imagens, miniaturas, limites do `attach` |
| P1 | Histórico de chamadas (`callhist`, `ui_history`) | ⬜ | S | ambos | lista simples a partir do core |
| P1 | Assistir transmissão (`ui_share`, `media_preview`) | ⬜ | L | P2P e SFU | decodificação H.264/VP8/VP9 por `MediaCodec`; trocar tela em PiP |
| P1 | Perfil e status personalizado (`profile`) | ⬜ foto/nome só leitura | M | ambos | editar nome, foto, texto de status |
| P1 | Segurança: denúncia/bloquear (`safety`, `safety_ui`) | ⬜ | M | ambos | migration 0013 já no servidor |
| P1 | Teste de rede (`netdiag`, `ui_nettest`) | ⬜ | S | ambos | usa o mesmo diagnóstico do core |
| P1 | Atualização (`update`, `ui_update`) | ⬜ | M | — | Play/APK; fora do escopo até haver canal de distribuição |
| P1 | Janelas no Android | ⬜ | M | ambos | ver abaixo |
| P2 | Painel de sons (`sons`, `sons_util`) | ⬜ | M | ambos | tocar na chamada, uploads |
| P2 | Câmera (`ui_cam`) | ⬜ | L | ambos | CameraX + encode |
| P2 | Transmitir tela (`ui_share`) | ⬜ | XL | ambos | `MediaProjection` + serviço em primeiro plano |
| P2 | Atalhos globais (`hotkeys*`) | — | — | — | não se aplica; equivalentes: botões do PiP/overlay e fone Bluetooth |
| P2 | Overlay in-game (`overlay*`) | 🟡 ver "bolha" abaixo | M | ambos | |
| P2 | Quadro e anotações (`board`, `annot`) | ⬜ | L | ambos | |
| P2 | Cutucar/nudge (`nudge`) | ⬜ | S | ambos | vibração + toast |
| P2 | Bandeja (`tray`) | — | — | — | substituído pela notificação persistente da chamada |

## Aparência (equivalente às Configurações > Temas do desktop)
Presets de `themes.c` (Violeta noite, Aurora, Pôr do sol, Oceano, Floresta, Grafite, Unreal 5, Unity) com as mesmas paradas de gradiente e a mesma derivação (fundo = meio×0,075, c1/c2/c3 ajustados por luminância) mais temas novos vibrantes (Neon, Supernova). Extras do app: claro/escuro/automático, cor de destaque, tamanho do texto (4 níveis como `g_text_size`), densidade, arredondamento, gradientes próprios (3 cores). A escolha vai para `SharedPreferences` e, com conta ligada, para `sync.state.put {key:"theme"}`.

**Divergência a decidir (Becine):** o preset `becine` do desktop (`themes.c`: #2A1260 / #7E217A / #F6FF54, ou seja, magenta + amarelo) não é o que o usuário considera Becine (azul + roxo + preto). No app, "Becine" foi redefinido para azul/roxo/preto (#0B0B1A / #3B2BD9 / #8B5CF6) e o gradiente magenta/amarelo continua disponível como "Magenta solar" (id `magenta-solar`). O desktop não foi alterado; como o id `becine` é o mesmo, a sincronização do tema mostraria cores diferentes em PC e celular até se decidir qual vale.

## "Esquema de janelas" no Android
| Item | Como | Prioridade | Esforço |
|---|---|---|---|
| Multi-janela / tela dividida | `android:resizeableActivity="true"`, layouts adaptativos (já há largura máxima e trilho lateral) | P1 | S |
| Picture-in-picture da chamada | `enterPictureInPictureMode` ao sair do app com a sala aberta; ações Mudo/Sair no `RemoteAction` | P1 | M · ✅ implementado (compila; falta testar no aparelho) |
| Bolha/overlay flutuante com controles de voz | Bubbles API (preferível, sem permissão extra) ou `SYSTEM_ALERT_WINDOW` | P2 | M |
| Duplo painel (tablets/dobráveis) | lista de amigos + conversa lado a lado (`WindowSizeClass` ≥ 600 dp) | P1 | M |
| Samsung DeX / freeform | só `resizeableActivity` + `configChanges` (já tem) | P2 | S |
