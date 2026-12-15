# Espaço (blocos modulares) no celular

Ideia do dock em árvore do desktop (`docs/plans/cui-janelas.md`), reescrita em Kotlin para o app; nada do kit privado.

- `ui/dock/DockTree.kt`: Kotlin puro. Árvore de divisões (`vertical` = a em cima; `ratio`); `layout` sempre preenche a área sem buracos; `move` (zona esquerda/direita/topo/base divide o alvo ao meio, centro troca de lugar), `remove` (o irmão ocupa o lugar), `add`, `resize`, `zoneAt` (25% da borda), `encode`/`decode`. Testes JVM em `DockTreeTest` (15).
- `ui/dock/DockLayout.kt`: a view. Divisória com alça arrastável; pressionar e segurar o título (350 ms) levanta o bloco, a prévia é o layout já reajustado com a mesma função `move` do soltar (histerese de 0,1 s), animação exponencial (tau 55 ms) ao arrastar, adicionar, fechar e restaurar; layout guardado por orientação em `briks_ui` (`dock_<tela>_<p|l>`), arquivo inválido cai no padrão.
- `ui/dock/DockScreen.kt`: aba **Espaço** com os blocos Amigos, Chamada, Conversa, Membros e Transmissão; botões Bloco (adicionar) e Restaurar; × no título fecha (o último não fecha).
- Ligação: só `AppShell` (nova aba `space`) e o ícone `ic_grid`.

Não coberto: Transmissão ainda é só um estado vazio (a sessão de transmissão vem de outro branch); arrastar com o dedo de verdade não foi testado no aparelho (só a lógica por JVM e os estados por render em `pc-render/janelas-celular`).
