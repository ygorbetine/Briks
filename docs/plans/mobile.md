# Briks mobile: plano (Android primeiro, iOS depois)

Escrito em 2026-12-13, a partir de `docs/PLANO-ESCALA.md` (item 4: "Mobile é decisivo para o público brasileiro"; item 7: "Decidir app mobile, Android primeiro"), `docs/plans/cui-nativo.md`, `docs/plans/paridade-electron-cui.md` e da leitura do `briks-core` em `briks-dev` (1.6.19).
Este documento é só plano: nenhum código de app foi escrito. Pontos marcados com **[conferir]** vêm de conhecimento geral ou de pesquisa na web e precisam ser revalidados antes de virar compromisso.

## 0. Resumo da recomendação

| Decisão | Recomendação |
|---|---|
| UI Android | **Kotlin + Jetpack Compose**, nativa, fina: só desenha estado e envia comandos |
| Core | **`briks-core` (Rust) reaproveitado como biblioteca `.so`**, ligado por **UniFFI** (bindings Kotlin gerados) com uma fachada pequena baseada no mesmo contrato JSON do IPC desktop |
| iOS | Mesmo core (`.a`/XCFramework) + UI SwiftUI. Decidir só depois do Android estar em beta (ver 1.5) |
| Chamada | WebRTC do core (webrtc-rs) em SFU **e** P2P, como no desktop; áudio por `cpal` (AAudio/Oboe) com modo de comunicação do Android |
| Segundo plano | Serviço em primeiro plano (`microphone`) durante a chamada; **FCM** só como "toque" para acordar o app (convite, DM, chamada), sem conteúdo |
| Primeira versão | Login, contatos/amigos, grupos e DM com texto, chamada de voz, **assistir** transmissão. Transmitir tela, câmera, overlay, sons e o resto ficam depois |
| Distribuição | **Play Store como canal principal** (teste fechado → aberto); APK direto só como canal de testadores. A verificação de desenvolvedor do Google já vale no Brasil, o que muda o argumento do "APK com auto-update" |
| Esforço | ~5 a 7 meses de calendário para um desenvolvedor, até beta aberto (seção 6) |

## Caminho rápido até um APK (prioridade pedida em 2026-12-13)

Stack firme, sem mais debate: **Kotlin + Jetpack Compose + `briks-core` como `.so` via `cargo-ndk`**. Para chegar a um APK instalável o mais cedo possível:

1. **APK de spike (dias):** `cargo ndk -t arm64-v8a build --release` do `briks-core`; app Compose mínimo que carrega o `.so`. Primeiro passa o spike da fase 0 (login Supabase, DataChannel com um PC, voz por `cpal`). Se `opus`/`ring` não compilarem, resolver aqui (NDK + CMake), antes de qualquer tela.
2. **Ponte mais barata:** em vez de UniFFI completo, o primeiro APK pode rodar o core **em processo** e falar com ele pelo **mesmo IPC TCP em 127.0.0.1 + JSON** que o desktop já usa (`ipc.rs`). Zero binding novo, a UI Kotlin usa um socket local. Migrar para a fachada UniFFI da seção 2.1 depois, sem mudar o contrato.
3. **Ordem do MVP rápido:** login → amigos → chat de texto → voz (com serviço em primeiro plano) → assistir. Push e Play Store entram depois; **o APK de testes é instalado direto** (adb ou "fontes desconhecidas") enquanto a conta de desenvolvedor e a Play não estão prontas.
4. **Atalhos aceitos no primeiro APK:** só `arm64-v8a`; assinatura de debug; H.264 por software (openh264); sem push, sem Telecom, sem anexos; protetor de segredos por Keystore é obrigatório (sem ele o histórico não grava).

## 1. Escolha da stack de UI

### 1.1 O que existe hoje e o que isso implica

- **UI atual:** ~26 mil linhas de C99 sobre a biblioteca CUI, em 66 arquivos; **61 incluem `windows.h`** (levantamento de `linux-port-levantamento.md`). Não há UI web: o Electron foi removido (`docs/architecture.md`, último commit com ele no branch `backup/electron-pre-cui`). Portanto **não existe nenhuma UI reaproveitável diretamente** para o celular; o que se reaproveita é o **core** e o **backend**.
- **Core:** `apps/desktop-cui/briks-core` (~26,4 mil linhas Rust) concentra tudo que não é pixel: contas Supabase (`accounts/`), sinalização Supabase Realtime (`realtime.rs`, `phoenix.rs`), malha P2P (`mesh.rs`), cliente LiveKit/SFU próprio sobre webrtc-rs (`sfu.rs`, `sfudata.rs`, `sfu_cfg.rs`), áudio Opus + AEC + RNNoise (`audio.rs`, `aec.rs`, depende de `nnnoiseless`), identidade ECDSA e chat assinado (`identity.rs`, `chat_events.rs`), histórico/caixa de saída cifrados (`history.rs`, `outbox.rs`, `atrest.rs`), grupos (`group_sync.rs`, `grouproster.rs`), anexos (`filetransfer.rs`, `sfufiles.rs`), sons (`sons.rs`). A UI conversa com ele por IPC local: TCP em 127.0.0.1, linhas JSON com `cmd`/`ev` e token no `hello` (`ipc.rs`).
- **Backend local** (`desktop-backend`, Axum + SQLite com migrations 0001–0010): guarda contas locais, mensagens, grupos e canais P2P. É um processo separado só no desktop; no celular a persistência precisa ser feita dentro do core (ver 2.3).
- **Supabase** (contas, perfil, presença/Realtime, funções `livekit-token` e `turn-credentials`): já é remoto e serve igual no celular.

Conclusão: a decisão de stack é, na prática, **"como escrevo uma UI nova de celular em cima de um core que já funciona"**. A melhor stack é a que torna a fronteira com o core mais barata e deixa o trabalho específico de plataforma (áudio, serviço, push, decodificação de vídeo) com a menor camada de ponte.

### 1.2 Opções

**A. Kotlin + Jetpack Compose + core Rust via UniFFI (recomendada)**

- Prós
  - Melhor integração com tudo que o app de chamada exige: serviço em primeiro plano, `AudioManager` (modo `MODE_IN_COMMUNICATION`, rota fone/alto-falante/Bluetooth), FCM, notificações de chamada, `ConnectionService`/Telecom, permissões, `MediaCodec`, `SurfaceView`. Tudo isso é API Kotlin/Java; em qualquer outra stack vira plugin nativo de qualquer jeito.
  - UniFFI gera bindings Kotlin tipados (e Swift para o iOS depois) a partir do mesmo crate Rust; funções `async` viram `suspend fun`.
  - Compose combina com o modelo "UI fina que renderiza estado e envia comandos", que já é o do CUI (`docs/plans/cui-nativo.md`: "A UI não fala WebRTC").
  - Melhor desempenho, tamanho e acessibilidade (TalkBack, teclado, IME, emoji) sem gambiarra. Acessibilidade é justamente uma limitação conhecida do CUI.
  - Linguagem adicional pequena: Kotlin entra ao lado de Rust, mas o C99 da UI desktop não precisa ser tocado.
- Contras
  - A UI é escrita **duas vezes** quando o iOS chegar (Compose + SwiftUI). Mitigação: a lógica fica no core Rust; a UI é fina.
  - JNA do UniFFI não chama `JNI_OnLoad`; crates que usam `ndk-context` (o `cpal`, via `oboe`/AAudio) precisam de inicialização manual **[conferir]** (achado na pesquisa; a mesma doc mostra o runtime tokio precisando anexar threads à JVM). É trabalho conhecido, não um bloqueio.
  - Mais uma toolchain (Gradle, NDK, cargo-ndk) no PC de desenvolvimento e no CI.

**B. Flutter + core Rust via `flutter_rust_bridge`**

- Prós: uma UI só para Android e iOS; boa fidelidade visual (parece com o glassmorfismo do CUI); `flutter_rust_bridge` é maduro; hot reload.
- Contras: **terceira linguagem (Dart)** para quem já mantém C e Rust; chamadas, serviço em primeiro plano, FCM, CallKit e `MediaCodec` exigem *platform channels* e código Kotlin/Swift de qualquer forma; vídeo decodificado precisa de textura externa (plugin próprio); biblioteca de componentes de chat/lista grande não é tão natural quanto Compose; acessibilidade e integração com sistema variam por plugin.
- Quando faria sentido: se o iOS tiver prioridade alta logo depois do Android e houver só uma pessoa para fazer UI. É a **alternativa nº 1**, não a recomendada.

**C. React Native (ou Expo)**

- Prós: ecossistema grande, UI em TypeScript.
- Contras: o Briks abandonou a pilha JS no desktop; as bibliotecas WebRTC do React Native trazem **libwebrtc própria**, duplicando o stack de mídia que o core já tem (e perdendo SFU, FEC, adaptação, identidade assinada, tudo o que está em Rust); ponte para o core Rust via módulos nativos (JSI/TurboModules) é trabalho a mais; serviço em primeiro plano e push também exigem módulos nativos. Pior encaixe.

**D. Tauri mobile**

- Prós: Rust no backend do app, UI em webview.
- Contras: não existe UI web hoje (seria escrever uma, em HTML/JS); Tauri mobile ainda tem ecossistema de plugins menor e menos maduro para áudio de chamada em segundo plano, serviço em primeiro plano e push **[conferir o estado atual]**; vídeo/áudio em webview acrescenta camadas. Já houve um experimento Tauri neste projeto (`experimento/tauri-nativo`, apagado em 2026-11-28) e a decisão foi seguir com UI nativa.

**E. Reaproveitar a CUI (C99)**

- Prós: mesma linguagem e biblioteca da UI desktop; em teoria, compartilharia temas e lógica de telas.
- Contras (decisivos): a CUI documentada suporta Windows, macOS e Linux (X11); **não há backend Android** (nenhuma menção na pesquisa, ver fontes ao fim) — portar significa escrever janela/EGL, entrada por toque, teclado virtual/IME, composição de texto, emoji, rolagem inercial, ciclo de vida do Android e acessibilidade dentro da biblioteca. Além disso, **61 de 66 arquivos da UI atual incluem `windows.h`** (mostrado pelo levantamento do porte Linux), e o layout é feito para mouse e janelas encaixáveis (`dock.c`, `drag_stack.c`), não para tela pequena com toque. É um projeto de pesquisa, não um app.
- Só vale reconsiderar se a CUI ganhar um backend Android por outro motivo.

### 1.3 Matriz resumida

| Critério | Compose + UniFFI | Flutter + FRB | React Native | Tauri mobile | CUI |
|---|---|---|---|---|---|
| Integração Android (serviço, áudio, FCM, Telecom) | **ótima** | boa (plugins) | média | fraca | inexistente |
| Reuso do core Rust | **alto** | alto | médio | alto | alto |
| Mídia sem duplicar stack | **sim** | sim | não (libwebrtc) | parcial | sim |
| UI compartilhada com iOS | não | **sim** | sim | sim | não |
| Linguagem nova para o mantenedor | Kotlin | Dart | TypeScript | HTML/JS | nenhuma |
| Risco técnico | **baixo** | médio | médio/alto | alto | muito alto |
| Acessibilidade/IME/emoji | **nativa** | boa | boa | boa | ausente |

### 1.4 Recomendação

**Kotlin + Jetpack Compose para o Android; `briks-core` como biblioteca nativa via UniFFI.** O que decide é: (1) chamada em segundo plano e push são o coração do produto e são 100% API Android; (2) o core já é o "motor", a UI é só estado e comandos; (3) menor risco. O custo (UI duplicada no iOS) é aceito porque o iOS vem depois e a UI é fina.

### 1.5 iOS (depois)

- O core compila para iOS (`aarch64-apple-ios`; webrtc-rs, `cpal` com CoreAudio, `rusqlite` bundled, `opus` são portáveis **[conferir no spike]**), com UniFFI gerando Swift.
- Para a UI do iOS há duas saídas, a decidir quando o Android estiver em beta: **SwiftUI nativa** (mais trabalho, melhor encaixe) ou **Compose Multiplatform** compartilhando a UI (menos trabalho, ponte UniFFI→Kotlin/Native mais delicada). Para manter essa porta aberta: **não colocar regra de negócio em Kotlin**; tudo que não for desenho vai para o core ou para a fachada Rust.
- iOS exige Mac, conta Apple Developer (paga), CallKit, PushKit/APNs e revisão da App Store. Não entra neste plano além de "não fechar a porta".

## 2. Como o core Rust e o WebRTC/SFU entram no app

### 2.1 Forma de integração: fachada UniFFI com o mesmo contrato do IPC

O IPC desktop (`ipc.rs`) já é um protocolo de comandos e eventos JSON, com centenas de comandos usados pela UI C (`core.c`, `rtc.c`). Reescrever isso como centenas de funções UniFFI seria caro e duplicaria a superfície.

Proposta: um módulo novo `mobile.rs` (ou crate `briks-mobile`, depois da decisão do dono) que expõe poucas funções UniFFI:

```text
Core.start(config)                 // pasta de dados, chaves (Keystore), URLs Supabase/LiveKit
Core.command(json) -> json         // mesmo contrato `cmd` do ipc.rs
Core.events() -> Flow<Event>       // mesmo contrato `ev`; vira Flow no Kotlin
Core.stop()
// interfaces de retorno (callback) implementadas em Kotlin:
SecretStore { seal(bytes), open(bytes) }          // Android Keystore
Platform    { audioRoute(), notify(...), ... }    // pequenas necessidades do sistema
```

Vantagens: (a) o desktop e o celular falam **o mesmo contrato**, então o que o core ganha no desktop aparece no celular sem nova ponte; (b) a camada Kotlin vira tipos de dados (`data class`/`sealed class`) em cima do JSON, com testes; (c) dá para testar o core no PC com o IPC TCP atual, sem Android. Se uma área ficar sensível (áudio de baixa latência, vídeo), ela ganha função UniFFI dedicada (`setMuted`, `setSpeaker`, `attachVideoSurface`).

**Isso é o que a sessão "Mobile: core Rust no Android" (já aberta em paralelo) deve implementar; este plano só define a fronteira.** Combinar com ela a lista exata abaixo.

### 2.2 O que do core compila no Android e o que não

| Área | Estado | Ação |
|---|---|---|
| `webrtc` 0.12 (ICE/DTLS/SRTP/DataChannel, Rust puro) | portável | usar como está; avaliar atualizar depois (risco já anotado em `cui-nativo.md`) |
| `opus` 0.3 | exige libopus (C) cross-compilada com o NDK | build via `cmake`/`cc` no `cargo-ndk`; testar no spike |
| `cpal` 0.15 | Android com AAudio/Oboe | funciona; precisa de `ndk-context` inicializado (JNA não chama `JNI_OnLoad`) e de modo de áudio de comunicação, ver 3.1 |
| `rusqlite` bundled, `argon2`, `chacha20poly1305`, `p256`, `bip39`, `ureq`, `tokio-tungstenite`/`rustls` | portáveis | sem mudança |
| `nnnoiseless` (RNNoise) e `aec.rs` (software) | Rust puro | usar; no Android avaliar AEC do sistema (3.1) |
| `livekit-protocol` + `sfu.rs` (cliente SFU próprio) | Rust puro sobre webrtc-rs | **funciona igual**: a mesma sinalização e as mesmas faixas |
| `openh264` (decodificador), `memmap2` | hoje em `[target.'cfg(windows)'.dependencies]` | mover para dependências gerais (como já previsto no porte Linux); só o **decodificador** é necessário no MVP |
| `windows-capture`, `mfenc.rs`, `gpuconv.rs`, `camera.rs`, `capture.rs`, `procaudio.rs`, `windows`/`windows-sys` | só Windows | `cfg(windows)` com stubs que devolvem "indisponível nesta plataforma"; fora do MVP |
| `accounts/store.rs` (DPAPI), `atrest.rs`, `history.rs`, `outbox.rs`, `attachq.rs` | usam DPAPI com `cfg(windows)`; **sem protetor, não gravam** (por regra do projeto) | implementar `Protector` com Android Keystore (AES-GCM) via callback Kotlin; sem isso o histórico não persiste |
| Pastas (`%APPDATA%\Briks-CUI`) | caminhos Windows em `ipc.rs`, `import.rs`, `netlog.rs`, `mesh.rs` | uma `data_dir()` única, recebida da fachada (`Context.filesDir`) |
| Vigia do processo pai, contadores de CPU/handles | Windows | no celular o core roda no mesmo processo; trocar por nada/`/proc` |
| `desktop-backend` (Axum/SQLite) | processo separado | **não vai para o celular** (ver 2.3) |
| Vídeo VP8/VP9 (`vpx`, feature opcional) | libvpx | fora do MVP; H.264 cobre |

Existe um levantamento análogo para Linux (`linux-port-levantamento.md`); a mesma refatoração (`data_dir()`, `cfg` nos módulos Windows, protetor de segredos, openh264 geral) serve aos dois alvos e deve ser **feita uma vez só** em conjunto com o porte Linux, para não divergir.

### 2.3 Persistência no celular

O desktop usa o sidecar `desktop-backend` (SQLite) para mensagens e grupos P2P; o core já tem `history.rs`/`outbox.rs` com linhas cifradas e `rusqlite`. No celular **não subir um servidor HTTP loopback**: é desperdício de bateria e superfície de ataque. Duas opções:

1. **Recomendada:** portar para dentro do core (módulo `store`) só o que o app móvel precisa do backend: mensagens/grupos/canais P2P (migrations 0002–0010), usando `rusqlite` com os mesmos esquemas. O Axum/`sqlx` não são necessários.
2. Embutir o crate do backend como biblioteca e chamar as rotas em processo (sem socket). Reutiliza mais código, mas arrasta `axum`/`sqlx` e o código de contas locais que o desktop só usa por legado.

Decidir no spike com base no tamanho do `.so` final (hoje o `briks-core.exe` do spike tinha 11 MB; o `.so` por ABI vai ficar parecido; usar só `arm64-v8a` e, se necessário, `armeabi-v7a`).

### 2.4 Contas, identidade e login social

- Supabase Auth continua igual (`accounts/supabase.rs`, PKCE). O **login social** hoje abre o navegador e espera o retorno em um servidor **loopback** (`accounts/loopback.rs`). No Android isso é trocado por **Custom Tabs + redirecionamento por link do app** (esquema `briks://auth` ou App Link verificado); o core continua gerando o PKCE e trocando o código. Mudança pequena, isolada em `accounts/`.
- A **identidade ECDSA** (`identity.rs`) é gerada no aparelho. Cada aparelho terá a sua, como no desktop já acontece entre PCs; o **backup cifrado na nuvem** do core (`backup.rs`, BIP39 + Argon2) é o caminho para levar identidade e grupos de um aparelho para outro (já decidido em `briks-decisoes-lancamento-cui`). Um mesmo usuário em dois aparelhos de **mesmo fingerprint** exige cuidado com a malha (mesma identidade presente duas vezes): tratar na fase de testes.
- Conta de menor de idade e demais regras de segurança de `PLANO-ESCALA.md` (item 4) valem igual e **são pré-requisito da Play Store** (seção 5).

### 2.5 Chamada em SFU e em P2P (regra do projeto: os dois modos)

Tudo que a chamada móvel fizer precisa funcionar nos dois modos; como o core já trata os dois com os mesmos tipos (`MeshEvent`/`MeshCmd`, `sfu.rs` e `mesh.rs`), a UI móvel não deve saber qual está em uso (só mostra o modo, como o diagnóstico do desktop).

Particularidades do celular:

- **Modo automático conservador:** o desktop deixa a malha P2P ir até 8 pessoas (padrão P2P, `briks-padrao-p2p-720p`). No celular a malha com muitos pares gasta upload, CPU e bateria; usar um limite menor de P2P (por exemplo, 4 pessoas com voz, valor a medir) e preferir o SFU acima disso ou em rede móvel. Isso não remove nenhum recurso do P2P: só muda o gatilho do automático.
- **Só voz no MVP:** áudio Opus (sem vídeo enviado). O SFU/P2P de voz já está coberto por testes do core (`tests_sfu.rs`, `tests_sala.rs`, `tests_netmodes.rs`), que podem ser reaproveitados como teste de contrato.
- **Troca de rede:** celular troca Wi-Fi ↔ 4G/5G o tempo todo. O core tem `robust.rs`, `netmode.rs` e reinício de ICE; é preciso um teste específico de "mudou a rede durante a chamada" (ICE restart) e reconexão do WebSocket do SFU (ver 4.4).
- **TURN:** redes móveis brasileiras têm CGNAT frequente; `turn-credentials` (Supabase) e o TURN próprio passam a ser essenciais, não opcionais. Medir a taxa de fallback para relay na fase de beta (custo de banda do TURN).

## 3. Segundo plano, push e permissões

### 3.1 Áudio de chamada em segundo plano

- **Serviço em primeiro plano** (`CallService`) iniciado quando a chamada começa, com notificação persistente (nome da sala, tempo, botões **Mutar** e **Desligar**). Android 14 exige tipo declarado: `android:foregroundServiceType="microphone"` com a permissão `FOREGROUND_SERVICE_MICROPHONE`, e a permissão `RECORD_AUDIO` concedida antes de iniciar o serviço; o app que mira o Android 14+ também precisa **declarar o tipo no Play Console** (página "Conteúdo do app") **[conferir o formulário atual]**. `phoneCall` é reservado a apps de telefonia/Telecom: considerar só se migrarmos para `ConnectionService` auto-gerenciado (ver 3.3).
- **Iniciar a partir do primeiro plano:** o Android bloqueia iniciar serviço com microfone a partir do segundo plano; por isso o serviço sobe quando o usuário toca em "Entrar na chamada" ou em "Atender" (toque na notificação), nunca sozinho.
- **Modo de áudio:** `AudioManager.MODE_IN_COMMUNICATION`, foco de áudio (`AUDIOFOCUS_GAIN_TRANSIENT`, com tratamento de interrupção por ligação), fonte de captura `VOICE_COMMUNICATION` (ativa AEC/NS/AGC do aparelho, que costuma ser melhor que software no celular). O core já tem AEC e RNNoise por software (`aec.rs`, `nnnoiseless`); usar **um ou outro**, nunca os dois empilhados, e medir. Rotas (fone com fio, Bluetooth SCO/LE Audio, alto-falante, auricular) são trabalho do Kotlin (`AudioManager`/`setCommunicationDevice`), avisando o core quando o dispositivo mudar.
- **Wake lock parcial** e `WifiLock` durante a chamada; economia de bateria dos fabricantes (Xiaomi, Samsung, Motorola…) mata serviços: incluir tela de orientação ("permitir execução em segundo plano") e medir em aparelhos populares no Brasil.
- **Ao fechar o app pelo recentes durante a chamada:** o serviço mantém a chamada; "Desligar" na notificação encerra serviço e core. Se o processo morrer, a chamada cai e o app mostra "chamada encerrada".

### 3.2 Push (FCM) para convites, mensagens e chamadas

O Briks é P2P: mensagens de DM e grupo **não ficam no servidor**. Entrega só acontece quando os dois lados estão online (por isso existem a caixa de saída `outbox.rs`, o `dmlink.rs` e a "batida" `knock`). O celular em repouso **não consegue manter** o WebSocket do Supabase Realtime aberto (Doze, restrições de rede). Logo o push **não carrega conteúdo**; ele é um **toque para acordar o app**:

1. O app registra um token FCM e envia ao Supabase (tabela nova, por exemplo `device_tokens`: usuário, aparelho, token, plataforma, última atualização; com RLS e remoção ao sair). **[Migration nova; aplicar só com autorização do dono.]**
2. Quando um evento precisa acordar alguém (pedido de amizade, convite de grupo, alguém tentando chamar/mandar DM e o destino está offline), uma **função do Supabase** (Edge Function) envia uma mensagem FCM de **dados com prioridade alta**, sem texto da conversa. As credenciais (conta de serviço do Firebase) ficam só em segredos do Supabase.
3. O app acorda, conecta ao Realtime/DataChannel, **recebe a entrega pelo canal P2P normal** (a caixa de saída do remetente reenvia) e então mostra a notificação local ("Nova mensagem de Marina"). Problema honesto: se o remetente também ficou offline, nada é entregue; isso é limitação do modelo P2P, já presente no desktop, e fica visível na interface ("será entregue quando vocês dois estiverem online").
4. **Privacidade:** o push só diz "tem algo novo" e o tipo; nada de texto, nome ou grupo no payload (o FCM passa pelos servidores do Google). Alinhado a LGPD/`PLANO-ESCALA.md`; descrever na política de privacidade.
5. Limitações: FCM de prioridade alta pode ser reduzido para apps que o usuário não abre; mensagens não entregues em aparelhos chineses sem serviços Google (Huawei sem GMS). Aceitar no MVP; **UnifiedPush/ntfy** como alternativa sem Google fica como ideia para depois.

Quem implementa o remetente do toque: precisa existir um ponto confiável que saiba "o destino está offline" — Supabase Presence já informa, então a função pode ser acionada pelo cliente remetente com o token de sessão dele (a função valida amizade/participação antes de enviar, e **limita taxa** para não virar spam; requisito de `PLANO-ESCALA.md`).

### 3.3 Chamada recebida

Fases:

1. **MVP:** notificação de alta importância ("Marina está te chamando", botões Atender/Recusar). Atender abre o app e inicia o serviço (3.1).
2. **Depois:** `ConnectionService` auto-gerenciado (Telecom) para integrar com Bluetooth/carro/relógio e tela de chamada em tela cheia. A permissão de tela cheia (`USE_FULL_SCREEN_INTENT`) é restrita a apps de chamada/alarme no Android 14+ e passa por declaração na Play Store **[conferir]**; só tentar depois que o fluxo básico estiver estável.

### 3.4 Permissões

| Permissão | Quando pedir | Observação |
|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE` | instalação | |
| `RECORD_AUDIO` (microfone) | ao entrar na primeira chamada, com tela explicando em português | também condiciona o serviço em primeiro plano |
| `POST_NOTIFICATIONS` (Android 13+) | depois do primeiro login, com contexto ("para avisar de chamadas e convites") | sem ela, não há aviso de chamada |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` | instalação (declarada) | ver 3.1 |
| `WAKE_LOCK` | instalação | |
| `BLUETOOTH_CONNECT` (Android 12+) | ao usar fone Bluetooth | |
| Ignorar otimização de bateria | opcional, só por orientação (não pedir direto: a Play restringe `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) | |
| Câmera, `MediaProjection`, `READ_MEDIA_*` | **fora do MVP** | tela e câmera entram nas fases pós-MVP |

Tela de privacidade/segurança com o texto das permissões em português, coerente com "textos do app em português".

## 4. Escopo da primeira versão enxuta e o que fica para depois

### 4.1 Entra no MVP (versão "0.1 mobile")

Todas as telas em português, em modo claro/escuro, em retrato; navegação inferior com **Conversas**, **Amigos**, **Chamadas** e **Perfil**.

1. **Login e conta:** e-mail/senha, Google (Custom Tabs), cadastro com verificação, redefinir senha, escolha de nick/`@`; verificação de idade como no desktop (requisito de `PLANO-ESCALA.md`). Aviso de termos e privacidade.
2. **Contatos:** lista de amigos com presença (online/ausente), pedido e aceite de amizade por `@nick`, remover/bloquear/denunciar (a denúncia já existe: migration 0013).
3. **Chat:** DM e grupos com texto; envio/recebimento com ACK e caixa de saída, histórico, não lidas, resposta/edição/exclusão/reações **só o que já está estável no core** (priorizar texto e respostas; o resto na seguinte). Anexos de imagem pequenos podem entrar se `attachq.rs` portar sem esforço; senão ficam depois.
4. **Chamada de voz:** entrar na sala do grupo e chamar um amigo (chamada individual, `dmcall.c` no desktop), lista de quem está falando com indicação de fala, mutar/ensurdecer, alto-falante/fone/Bluetooth, volume por pessoa se barato, **SFU e P2P** (modo automático; ver 2.5), serviço em primeiro plano, notificação de chamada.
5. **Assistir transmissão:** na sala, mostrar as transmissões ativas e permitir assistir (vídeo H.264 recebido, com áudio da transmissão), com controles de volume e sair. Recebe tanto de SFU quanto de P2P. Escolher qualidade/camada é opcional; começar com o que o core entregar.
6. **Notificações push (FCM)** para pedido de amizade, convite de grupo, DM e chamada (3.2).
7. **Configurações mínimas:** microfone/saída, notificações, tema, sair, apagar conta/dados (requisito de LGPD e da Play Store), versão e envio de relatório de erro.
8. **Atualização:** pela loja (ou verificação própria no canal de testadores; ver seção 5).

### 4.2 Fica para depois (ordem sugerida)

1. **Transmitir tela** (`MediaProjection`, serviço `mediaProjection`, Android 14 exige o consentimento a cada captura e tipo de serviço próprio; encoder por `MediaCodec` em hardware; **tem de funcionar em SFU e P2P**). Pedido do usuário: fica para depois do MVP.
2. **Câmera** (envio de vídeo) e visualização em grade.
3. **Painel de sons / soundboard**, anotações nas transmissões, Board da sala, overlay (no celular, Picture-in-Picture para a transmissão no lugar do overlay).
4. **Áudio por aplicativo / seletor de canal de áudio** (conceito de desktop; no Android a captura de áudio de outros apps é restrita, `AudioPlaybackCapture`).
5. Status personalizado, temas avançados, Modo Jogo, atalhos globais (não se aplicam ao celular).
6. Chamada integrada ao Telecom (`ConnectionService`), widgets, atalhos de contato, relógio.
7. Tablets e dobráveis (layouts adaptativos), modo paisagem para assistir.
8. iOS.

### 4.3 Decisões de produto para a tela pequena

- **Sala/grupo no celular:** a UI desktop de painéis encaixáveis, trilho e hub **não se transporta**. A navegação é por pilha de telas (lista → conversa → chamada). O paralelo com `paridade-electron-cui.md`: a paridade móvel é de **funções** (contas, amigos, grupos, chat, chamada, assistir), não de layout.
- **Modo Call e Transmissão** (decisão antiga: a chamada abre sem exibir transmissões e assistir exige o modo Transmissão): manter o conceito. No celular, a tela da chamada mostra uma faixa "N transmissões" e **assistir é opt-in**, o que também poupa banda/bateria.

### 4.4 Ciclo de vida e rede (riscos transversais do MVP)

- App em segundo plano **sem chamada**: o core fica "parado" (sem Realtime ativo) para poupar bateria; o push acorda. Ao voltar ao primeiro plano, reconecta e sincroniza (grupos, presença, caixa de saída).
- Perder rede/trocar rede: backoff, reconexão do Realtime e do WebSocket do SFU, `ICE restart`. A conectividade deve ser observada por `ConnectivityManager` e informada ao core (sinal "rede mudou").
- Economia de dados: respeitar "modo economia" do Android para não baixar anexos grandes automaticamente.

## 5. Distribuição e riscos

### 5.1 Opções

**A. Play Store (recomendada como canal principal)**

- Prós: instalação por qualquer pessoa sem configurar "fontes desconhecidas"; atualização automática e confiável; verificação de desenvolvedor já atendida; FCM e serviços do Google sem atrito; confiança do público (importante para o "Discord do Brasil" e para apoio público de `PLANO-ESCALA.md`).
- Contras/requisitos: conta de desenvolvedor (taxa única de ~US$ 25 **[conferir]**); contas pessoais novas passam por **teste fechado mínimo com número de testadores por período** antes da produção **[conferir os números atuais]**; formulário de **segurança de dados**, política de privacidade pública, declaração de **tipo de serviço em primeiro plano**, classificação etária e **política para apps com conteúdo gerado por usuário** (precisa de denúncia, bloqueio e moderação, que o Briks já tem em parte — ligar com o item "Moderação" de `PLANO-ESCALA.md` seção 4), exclusão de conta dentro do app e por link web. Revisão pode recusar por conteúdo gerado por usuário sem moderação suficiente ou por menores sem proteção adequada. Empresa constituída (CNPJ) ajuda e pode ser exigida para conta "organização" **[conferir]**; ver `PLANO-ESCALA.md` seção 6.

**B. APK direto (site/GitHub) com auto-update próprio**

- Como no Windows: o core/app verifica uma versão, baixa o APK, valida assinatura/hash e dispara o instalador do sistema.
- Prós: sem revisão, sem taxa, controle total da cadência.
- Contras: o usuário precisa liberar "instalar apps desconhecidos" para o Briks; **não há atualização silenciosa** para app comum (cada atualização pede confirmação do usuário; o Android 14 oferece `setRequestUpdateOwnership` para melhorar isso **[conferir]**); o Play Protect avisa sobre apps de fora da loja; **verificação de desenvolvedor do Google**: segundo o blog oficial e a ajuda do Play Console, em **30/09/2026 passou a valer no Brasil** (e Indonésia, Singapura e Tailândia) a exigência de que apps instalados e atualizados em aparelhos certificados sejam de desenvolvedor registrado, **inclusive fora da Play**; apps sem registro só instalam por `adb` ou por um fluxo avançado com atrito (fontes ao fim). Em 2027 a regra deve se estender ao mundo todo. Ou seja: **registrar o desenvolvedor no Android Developer Console é obrigatório de qualquer jeito, para os dois canais**. Isso derruba a ideia de que o APK direto é "o caminho sem burocracia".

**C. Outras lojas** (Galaxy Store, Xiaomi GetApps, F-Droid, Aptoide): possíveis depois; o F-Droid combina com o código aberto (AGPL) mas não aceita dependência de FCM e serviços proprietários do Google; considerar uma variante sem FCM (UnifiedPush) só se houver demanda.

### 5.2 Recomendação de distribuição

1. **Já na fase de spike:** registrar a conta no Android Developer Console (resolve verificação de desenvolvedor e Play de uma vez). Decisão do dono: conta pessoal agora ou aguardar o CNPJ (a conta e o nome do desenvolvedor ficam amarrados à entidade; conferir como migrar depois).
2. **Canal de testadores:** Play **teste interno/fechado** (e-mail dos testadores; até centenas de contas) em vez de APK solto. APK direto só para o próprio desenvolvedor e para aparelhos sem GMS.
3. **Produção:** Play Store; acrescentar o APK no GitHub Releases (assinado com a mesma chave) para quem não usa a Play, **só depois** do canal principal estável e **sem prometer auto-update** nele.
4. Assinatura: usar **Play App Signing**; guardar a chave de upload offline. Mesma regra de sempre do projeto: **build, tag, release e envio à loja só com autorização explícita do dono** (`briks-nao-publicar-sem-autorizar`).
5. Atualização forçada: o servidor (Supabase) publica "versão mínima"; o app mostra tela de atualização obrigatória quando o protocolo muda (o core já anuncia versão e capacidades nos handshakes, `docs/architecture.md`).

### 5.3 Riscos principais

| Risco | Impacto | Mitigação |
|---|---|---|
| Entrega P2P offline (sem peer online não há entrega) | alto: celular passa muito tempo em repouso e o modelo "cada um guarda o seu" vai parecer app quebrado ("a mensagem não chegou") | produto honesto na UI ("pendente até os dois ficarem online"); push como toque; avaliar, **depois** do MVP, relé cifrado de mensagens offline (decisão de arquitetura do dono, não deste plano) |
| Bateria e processos mortos por fabricantes | chamada cai em segundo plano | serviço em primeiro plano correto, orientação ao usuário, testes em Xiaomi/Samsung/Motorola |
| Eco, ruído e latência de áudio em aparelhos baratos | qualidade de voz ruim | usar `VOICE_COMMUNICATION` + AEC do sistema; medir RNNoise; testar em 5+ aparelhos populares |
| Decodificação H.264 por software (openh264) é pesada | calor/bateria ao assistir | fase própria para `MediaCodec` em hardware com saída direta em `Surface`; limitar a 720p no celular |
| webrtc-rs 0.12 menos maduro que a libwebrtc (já era risco do CUI) | compatibilidade e estabilidade, sobretudo em redes móveis e IPv6 | testar cedo (spike), TURN próprio; atualizar a versão do crate é decisão separada |
| CGNAT e redes móveis | muitas chamadas caem em relay | TURN próprio no Brasil; medir % de relay |
| Regras da Play (conteúdo gerado por usuário, menores, tipos de serviço) | recusa ou suspensão | cumprir antes: denúncia, bloqueio, exclusão de conta, verificação de idade, política de privacidade |
| Verificação de desenvolvedor e distribuição fora da Play | distribuição pelo GitHub fica difícil | registrar desenvolvedor; Play como principal |
| Uma pessoa só para tudo (`PLANO-ESCALA.md` seção 8) | prazos longos | MVP bem enxuto; reaproveitar o core; automatizar CI de build do `.so` |
| Duplicar a UI no iOS | custo | manter a UI fina; avaliar Compose Multiplatform/Flutter só na hora |
| Custo de banda do SFU/TURN com mais usuários | orçamento (modelo por doação) | padrão P2P/automático, limites de qualidade no celular (voz primeiro, vídeo 720p), SFU próprio em VPS (`briks-sfu-proprio-vps`) |

## 6. Fases com estimativa de esforço

Estimativas em **semanas de trabalho de um desenvolvedor** (com assistência de IA); intervalos refletem o quanto o spike pode surpreender. Não incluem tempo de espera de revisão da loja.

| Fase | Entrega | Esforço | Gatilho/critério de pronto |
|---|---|---|---|
| **0. Spike técnico** | `briks-core` compilando para `aarch64-linux-android` com `cargo-ndk`; app mínimo Compose carrega o `.so`, faz login Supabase, abre DataChannel com um desktop, toca/capta áudio com `cpal` e entra numa sala SFU | 2 a 3 | conversa com um PC por P2P e SFU; voz nos dois sentidos; lista de problemas de build (opus, ring, `ndk-context`) |
| **1. Core portável** | refatoração comum (Android + Linux): `data_dir()`, `cfg(windows)` com stubs, `Protector` por Keystore, openh264 geral, fachada UniFFI (`mobile.rs`), CI que gera `.so`/bindings, testes do core rodando no PC | 3 a 4 (em paralelo com a sessão "Mobile: core Rust no Android") | `cargo test` passa para o desktop e o alvo Android compila; histórico persiste cifrado no aparelho |
| **2. Casca do app + contas + contatos + chat** | login, navegação, amigos, DM e grupos com texto, não lidas, tema | 5 a 7 | usar o app por dias com 2 PCs e 2 celulares, sem perder mensagem entre aparelhos online |
| **3. Chamada de voz** | entrar/sair, mutar/ensurdecer, rotas de áudio, serviço em primeiro plano, SFU e P2P, troca de rede, notificação de chamada | 4 a 6 | chamada de 30+ min com tela apagada e troca Wi-Fi↔4G sem queda; testada em SFU **e** P2P |
| **4. Push** | tabela de tokens (migration), função FCM, toque para acordar, notificações locais, chamada recebida | 3 a 4 | convite/DM/chamada acordam o app em repouso (Doze) em 3+ marcas de aparelho |
| **5. Assistir transmissão** | lista de transmissões na sala, vídeo H.264 por software; depois `MediaCodec` em hardware, PiP, áudio da transmissão, SFU e P2P | 3 a 5 | assistir 20 min a 720p sem esquentar demais; funciona nos dois modos |
| **6. Endurecer e lançar beta** | exclusão de conta, denúncia/bloqueio, política de privacidade, formulário de segurança de dados, ícone/capturas, teste fechado, correções, métricas sem dados pessoais, Play | 3 a 4 | atender requisitos da Play; 20+ testadores usando por 14 dias **[conferir o número exigido atualmente]** |
| **Total até beta aberto** | | **~23 a 33 semanas (5 a 7 meses)** | |
| **7. Pós-MVP** | transmitir tela (MediaProjection + MediaCodec, SFU e P2P), câmera, sons, Telecom, tablets | 4 a 6 por item grande | |
| **8. iOS** | UI SwiftUI (ou Compose Multiplatform), CallKit/PushKit, App Store | 8 a 12 | depois do Android estável e de decisão do dono |

Ordem recomendada e porquê: spike antes de qualquer tela (para descobrir cedo se `webrtc-rs`, `opus` e o áudio funcionam no Android); chamada **antes** de push (o produto vive de chamada, e push depende do serviço e do ciclo de vida já resolvidos); assistir por último no MVP porque envolve decodificação de vídeo, a parte mais cara de energia.

## Visão do usuário (registrada em 2026-12-14, ainda NÃO implementada)

> A mesma conta no PC e no celular deve ficar conectada como no WhatsApp: conversas e grupos iguais nos dois aparelhos, sincronizando entre eles, e funcionalidades o mais parecidas possível com o desktop.

**Ponto de partida (código atual).** Grupos e mensagens são só locais: `p2p_groups` fica no SQLite local (`%APPDATA%\Briks-CUI`), com snapshot assinado pelo dono; não há dados de grupo nem histórico no Supabase (só `friends`, presença, perfil, chaves públicas e o backup cifrado das chaves). Por isso um segundo aparelho começa vazio, mesmo na mesma conta (o grupo UFFCraft sumindo ao trocar de PC já mostrou isso).

**Opções**

| | A. Tabela `account_groups` + histórico cifrado na nuvem | B. Sincronização entre aparelhos online, cifrada ponta a ponta | C. Híbrida (recomendada) |
|---|---|---|---|
| Como | Nova migração: grupos da conta (snapshot assinado) e blobs de mensagens cifrados com uma chave da conta guardada no backup existente. Qualquer aparelho baixa ao entrar. | Os aparelhos da mesma conta (`profile_keys`) trocam grupos e histórico direto, por P2P/relay, só quando ambos estão online. | A para grupos/membros/configurações (pequeno, muda pouco, precisa existir mesmo com os aparelhos desligados); B (ou A com TTL curto) para histórico de mensagens. |
| Prós | Aparelho novo já abre com tudo; funciona com o outro aparelho desligado; implementação previsível; também resolve o caso "grupo sumiu". | Nenhum dado de conversa no servidor; coerente com o desenho "sem servidor" e com a privacidade já prometida. | Resolve o caso real (grupos sempre aparecem) sem pôr conversas no servidor. |
| Contras | Passa a haver dados de grupo no servidor (mesmo cifrados, há metadados: tamanho, horários); muda a promessa de privacidade; custo de armazenamento e migração; gestão de chave por aparelho. | O aparelho novo só recebe histórico quando o antigo estiver ligado e na rede; mais lógica de reconciliação (conflitos, ordem, apagados); P2P entre celular e PC precisa de NAT/relay. | Duas camadas para manter; ainda é preciso decidir o que é "grupo" na nuvem. |
| Esforço | Médio (migração + RPC + cliente), risco baixo. | Alto (protocolo de sync, merge, testes de rede). | Médio-alto, entregável em duas fases. |

**Recomendação.** Fase 1: `account_groups` (apenas grupos e membros, snapshot assinado pelo dono, mais lista de mensagens fixadas se existir), usando a chave de conta que o backup já cifra. Fase 2: histórico de mensagens por sincronização entre aparelhos (B), com cifra ponta a ponta e janela limitada (ex.: últimos 30 dias), e só depois, se fizer falta, histórico cifrado na nuvem. Funcionalidades do mobile devem seguir a paridade do desktop (`docs/plans/paridade-electron-cui.md`), começando por chat, grupos e chamadas de voz; transmissão fica depois.

**Decisão necessária do dono do projeto:** aceitar dados de grupo (cifrados) no servidor (opção A/C) ou manter tudo só entre aparelhos (opção B); e a janela de histórico que deve sincronizar. Nada disso será implementado sem esse ok.

## 7. Itens abertos para outras sessões e arquivos

- **Sessão "Mobile: core Rust no Android"** (em andamento): implementa a fase 0/1. Contrato desejado: fachada UniFFI `Core.start/command/events/stop`, `SecretStore` por callback, `data_dir()` único, mesma superfície de `cmd`/`ev` do `ipc.rs`. Alinhar com o porte Linux (`linux-port-levantamento.md`) para uma refatoração única.
- **Backend/Supabase novo (precisa de autorização):** tabela `device_tokens` + RLS; função de push FCM; endpoint de "versão mínima"; opcionalmente, relé de mensagens offline (decisão de produto). Nenhuma migration deve ser aplicada em produção sem o ok do dono.
- **Contas e conformidade:** registro no Android Developer Console; política de privacidade pública; texto de exclusão de conta; formulário de segurança de dados.

## 8. Decisões que dependem do dono do projeto

1. **Stack:** confirmar Kotlin + Compose + core Rust via UniFFI (recomendado), ou preferir Flutter (uma UI para Android e iOS, ao custo de uma terceira linguagem e de mais plugins nativos)?
2. **Prioridade do iOS:** se o iOS precisa chegar poucos meses depois do Android, vale reavaliar Flutter ou Compose Multiplatform agora; senão, SwiftUI depois.
3. **Distribuição:** Play Store como canal principal (recomendado) com teste fechado; conta de desenvolvedor **pessoal agora** ou esperar o CNPJ? E aceitar publicar também o APK no GitHub, sem auto-update?
4. **Entrega offline:** aceitar a limitação do P2P no celular (mensagem só chega com os dois online, push só "toca") ou projetar, depois do MVP, um relé cifrado de mensagens offline?
5. **Push/FCM:** aprovar o uso do Firebase Cloud Messaging (dependência do Google, payload sem conteúdo) e a criação da tabela/função no Supabase de produção.
6. **Escopo do MVP:** confirmar a lista da seção 4.1 (voz e assistir, sem transmitir tela; anexos e reações só se baratos).
7. **Limite do modo automático no celular** (P2P até quantas pessoas?) e se o padrão em rede móvel deve ser SFU, considerando o custo do SFU (`PLANO-ESCALA.md`).
8. **Moderação e idade:** o MVP móvel só vai para a Play depois de denúncia/bloqueio/verificação de idade/exclusão de conta estarem prontos; aceitar isso como pré-requisito (e o atraso que isso pode causar).
9. **Aparelhos de teste:** ter pelo menos 2 aparelhos Android reais de marcas diferentes (de preferência um popular de entrada, ex.: Samsung A ou Redmi) para áudio, bateria e push.

## Fontes consultadas (pesquisa na web, 2026-12-13)

- CUI (biblioteca C99): sem menção a Android; Windows/macOS/Linux — [releases do yappologistic/CUI](https://newreleases.io/project/github/yappologistic/CUI/release/v1.3.0).
- Tipos de serviço em primeiro plano e declaração na Play Console — [developer.android.com: Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types), [Ajuda do Play Console](https://support.google.com/googleplay/android-developer/answer/13392821).
- Verificação de desenvolvedor (Brasil, 30/09/2026) — [Android Developers: Android developer verification](https://developer.android.com/developer-verification/guides), [Understanding Android developer verification](https://support.google.com/android-developer-console/answer/16561738), [Android Authority sobre a primeira onda](https://androidauthority.com/android-sideloading-developer-verification-first-wave-rollout-3717921).
- UniFFI com Kotlin, async e tokio no Android, cargo-ndk, aviso sobre JNA/`JNI_OnLoad` e `ndk-context` — [guia Gradle do UniFFI](https://mozilla.github.io/uniffi-rs/latest/kotlin/gradle.html), [Gobley](https://github.com/ovitrif/gobley), [jffi](https://docs.rs/crate/jffi/0.4.25).
