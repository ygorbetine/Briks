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
