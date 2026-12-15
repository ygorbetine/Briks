# Briks Mobile: compatibilidade (branch `mobile-compat`)

## Resumo
- **ABIs:** `arm64-v8a`, `armeabi-v7a` (32 bits, novo) e `x86_64` (emulador/Chromebook).
- **minSdk 24** (Android 7.0), antes 26. targetSdk 34.
- **Tamanho:** APK por ABI + universal; core com `opt-level=s` + LTO fat (`-SmallCore`).
- **Telas:** conteúdo rola, largura máx. 640dp, `resizeableActivity`, sem recriar a Activity ao girar/redimensionar.
- **Modo econômico** automático em aparelho fraco. **Sem Play Services** (não há dependência).

## Build
```powershell
powershell -ExecutionPolicy Bypass -File apps\mobile\build-android.ps1 -SmallCore -Bundle -TargetDir C:\Users\YgorM\briks-mobile-target
# -Abis armeabi-v7a   (só 32 bits)    -Bundle (gera também o AAB)    -SmallCore (menor)
```
Requer `rustup target add armv7-linux-androideabi`. Saída: `app\build\outputs\apk\debug\app-<abi>-debug.apk`, `app-universal-debug.apk` e `outputs\bundle\debug\app-debug.aab`.

## Tamanhos medidos (debug, build 2026-12-14)
| Artefato | Tamanho |
|---|---|
| APK arm64-v8a | 8,3 MB |
| APK armeabi-v7a | 7,6 MB |
| APK x86_64 | 8,8 MB |
| APK universal (3 ABIs) | 22,0 MB |
| AAB (debug, 3 ABIs) | 20,6 MB (a loja entrega só o ABI do aparelho) |
| `libbriks_core.so` arm64 / armv7 / x86_64 (`-SmallCore`, strip) | 12,8 / 9,5 / 14,2 MB |
| `libbriks_core.so` arm64, perfil padrão (`opt-level=3`, LTO thin) | 21 MB (não stripado no target dir) |
| `libbriks_core.so` arm64, `opt-level=z`+fat+`panic=abort` (experimento) | 9,3 MB (descartado: `panic=abort` derruba o app em qualquer pânico) |

O APK de cada ABI é bem menor que os `.so` porque o APK é comprimido. Distribuição recomendada: AAB na Play Store (a loja entrega só o ABI do aparelho); fora da loja, APK por ABI.
`opt-level=s` custa algum desempenho em código Rust puro (RNNoise/nnnoiseless, imagem); Opus/openh264/libvpx são C/C++ e não mudam. **Não medido:** impacto de CPU do `-SmallCore` em aparelho real. Se houver engasgo de áudio, use o perfil padrão (omita `-SmallCore`).

## 32 bits (armeabi-v7a)
O core compilou sem alterações de código para `armv7-linux-androideabi` (ring, opus, rusqlite bundled, webrtc-rs, cpal/oboe, openh264). Nenhum `cfg` foi necessário; os atomics de 64 bits usados compilaram. **Não testado em execução** (não há aparelho 32 bits aqui; o SM-S731B é 64 bits). Roteiro: instalar `app-armeabi-v7a-debug.apk` num aparelho 32 bits (ou emulador `armeabi-v7a` do Firebase Test Lab), entrar numa sala e conferir áudio nos dois sentidos. Risco principal: atomics de 64 bits em `AtomicU64` (alinhamento) e desempenho do codificador de vídeo.

## Versão do Android (minSdk 24)
Revisão estática das APIs usadas:
- Sem serviço em primeiro plano, sem notificações, sem Credential Manager: nada a adaptar. (Consequência: com a tela apagada/Doze o Android pode suspender o app; chamada em segundo plano exigirá um serviço em primeiro plano `microphone` no futuro.)
- `checkSelfPermission`/`requestPermissions` (API 23), `android.system.Os.setenv` (API 21), `ActivityManager.isLowRamDevice` (API 19): OK.
- TLS/certificados: o core usa `rustls` com `webpki-roots` (raízes embutidas), então não depende do repositório de certificados do Android 7 (que só tem a raiz ISRG Root X1 do Let's Encrypt a partir do 7.1.1). O navegador do login OAuth usa o do sistema.
- Ícone adaptativo só em `mipmap-anydpi-v26`; abaixo disso usa os PNG `mipmap-*dpi` já existentes.
- O NDK 27 exige API >= 21; sem problema.
**Não testado em Android 7/8** (sem aparelho/emulador). Roteiro: emulador API 24 (`sdkmanager "system-images;android-24;google_apis;x86_64"`) ou Firebase Test Lab.

## Telas
- Manifest: `resizeableActivity="true"`, `configChanges` (orientação, tamanho, densidade, fonte, UI mode, teclado), então girar/dobrar/redimensionar não reinicia a sala. `MainActivity.onConfigurationChanged` só remonta a tela para recalcular a largura.
- Tela inicial dentro de `ScrollView` (320dp de largura e paisagem baixa não cortam botões); coluna centralizada com máx. 640dp em tablets/dobráveis.
- Recortes/notch/barras/teclado: `MainActivity.applyInsets` (usado por `col()`, ou seja, telas inicial e de conversa) soma barras do sistema, `displayCutout` e IME ao padding. Com targetSdk 34 os insets chegam zerados (o sistema já reserva as barras); com targetSdk 35+ (edge-to-edge obrigatório) o conteúdo já fica fora das barras. Compila; não visto em aparelho. O login (`LoginScreen.kt`) precisa de tratamento equivalente pela sessão dona dele antes de subir o targetSdk para 35.
- A tela de login é da outra sessão (`LoginScreen.kt`): não foi alterada nem validada aqui.
**Validação com `wm size`/`wm density`: NÃO feita** (o aparelho estava em uso pela sessão Briks Mobile). Roteiro:
```powershell
adb -s RXGL108ETPH shell wm size 720x1280; adb -s RXGL108ETPH shell wm density 320   # ~360dp
adb -s RXGL108ETPH shell wm size 480x800;  adb -s RXGL108ETPH shell wm density 240   # 320dp
adb -s RXGL108ETPH shell wm size 1600x2560; adb -s RXGL108ETPH shell wm density 320  # tablet
adb -s RXGL108ETPH exec-out screencap -p > tela.png
adb -s RXGL108ETPH shell wm size reset; adb -s RXGL108ETPH shell wm density reset
```
Conferir: textos cortados, botões "Direto (P2P)/Servidor (SFU)" em 320dp, rotação com a sala aberta.

## Aparelhos de entrada (modo econômico)
`Core.start` liga `BRIKS_LOW_END=1` se `isLowRamDevice`, RAM total <= 3 GB ou <= 4 núcleos. Efeito no core: Opus a 20 kbps (em vez de 32) com complexidade 4, e runtime do tokio com 2 threads. A lista de amigos não cria mais um `ScrollView` aninhado. **Não medido:** CPU/memória numa sala (`adb shell dumpsys meminfo app.briks.mobile`, `adb shell top -H -n 1 | findstr briks`). Roteiro: entrar numa sala com 2 pessoas por 5 min e registrar PSS e % CPU.

## Sem serviços do Google (Huawei etc.)
O app não depende do Play Services: não há `gms`/`firebase` no Gradle, nem FCM, nem Play Integrity. O login por e-mail e o OAuth pelo navegador funcionam sem ele (`account.open_url` abre o navegador do sistema; se não houver navegador, mostra aviso). O login Google **nativo** (outra sessão) precisa manter o fallback pelo navegador quando `GoogleApiAvailability` não estiver disponível. Não testado em aparelho Huawei/HMS.

## Matriz
| Item | Suportado | Testado |
|---|---|---|
| arm64-v8a | sim | build; execução só pela sessão Briks Mobile (SM-S731B, Android 14) |
| armeabi-v7a | sim (compila, APK gerado) | não executado |
| x86_64 | sim | só build |
| Android 7.0-7.1 (API 24-25) | sim (revisão estática) | não |
| Android 8-13 | sim | não |
| Android 14 | sim | sim (SM-S731B, outra sessão) |
| Android 15+ (edge-to-edge) | parcial (targetSdk 34 evita o problema) | não |
| 320dp, tablets, dobráveis | layout rola e limita largura | não (roteiro acima) |
| Aparelho sem Google | sim (sem dependência) | não |

## Testar em outros aparelhos
- **Firebase Test Lab** (Robo test, sem script): enviar o AAB ou o APK por ABI; escolher aparelhos 32 bits (ex.: Android 7/8 de entrada), tablet e dobrável; ver capturas e o logcat.
- **Outro celular:** `adb install -r app-armeabi-v7a-debug.apk` (ou o do ABI do aparelho; `adb shell getprop ro.product.cpu.abilist` mostra o ABI). Abrir, entrar, entrar numa sala, girar a tela, alternar claro/escuro e tamanho de fonte máximo.

## Testes do core no host
Alteração no core desktop: só `audio.rs` (bitrate/complexidade do Opus sob `BRIKS_LOW_END=1`; sem a variável nada muda). Rodei `cargo test --release audio:: -- --test-threads=1` (com `CMAKE_POLICY_VERSION_MINIMUM=3.5`, necessário com o CMake atual): **28 passaram, 0 falharam, 1 ignorado**. A suíte completa **não** foi rodada: neste branch ainda não existe `scripts/testes-core.ps1`/o modo seguro de `cfg!(test)` (ver `docs/plans/bsod-analise.md`), e o `cargo test` completo abre codificadores de GPU. Rodar a suíte completa depois de mesclar com a linha principal, usando o script seguro.

Atualização: suíte segura parcial. Com as variáveis do modo seguro (`BRIKS_ENCODER=mf-soft BRIKS_DECODER=openh264 BRIKS_CONVERT=cpu BRIKS_PROBE_NOHW=1`, `--test-threads=2`, prazo 900 s) rodei os filtros `tests_dm tests_netmodes tests_sons tests_hybrid tests_rede`: **9 passaram, 0 falharam, 4 ignorados**. O `scripts/testes-core.ps1` do briks-dev depende de `lib\seguranca.ps1` e de `cfg!(test)` em `video.rs`, ausentes neste branch, então não foi copiado.

## Pendente (aparelho desconectado em 2026-12-14)
Nenhum teste em aparelho foi feito por esta frente: execução em 32 bits (`armeabi-v7a`), Android 7/8, `wm size`/`wm density` (320dp, tablet, paisagem), CPU/memória em sala, modo econômico em uso, insets/recorte e login sem Play Services. Seguir os roteiros acima quando houver aparelho ou Firebase Test Lab. Obs.: a `MainActivity` do `mobile-compat` foi substituída na mesclagem pela tela da `mobile-ui-app`; o tratamento de insets/rolagem/largura máxima precisa ser reconferido nessa tela nova.
