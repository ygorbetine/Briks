# Roteiro de teste do Briks no Linux (pendrive)

Alvo: Ubuntu 24.04 (ou derivada) com sessão **X11**. Na tela de login, escolha "Ubuntu on Xorg" / "X11" (o Wayland puro não é o alvo; via XWayland pode abrir, mas anote).
**Importante:** esta é a **primeira vez** que o app roda em Linux. Até aqui ele só foi compilado e ligado. Falhas são esperadas; o que vale é anotar bem.

## 1. Preparar (uma vez, ~15 a 40 min, precisa de internet)
```bash
git clone <repositório> && cd <repositório>
git checkout claude/linux-build-d95cf2
cd apps/desktop-cui
bash scripts/linux-test.sh        # instala dependências (sudo), Rust, compila o core e a UI
```
Se algo falhar, o log fica em `~/briks-teste/build-core.log` ou `~/briks-teste/build-ui.log`: mande o arquivo.

## 2. Abrir
```bash
bash scripts/linux-test.sh run
```
Tudo que o app escrever (stdout + stderr, inclusive o do core) vai para `~/briks-teste/logs/briks-<data>.log`, com o ambiente (distro, sessão, GL, áudio) no topo.

## 3. Roteiro (marque cada item: OK / falhou / não se aplica)
Anote, em cada falha, **o que você fez, o que esperava e o que aconteceu** (texto na tela e horário aproximado).

1. **Abrir.** A janela aparece? Abertura animada (logo) aparece ou é pulada? Texto legível, cores certas, janela redimensiona sem travar? Fecha pelo X?
2. **Login / conta.** Criar conta ou entrar com uma existente. Fechar o app e abrir de novo: a conta continua lá? (No Linux a chave fica em arquivo, provisório.)
3. **Chat.** Entrar em amigo/grupo, enviar texto, emoji, colar do clipboard (Ctrl+V), enviar um anexo pelo diálogo de arquivo (precisa do `zenity`), abrir um link (abre no navegador?).
4. **Entrar numa chamada** (combine com outra pessoa/outro PC no Windows). Dá para entrar? Aparece o outro participante? O estado de conexão muda para "conectado"?
5. **Microfone.** Em Configurações escolha o dispositivo (no Linux só aparece "Padrão do sistema"). Fale: a barra de nível mexe? A outra pessoa te ouve? Você ouve a outra? Mute/unmute funciona? Teste com fone e sem fone (eco).
6. **Transmissão de tela.** **Esperado: indisponível no Linux por enquanto** (o core devolve erro claro, a lista de fontes vem vazia). Teste mesmo assim: o botão de transmitir mostra uma mensagem em vez de travar ou fechar? Se aparecer fonte de teste (padrão de barras), transmita e veja se o outro lado recebe. Assistir à transmissão de outra pessoa (Windows): o vídeo aparece? (usa H.264 por software)
7. **Câmera.** Esperado: indisponível (sem V4L2 ainda). Só confira que não trava.
8. **Sair da chamada e fechar o app.** O processo `briks-core` some junto? Confira: `pgrep -a briks`. Se sobrar, anote.

Fora do roteiro, se notar: tela cheia na chamada, aviso de notificação, atalhos globais, bandeja e overlay **não existem ainda** no Linux (ver `docs/PORT-LINUX.md`, seção 6). Não precisa reportar.

## 4. Se algo falhar
1. Feche o app e rode:
   ```bash
   bash scripts/linux-test.sh report
   ```
   Isso cria `~/briks-teste/briks-relatorio-<data>.tar.gz` (logs do app, ambiente, logs de compilação e `.log`/`.txt` do core; **sem** senhas nem chaves). Mande esse arquivo.
2. Junto, escreva: qual passo do roteiro, o que esperava, o que viu. Se a janela travou, diga se o app ainda respondia ao mouse e se `pgrep -a briks` ainda lista processos.
3. Se fechou sozinho: a última linha do log diz o código (`139` = falha de segmentação). Se tiver `gdb`, `gdb -batch -ex run -ex bt ./briks_cui` dentro de `~/briks-teste/build` ajuda muito.
4. Janela preta/sem desenho: anote a linha `GL:` no topo do log (placa/driver) e se há `libGL error` no log. Dá para testar com render por software: `LIBGL_ALWAYS_SOFTWARE=1 bash scripts/linux-test.sh run`.
5. Sem som: rode `pactl info` e `arecord -l` e cole a saída.

## 5. Pacote já compilado (opcional)
Depois de compilar numa máquina, `bash scripts/linux-test.sh pack` gera `~/briks-teste/briks-linux-x86_64.tar.gz` (executável, `briks-core`, assets e este roteiro) para copiar para outra máquina Ubuntu 24.04 (precisa de `libx11-6 libgl1 libasound2t64 libopus0 zenity xdg-utils`). Não foi gerado aqui: esta máquina não consegue ligar o core para Linux.
