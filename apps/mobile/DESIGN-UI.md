# Design das telas do app Android (pós-login)

Coerente com `LoginScreen.kt` (aprovada) e com o desktop (`apps/desktop-cui/src/theme.c`, `themes.c`, `briks_ui.h`).
Código em `app/src/main/java/app/briks/mobile/ui/`; `MainActivity` só guarda estado, eventos do core e envios (interface `UiHost`).

## Tokens (`ui/Theme.kt`)
- Fundo: gradiente `#070A1C → #141052 → #1F1160`, brilho azul no alto e roxo embaixo à direita (igual ao login).
- Destaque: gradiente `#3B82F6 → #8B5CF6`. Texto `#F2F4FF`, secundário `#A4ABD6`.
- Presença/ligado `#57D28B`; mudo/perigo `#E95555`; aviso `#FFC46B`.
- Vidro: preenchimento branco 8%, contorno branco 12%. Sem sombras: nada vaza com canto reto.
- Raios: campo 16, cartão 18–20, bolha 20 (quina do remetente 6), pílula da barra 30, círculos 50%.
  A ondulação de toque (`ripple`) sempre usa máscara com o mesmo raio do fundo.
- Espaço em múltiplos de 4dp; texto: sans-serif-medium nos títulos (22–24sp), 16sp no corpo, 12–13sp nas dicas.
- Avatar sem foto: iniciais sobre gradiente estável pelo nome (pares Violeta, Aurora, Pôr do sol, Oceano, Floresta do desktop).

## Componentes (`ui/Components.kt`)
Avatar com presença e anel "falando" · cartão de amigo · bolha de mensagem · barra de entrada com envio redondo ·
botões redondos de chamada (Mudo/Ensurdecer verdes quando ligados, vermelhos quando desligados, Sair em vermelho) ·
chips Direto (P2P)/Servidor (SFU) · estado vazio · campo de vidro.

## Telas
- `AppShell`: barra de navegação flutuante em pílula (Amigos, Chamada, Ajustes), faixa verde "Em chamada" fora da aba Chamada;
  conversa abre por cima e esconde a barra. Voltar do sistema: conversa → Amigos → sair.
- `FriendsScreen`: eu + estado, busca, "Online · n" e "Offline · n".
- `ChatScreen`: barra com avatar/presença, bolhas, entrada que sobe com o teclado (`adjustResize`) mantendo a última mensagem à vista.
- `CallScreen`: lobby (modo + sala) e sala (grade de participantes + controles).
- `SettingsScreen`: perfil, rede (opções de rádio), diagnóstico recolhível, Sair da conta.

## Demonstração (só APK debug)
`adb shell am start -n app.briks.mobile/.MainActivity --ez demo true --es tab friends|call|settings --ez incall true --ei chat 0`
