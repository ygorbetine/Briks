# Transmissão de tela no Android (assistir e compartilhar)

Branch `mobile-stream` (a partir de `briks-mobile`). Vale para P2P **e** SFU: os dois chamam `share::start_sender` (envio) e
`share::run_remote_video_as` (recepção), então os ganchos ficam nesses dois pontos e nada é duplicado por modo.

## Como os quadros fluem

### Assistir (core → Android)
Desktop: RTP → `JitterBuf`/`Playout`/`DecodeFeed` → thread de decodificação (OpenH264/libvpx, **software**) → RGBA no arquivo mapeado
`video/remote-<id>.bin` (a UI em C sobe como textura). No Android o arquivo mapeado também funciona, mas decodificar 720p/1080p por software
e copiar RGBA custa CPU/bateria. Caminho escolhido:

```
RTP -> JitterBuf -> Playout -> DecodeFeed -> [thread de decodificação]
          se há "AU tap" (extshare::tap): entrega a unidade de acesso CRUA (Annex-B H.264 / VP8 / VP9) ao Kotlin por JNI
              Core.onVideoAu(peer, codec, bytes) -> StreamPlayer -> MediaCodec (hardware) -> Surface
          senão (sem tap, ou o MediaCodec falhou): decodificador de software -> .bin (como no desktop) -> StreamPlayer lê o .bin e desenha na Surface
```
* O tap fica **depois** do `DecodeFeed`, então o Kotlin já recebe só quadros válidos a partir de um quadro-chave; o pedido de PLI e a reconexão
  (`watch_intent`) continuam sendo do core.
* `StreamPlayer` é um singleton do processo, **independente de Activity**: a `Surface` é trocada com `MediaCodec.setOutputSurface`.
  É esse o ponto de encaixe da futura janela flutuante (`mobile-overlay`): basta chamar `StreamPlayer.attach(surface)` / `detach()`.
* Falha do MediaCodec (codec sem hardware, p. ex. VP9 em aparelho fraco): `Core.setVideoTap(false)` e o core volta ao software + `.bin`.
* Áudio da transmissão: o core já o toca pelo oboe/cpal com ganho próprio (`share.volume`), separado da voz.

### Compartilhar (Android → core)
```
MediaProjection -> VirtualDisplay -> Surface de entrada do MediaCodec (H.264 hardware, CBR, 480p/720p, 15-30 fps)
   -> Core.pushVideo(au, w, h) -> extshare::push -> VideoOut::publish (pacer RTP, NACK, FEC)  [P2P: mesh | SFU: livekit]
```
* `SourceKind::External`: `start_sender` não abre captura; devolve um `Sender` cujo `idr` é consultado pelo Kotlin
  (`Core.pollIdr()` ~10x/s -> `PARAMETER_KEY_REQUEST_SYNC_FRAME`). PLI/novo espectador funcionam como no desktop.
* O codec é sempre H.264 (único que o MediaCodec codifica por hardware em todos os aparelhos).
* Áudio do sistema (Android 10+): `AudioPlaybackCapture` -> `Core.pushAudio(short[])` -> `AudioMode::External` (anel do `procaudio`,
  mixado/codificado em Opus como no desktop). Respeita `share.audio.mute`.
* Serviço em primeiro plano `mediaProjection` (obrigatório Android 14+: a permissão é pedida **antes** de iniciar o serviço, em
  `ShareRequestActivity`, e o serviço chama `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` antes de `getMediaProjection`).
* Modo econômico (`Core.lowEnd`): 480p/15 fps/900 kbps; senão 720p/30 fps/2,5 Mbps (ou 480p por escolha).

## Modo Call / Transmissão (como no desktop)
A chamada abre **sem** exibir transmissões. No painel da sala há dois modos: *Chamada* (padrão; só mostra "N ao vivo" e o botão
Compartilhar) e *Transmissão* (lista as transmissões da sala, com olhinho/Assistir por transmissão, volume e parar). Assistir só é possível
entrando no modo Transmissão; sair dele ou da sala manda `share.watch on=false`.

## Riscos
* Decodificadores por hardware que não aceitam o perfil do emissor (Baseline/High, `profile-level-id`): cai no software (`.bin`).
* Aparelhos que derrubam `VirtualDisplay` ao girar a tela: o encoder usa tamanho fixo; ao girar, recria `VirtualDisplay.resize`.
* Notificação obrigatória e permissão `POST_NOTIFICATIONS` (Android 13+): sem ela o serviço roda, a notificação só não aparece.
* AudioPlaybackCapture só captura apps que permitem (`allowAudioPlaybackCapture`); o resto fica mudo.
* Qualidade de quem **assiste** não é ajustável pelo espectador (o core/SFU não expõe camadas); o emissor adapta bitrate pela rede.
