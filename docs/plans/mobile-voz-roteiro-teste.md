# Roteiro de teste no aparelho — voz nos canais de grupo (branch `mobile-voz`)

Pré-requisitos: celular com depuração USB; desktop de teste (`briks-sync-target\Briks`) com a mesma conta e o grupo UFFCraft; celular já ligado ao PC (QR). APK: `apps\mobile\android-shell\app\build\outputs\apk\debug\app-arm64-v8a-debug.apk`.

```powershell
$adb='A:\android-sdk\platform-tools\adb.exe'
& $adb -s RXGL108ETPH install -r apps\mobile\android-shell\app\build\outputs\apk\debug\app-arm64-v8a-debug.apk
& $adb -s RXGL108ETPH logcat -c
& $adb -s RXGL108ETPH logcat -s briks-core:* AndroidRuntime:E | Select-String 'sfu|room|roster|peer|erro'
```

| # | Passo | O que esperar |
|---|---|---|
| 1 | Abrir o app, aba **Grupos** > UFFCraft > aba **Membros** | Seção "Canais de voz" com os 3 canais do PC; cada um mostra "Ninguém na sala" ou os nomes de quem está. |
| 2 | No PC, entrar num canal de voz | Em até ~2 s o celular lista o nome do PC embaixo do canal. |
| 3 | No celular, **Entrar** no mesmo canal (modo Direto/P2P) | Vai para a aba Chamada; selo "Conectado · Direto"; o PC aparece na grade; no PC o celular aparece no canal e na sala. |
| 4 | Falar em cada lado | Anel verde no avatar de quem fala; o outro lado **ouve** (anotar: ouviu? atraso? eco?). |
| 5 | Mudo / Ensurdecer no celular | Botão vermelho; no PC o ícone de mudo/ensurdecido do celular aparece. |
| 6 | Home com a chamada ativa e **apagar a tela por 2 min** | Notificação "Briks · em chamada" com botões Mudo/Sair; o áudio continua nos dois lados. |
| 7 | Botão **Mudo** da notificação, depois **Sair** | Mic muda; Sair encerra a sala, remove a notificação e o celular some do canal no PC. |
| 8 | Repetir 3–7 em Chamada > **Servidor (SFU)** | Selo "Conectado · Servidor"; mesmas regras. Se der erro de token, o app deve cair no modo Direto com mensagem em português. |
| 9 | 3 ou mais participantes (celular + 2 PCs) | Todos na grade, todos se ouvem. |

Logs: `net.mode` (modo usado), `room.joining`, `group.roster`. Reporte: passo que falhou, mensagem na tela e trecho do logcat.
