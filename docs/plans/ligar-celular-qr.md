# Ligar celular por QR / código (pareamento de identidade)

Problema: o celular tem identidade própria (P-256) e a nuvem de sincronização da conta é cifrada pela identidade do PC. Digitar 12 palavras em todo celular é ruim.
Solução: o PC entrega a identidade ao celular **da mesma conta** por um canal cifrado que o servidor só repassa.

## Fluxo
- **QR** (câmera): PC gera `id` (128 bits) e chave `K` (256 bits), cifra o segredo da identidade com XChaCha20-Poly1305 (aad = `briks-pair/v1|<conta>|<id>`) e deposita a oferta (RPC `pairing_create`). QR = `briks-pair1.<id>.<K>`; `K` nunca vai ao servidor. Celular lê, `pairing_take` (uso único, apaga), abre, confere a impressão digital, instala (mesmo caminho do `backup.restore`) e roda `sync.run`.
- **Código de 6 dígitos** (sem câmera): o código só localiza o pareamento. O celular manda chave pública efêmera P-256 + nome; o PC mostra **"Aprovar celular X?"** com 4 dígitos de conferência (hash das duas chaves públicas, iguais nos dois lados) e só após o Sim responde cifrado (ECDH + SHA-256). Erros de código: máx. 5 em 10 min por conta (`pairing_locked`).
- Validade 5 min, uso único, máx. 3 pareamentos abertos por conta. A frase de 12 palavras continua só como plano B.

## Onde está
- Banco: `supabase/migrations/0017_device_pairing.sql` (**NÃO aplicada**; 0016 é a device_kind; aditiva, idempotente, RLS). RPCs `pairing_create|take|request|poll|reply|fetch|cancel`.
- Core: `apps/desktop-cui/briks-core/src/accounts/pairing.rs`; comandos `pair.create`, `pair.approve {id, ok}`, `pair.cancel` (PC), `pair.scan {text}`, `pair.request {code, name}`, `pair.cancel_phone` (celular); eventos `pair.created {qr, code, matrix}`, `pair.request {name, confirm}`, `pair.closed {reason}`, `pair.waiting {confirm}`, `pair.result`.
- Desktop: `ui_account.c` ("Ligar um celular", dentro da seção de Conta). Desktop 1.6.19 só não tem o botão.
- Android: `ui/PairActivity.kt` (Camera2 + ZXing core, sem Google Play Services; permissão pedida na hora; campo de código; link para as 12 palavras). Entradas: Ajustes > Conta e aba Grupos quando o sync devolve `wrong_identity`.

## Testes
Core (servidor falso, dois aparelhos): QR move a identidade uma vez e só dentro da conta; expira (5 min) e lixo é recusado; código exige aprovação e os 4 dígitos batem; recusa não instala nada; 5 erros travam; servidor sem a 0017 responde `server_not_ready`. Android (Robolectric): ZXing lê o QR gerado pelo core; PNGs em `downloads-samsung/pc-render/ligar-celular/`.

## Pendente
Aplicar a 0017 em produção (decisão do usuário); testar câmera e fluxo real PC↔celular.
