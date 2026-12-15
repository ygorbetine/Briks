# Teste do Briks Android no celular (roteiro)

Aparelho de teste: Samsung SM-S731B (`adb -s RXGL108ETPH`). APK: `apps/mobile/android-shell/app/build/outputs/apk/debug/app-debug.apk`.
Só rodar com a tela desbloqueada e o usuário avisado. Para a tela não apagar: Opções do desenvolvedor > "Permanecer ativo" (enquanto carrega).

## Preparação
```powershell
$adb='A:\android-sdk\platform-tools\adb.exe'; $s='RXGL108ETPH'
& $adb -s $s install -r <caminho do APK>
& $adb -s $s logcat -c
& $adb -s $s shell am start -n app.briks.mobile/.MainActivity
```
Esperado: tela com "Continuar com Google/Discord" e a linha "Core briks-core-android 0.1.0 pronto".

## 1. Login Google (fluxo OAuth)
1. Tocar "Continuar com Google" (ou `adb shell input tap 540 472`).
2. Esperado na tela: "Navegador aberto. Entre na conta e volte ao Briks." e o Chrome abre na página do Google.
3. Logcat (`adb logcat -d | Select-String 'briks'`):
   - `briks-core: login: URL de entrada pronta, pedindo à Activity que abra o navegador`
   - `briks-core: login: enviando account.open_url para a Activity`
   - `briks: account.open_url tratado: Navegador aberto...`
   - `START u0 {act=android.intent.action.VIEW ...}` (do ActivityTaskManager).
4. O usuário entra na conta. O navegador volta para `http://127.0.0.1:53682/callback?...` e mostra a página do Briks ("pode fechar").
5. Voltar ao app (Recentes). Esperado: tela inicial "Olá, <nome>" e amigos. Logcat: sem `login: falhou`.
6. Se o app ficar em "Abrindo…": ver `login: falhou (code): mensagem` (timeout 300 s, `cancelled`, `loopback`).

Pontos de risco: Samsung congelar o processo em segundo plano (o loopback deixa de responder: o Chrome mostra "não foi possível acessar o site"); nesse caso testar com o app em tela dividida/pop-up ou com um serviço em primeiro plano.

## 2. Login Discord
Mesmo roteiro com "Continuar com Discord".

## 3. E-mail e senha
- "Entrar com e-mail e senha" abre os campos. Entrar com campos vazios deve mostrar "Digite um e-mail válido...". Criar conta sem nome ou com senha < 8: erro em português, sem chamar o servidor.

## 4. Depois de logado
- Amigos: lista com os amigos da conta (`friends.list`).
- DM: tocar num amigo online, enviar mensagem, conferir no desktop (precisa do amigo online com o Briks).
- Sala de voz P2P: "Entrar na sala de voz" (permissão de microfone), entrar na mesma sala no desktop, falar nos dois sentidos. Logcat: `room.joining`, pares conectados.
- Servidor (SFU): trocar o seletor para "Servidor" e repetir; se falhar, deve voltar para P2P com aviso em português.
- Sincronização (mobile-sync): só depois de aplicar a migration 0014 no Supabase.

## 5. Coletar
`adb logcat -d > log.txt` e screenshot (`adb shell screencap -p /sdcard/a.png`, `adb pull` pelo PowerShell).

---

## Relatório de teste em aparelho (2026-12-14, Samsung SM-S731B, Android arm64)

Build testado: `briks-mobile` em 629754f (login nativo Google + redesign + temas + halo do login + compatibilidade), só arm64.

### Verificado no aparelho
- Instalação por cima (`adb install -r`) e abertura sem crash; tela de login com o visual novo e logo completo.
- Login pelo navegador (Chrome): toca "Entrar pelo navegador" -> Chrome abre no seletor de contas -> escolhe a primeira conta -> o Chrome volta SOZINHO ao Briks (`voltou do navegador: app.briks.mobile://oauth-done`) -> `signed_in` + `friends.list`.
- Sessão lembrada: fechar (`force-stop`) e abrir de novo restaura a conta (`restore` -> `signed_in`), sem pedir login.
- Tela de Amigos nova (fotos reais, presença, busca), aba Chamada, e saída da sala.
- Sala de voz P2P (Direto): `room.join` -> `room.joining` -> "Conectado · Direto", sozinho na sala.
- Servidor (SFU): `net.sfu pub:connected` e `sub:connected`.
- Após reabrir: sem "busy" cru na tela de login (corrigido pela mobile-ui-app).

### O que corrigi durante o teste (causas reais)
1. Comandos ao core eram escritos no socket pela thread principal (NetworkOnMainThreadException engolida): nada chegava ao core. Agora há uma thread de envio.
2. Rede cortada pelo Android com o app em segundo plano (Chrome na frente): "connection abort" e "No address associated with hostname". O core não reaproveita conexões HTTP no Android e tenta de novo por até ~12 s.
3. A sessão nunca era gravada (só existia DPAPI do Windows). Agora uma chave de 32 bytes no Android Keystore (`DataKey.kt`) cifra os segredos com ChaCha20-Poly1305 (`Dpapi` no Android em `accounts/store.rs`).
4. Volta automática do navegador: página de sucesso do loopback redireciona por `intent://oauth-done` (+ botão "Voltar ao Briks"); `MainActivity` é `singleTask`.

### NÃO verificado em aparelho
- Painel nativo "Continuar com Google" (Credential Manager) no build final mesclado (a sessão mobile-google-signin validou no build dela, antes das mesclas).
- Login com Discord.
- Voz e SFU com um SEGUNDO participante (áudio nos dois sentidos, mudo/ensurdecer, anel de fala); só entrei sozinho na sala.
- DM real (enviar/receber) e foto de perfil enviada pelo celular; presença própria (`presence.beat`).
- Sincronização entre aparelhos (sync de conta, grupos, tema): a UI Android não chama `sync.group.*`/`sync.state.put` de grupos; tema usa `sync.state.put 'theme'`, sem teste real.
- Transmissão (tela) e serviço em primeiro plano para voz com o app em segundo plano.
- Temas e Ajustes > Aparência (12 presets) rodando no aparelho (a mobile-ui-app fez prints do demo à parte).
- Compatibilidade: 32 bits (armeabi-v7a) e Android 7, tablets/dobráveis, rotação, `wm size/density`, modo econômico em uso.
- Cota do Supabase/token de SFU em uso prolongado; reconexão após rede cair.
- Chave de release: o cliente Android do Google usa o SHA-1 da chave DEBUG; falta um cliente com o SHA-1 da chave de release.
- Samsung congelar o processo em segundo plano por muito tempo durante o login (testei sem espera longa).

### Cuidados
- Notificações do celular (WhatsApp etc.) aparecem nos prints: antes de compartilhar prints, conferir. O print da sala SFU foi apagado por conter notificação de terceiros.

### Atualização final (build `ca11a3f`, 3 ABIs, só PC; o celular foi desconectado)
Mesclados em `briks-mobile`: mobile-google-signin (login nativo), mobile-ui-login (halo), mobile-compat (3 ABIs, insets/rolagem, modo econômico) e mobile-ui-app (telas pós-login, temas, perfil/@usuario, PiP da chamada). Manifest: `singleTask` + `configChanges` do compat + `supportsPictureInPicture`. Testes do core no host: `cargo test accounts::` = 54 ok, 0 falhas.

NADA abaixo foi testado em aparelho (considerar NÃO testado, mesmo que sessões tenham dito o contrário):
- Login pelo navegador (Google/Discord) e painel nativo do Google no build final (o navegador foi testado só até `629754f`, só arm64).
- Telas novas: perfil/@usuario/Copiar/troca de foto (galeria/câmera), temas e Ajustes > Aparência (12 presets, claro/escuro/auto), amigos no tema claro.
- PiP da chamada (janelinha com Mutar/Sair ao sair do app com a sala aberta).
- 32 bits (armeabi-v7a), Android 7, x86_64, tablets/dobráveis, rotação, wm size/density, modo econômico.
- SFU e áudio com 2 clientes; mudo/ensurdecer; DM real; presença própria.
- Sincronização entre dispositivos (conta, grupos, tema).
- Cliente Android do Google com SHA-1 da chave de release; serviço em primeiro plano; transmissão de tela.

### Conferido no aparelho depois do merge `81f1bc2` (2026-12-14, 19:04-19:12)
- Abertura logada, Amigos, Ajustes (perfil @becine, Aparência, rede) e a grade de 12 temas.
- Tema Becine (azul + roxo + quase preto) aplicado ao app inteiro; "Magenta solar" separado.
- PiP da chamada: entrar na sala P2P e apertar Home vira janelinha "sala-teste / Conectado · Direto" com botão. (Mutar/Sair dentro do PiP e voltar tocando na janelinha NÃO foram testados.)
- Modo de rede voltou para P2P (padrão).

### Rodada no aparelho com o build 3b167d1 (2026-12-14, 19:18)
Passou: instala por cima (pacote unico app.briks.mobile; uidemo removido), restaura a sessao, presenca propria (ponto verde) e consulta de presenca (presence.friends), lista de 8 amigos com fotos, tela de conversa (dm.open sem enviar), Ajustes, temas.
Nao exercitado: DM de ida e volta, presenca de terceiros, emoji/anexos (todos os 8 amigos offline na hora e nao enviei mensagens a contatos reais sem autorizacao); grupos (nao ha tela de grupos no Android ainda).

### Celular desconectado (2026-12-14, ~19:30)
O usuario retirou o celular. Estado deixado: app.briks.mobile (build 3b167d1, arm64) instalado, fechado, logado, modo de rede P2P, tema Becine. Sem adb daqui em diante ate o usuario avisar.
Pendente de APARELHO (nao testado): grupos (mobile-grupos), compartilhar/assistir tela (mobile-stream), chat/voz avancados, overlay, presenca com icone de celular (mobile-presenca; migration 0015 NAO aplicada no Supabase), DM e presenca de terceiros com amigo online, Mutar/Sair no PiP, sala com 2 clientes, 32 bits, login nativo no build final, sync entre dispositivos.
## Chat e voz (`mobile-chat-voz`): emoji, anexos e controles de voz

**Verificado no PC (sem celular)**
- Testes JVM de lógica pura (`ChatLogicTest`): catálogo de emoji igual ao do desktop, busca sem acento, recentes, inserir no cursor, tamanhos/tipos/limites de anexo (2 GB na DM, fila de 20), conversões de volume (0–200%) e chave do participante.
- `RenderTest` (Robolectric, `A:\BRiskCall\downloads-samsung\pc-render\chat-voz\`): painel de emoji (categoria, busca, recentes), cartões de anexo (oferta/baixando/recebido com prévia/na fila/enviado/falhou), "Áudio e voz" e controles de uma pessoa; `Transfers` seguindo a sequência de eventos `file` do core (fila → oferta → progresso → pronto, recusa, falha → volta à fila). Obs.: a fonte do Robolectric não tem alguns emoji novos (aparece um quadrado); no aparelho vale a fonte do sistema.
- Core: correção do `audio.cfg` (aceitava `noise` só até 1; o RNNoise = 2 nunca chegava ao áudio). Teste de anexo na DM com dois cores no host: `dm_attachment_waits_in_the_local_queue_then_transfers_after_the_friend_accepts`.

**PENDENTE DE APARELHO**
- Câmera (tirar foto e enviar) e seletores do sistema (fotos, arquivos): abrir, escolher vários, cancelar sem escolher.
- Enviar do celular para o PC e do PC para o celular (imagem e arquivo ≥ 100 MB); Baixar/Recusar/Cancelar; **Abrir** e **Salvar** de recebidos (FileProvider; `recebidos/` dentro do app).
- Toque na imagem: zoom por pinça e arrasto; botão Salvar.
- Painel de emoji com teclado real (alternar teclado/painel, cursor no meio do texto), emoji colorido nas bolhas e emoji grande quando só há emoji.
- Controles de voz com áudio real: volume por pessoa (0–200%), silenciar só uma pessoa, valores lembrados ao reentrar, ganho do microfone, volume geral, supressão (Leve/Desligada/RNNoise), eco — em P2P **e** em Servidor.
- Saída de áudio (alto-falante, fone com fio, Bluetooth): usa `MODE_IN_COMMUNICATION` + `setCommunicationDevice`; não foi ouvido. Conferir se "Automático" mantém o comportamento anterior e se sair da sala devolve o modo normal.
- Painel de sons (soundboard): **não implementado** (no desktop a interface toca o som; no Android precisa de player próprio).
- Reações a mensagens: não implementadas.
### Overlay do Briks (branch `mobile-overlay`) — feito só no PC
Verificado no PC: contas de posição/tamanho/pinça/opacidade (`OverlayGeometryTest`), preferências lembradas e fluxo "pediu permissão → voltou → liga só se concedida" (`OverlayPrefsTest`, Robolectric), e PNGs do visual (bolha, controles abertos, transmissão flutuante, Configurações > Overlay) em `A:\BRiskCall\downloads-samsung\pc-render\overlay\` (`OverlayRenderTest`).

### Conferido no aparelho depois do merge `81f1bc2` (2026-12-14, 19:04-19:12)
- Abertura logada, Amigos, Ajustes (perfil @becine, Aparência, rede) e a grade de 12 temas.
- Tema Becine (azul + roxo + quase preto) aplicado ao app inteiro; "Magenta solar" separado.
- PiP da chamada: entrar na sala P2P e apertar Home vira janelinha "sala-teste / Conectado · Direto" com botão. (Mutar/Sair dentro do PiP e voltar tocando na janelinha NÃO foram testados.)
- Modo de rede voltou para P2P (padrão).

PENDENTE DE APARELHO (nada abaixo foi executado em celular):
- `SYSTEM_ALERT_WINDOW` real: tela "Exibir sobre outros apps" abre na linha do Briks; ao voltar o overlay liga sozinho; negar mantém o PiP.
- Janelas aparecem por cima de outro app/jogo só com o Briks em segundo plano e somem ao voltar; bolha recolhe/expande; arrastar; posição lembrada após fechar/abrir.
- Pinça redimensiona a transmissão; transparência e tamanho nos ajustes mudam a janela ao vivo.
- "Atravessar toque": toque realmente chega ao app de baixo (opacidade limitada a 80%); desligado, toque na janela volta ao app.
- Serviço em primeiro plano (tipo microfone, Android 14) inicia sem ser barrado; notificação "Chamada ativa"; permissão de notificações (Android 13+).
- Mutar/ensurdecer/sair pela bolha refletem no app e nos outros participantes; anel de fala; SFU e P2P.
- Transmissão real no overlay (depende da `mobile-stream` entregar uma `StreamSource` com o decodificador desenhando no Surface); TextureView sobre overlay em Samsung/One UI.
- Convivência com PiP (overlay ligado + permissão ⇒ não entra em PiP), rotação, tablets/dobráveis.
## Transmissão de tela (branch `mobile-stream`) — PENDENTE DE APARELHO
Verificado no PC: o core compila para os 3 ABIs; o APK `assembleDebug` compila; testes de host com dois cores (`tests.rs`, módulo
`stream_ext`, 2/2 passam em `--release`: fonte externa H.264 -> peer, gancho de AU, quadro-chave a pedido, parar; P2P e SFU com livekit local); telas renderizadas em `pc-render\stream\`.
**Não verificado (precisa do celular):**
1. Compartilhar: diálogo do MediaProjection, serviço em primeiro plano (Android 10, 13, 14, 15), notificação e botão Parar, VirtualDisplay -> encoder H.264 por hardware (480p/720p), repetição de quadro com a tela parada, rotação da tela.
2. Áudio do sistema (AudioPlaybackCapture): só apps que permitem captura; conferir no desktop que chega.
3. Assistir: MediaCodec -> SurfaceView em paisagem (H.264 de desktop e de outro celular; VP8/VP9 se o aparelho decodifica), `setOutputSurface` ao sair/voltar da tela, queda para software (`.bin`) quando o codec não abre, reconexão ("Reconectando…").
4. Volume da transmissão (0–200%) separado da voz; áudio da transmissão no oboe.
5. Modo Chamada/Transmissão: chamada abre sem exibir transmissões; Assistir só no modo Transmissão; sair da sala para a transmissão e o serviço.
6. Os dois modos de rede (P2P e Servidor) com celular real compartilhando para o desktop e assistindo o desktop.
7. Aparelho econômico (`Core.lowEnd`): 480p/15 fps.

## Pendente no aparelho — Grupos (mobile-grupos)
- [ ] Abrir a cópia local do desktop uma vez e conferir que os grupos aparecem na aba Grupos do celular (conta @becine).
- [ ] Escrever no grupo pelo celular e ver no PC (e o contrário), em P2P e em SFU.
- [ ] Entrar com convite (código `briks-grp1.…`), copiar convite, sair do grupo (some no PC também?).
- [ ] Fechar/reabrir o app: grupos e mensagens continuam (cópia em `groups.json`).
- [ ] Teclado fecha ao chegar mensagem? (a tela de conversa se refaz a cada mensagem)

### Conjunto mesclado 4ebd86b + correções (2026-12-14, só PC)
- Core no host (accounts::, sync, groupchat, presence, stream_ext, history, tests_dm): 104 passam; 1 falha = tests_sfuapps, que exige LiveKit real rodando (não é regressão; só o filtro "history" a pegou).
- gradle testDebugUnitTest: 35 testes passam, 0 PNGs com erro. A mescla tinha quebrado todo render do AppShell (CallScreen chama Core.send no construtor e a lib nativa não existe na JVM): Core.kt agora tolera a ausência da lib.
- Regressões de mescla corrigidas: rótulo "Chamada" da barra inferior quebrava em 2 linhas com 4 abas (aba ativa ganha mais largura); botões de voz cortados e chip "Transmissão (2)" cortado em 320dp.
- Grupos: a conversa não se refaz mais a cada mensagem nova (só as bolhas), mantendo o teclado aberto. Só verificado em PC; ver com mensagem real no aparelho.
- "busy" cru no login: já tratado (MainActivity ignora busy/working/pending).
- Ainda pendente de aparelho: tudo da lista anterior.

## Integracao 2026-12-15 (so PC)
Mescladas em briks-mobile: presenca 86ffe74, chat-voz 192a871, grupos 7128137+, ui-app (4 abas, fade da barra), stream d21a225. Testes JVM/render: BUILD SUCCESSFUL, 0 erros de render. 3 ABIs compilam. Nada testado no aparelho.

Integracao 2: mescladas mobile-voz 2108122 e mobile-grupos a92eb0e. Testes JVM/render OK, 3 ABIs OK; os 3 APKs contem lib/<abi>/libbriks_core.so (incl. armeabi-v7a; o script ja incluia v7a por padrao).
