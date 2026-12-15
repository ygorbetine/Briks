package app.briks.mobile.ui.dock

import kotlin.math.max
import kotlin.math.min

/**
 * Árvore de blocos do Espaço (ideia do dock em árvore do Briks no PC, reescrita para o celular; Kotlin puro, sem Android).
 * Folha = um bloco (painel). Divisão = dois filhos: `vertical` coloca [a] em cima e [b] embaixo, senão [a] à esquerda e [b] à direita;
 * `ratio` é a parte de [a]. O layout sempre preenche a área sem buracos (descontando só o vão entre irmãos).
 */
class Rc(val x: Float, val y: Float, val w: Float, val h: Float) {
    val r get() = x + w
    val b get() = y + h
    fun has(px: Float, py: Float) = px >= x && px < r && py >= y && py < b
    override fun toString() = "Rc($x,$y,$w,$h)"
    override fun equals(other: Any?) = other is Rc && x == other.x && y == other.y && w == other.w && h == other.h
    override fun hashCode(): Int = java.util.Objects.hash(x, y, w, h)
}

enum class Zone { LEFT, RIGHT, TOP, BOTTOM, CENTER }

sealed class Node
class Leaf(val id: String) : Node()
class Split(val vertical: Boolean, val ratio: Float, val a: Node, val b: Node) : Node()

/** Divisória: [path] leva até a divisão (false = filho a, true = filho b), [strip] é o vão entre os filhos e [parent] a área da divisão. */
class Divider(val path: List<Boolean>, val vertical: Boolean, val strip: Rc, val parent: Rc, val locked: Boolean = false)

object Dock {
    const val MIN_RATIO = 0.12f

    fun ids(n: Node): List<String> = when (n) { is Leaf -> listOf(n.id); is Split -> ids(n.a) + ids(n.b) }
    fun count(n: Node) = ids(n).size

    /** Retângulo de cada bloco dentro de [area], com [gap] entre irmãos. */
    fun layout(n: Node, area: Rc, gap: Float = 0f, collapsed: Set<String> = emptySet(), strip: Float = 0f): Map<String, Rc> {
        val out = LinkedHashMap<String, Rc>(); place(n, area, gap, collapsed, strip, out); return out
    }
    private fun place(n: Node, r: Rc, gap: Float, col: Set<String>, strip: Float, out: MutableMap<String, Rc>) {
        when (n) {
            is Leaf -> out[n.id] = r
            is Split -> { val (ra, rb) = halves(n, r, gap, col, strip); place(n.a, ra, gap, col, strip, out); place(n.b, rb, gap, col, strip, out) }
        }
    }
    /** Um filho que é folha recolhida ocupa só [strip] no eixo da divisão (faixa); senão vale a proporção. */
    private fun halves(s: Split, r: Rc, gap: Float, col: Set<String> = emptySet(), strip: Float = 0f): Pair<Rc, Rc> {
        val tot = max(0f, (if (s.vertical) r.h else r.w) - gap)
        val ea = when {
            s.a is Leaf && s.a.id in col -> min(strip, tot)
            s.b is Leaf && s.b.id in col -> max(0f, tot - strip)
            else -> tot * s.ratio
        }
        return if (s.vertical) Pair(Rc(r.x, r.y, r.w, ea), Rc(r.x, r.y + ea + gap, r.w, tot - ea))
        else Pair(Rc(r.x, r.y, ea, r.h), Rc(r.x + ea + gap, r.y, tot - ea, r.h))
    }
    /** Divisão com uma folha recolhida: a divisória não se arrasta (a faixa tem tamanho fixo). */
    private fun locked(s: Split, col: Set<String>) = (s.a is Leaf && s.a.id in col) || (s.b is Leaf && s.b.id in col)

    /** Menor tamanho que a subárvore precisa no eixo pedido (vertical = altura). Folha recolhida precisa só da faixa. */
    fun minExtent(n: Node, vertical: Boolean, minW: Float, minH: Float, gap: Float, col: Set<String>, strip: Float): Float = when (n) {
        is Leaf -> if (n.id in col) strip else if (vertical) minH else minW
        is Split -> if (n.vertical == vertical) minExtent(n.a, vertical, minW, minH, gap, col, strip) + gap + minExtent(n.b, vertical, minW, minH, gap, col, strip)
                    else max(minExtent(n.a, vertical, minW, minH, gap, col, strip), minExtent(n.b, vertical, minW, minH, gap, col, strip))
    }
    /** Todo bloco respeita o tamanho mínimo (recolhidos são exceção)? */
    fun fits(n: Node, area: Rc, gap: Float, minW: Float, minH: Float, col: Set<String> = emptySet(), strip: Float = 0f): Boolean =
        layout(n, area, gap, col, strip).all { (id, r) -> id in col || (r.w >= minW - 0.5f && r.h >= minH - 0.5f) }

    /** Limites da proporção da divisão em [path] para nenhum filho ficar menor que o mínimo; (min, max) ou null se a divisão não existe. */
    fun ratioBounds(n: Node, path: List<Boolean>, area: Rc, gap: Float, minW: Float, minH: Float, col: Set<String> = emptySet(), strip: Float = 0f): Pair<Float, Float>? {
        var node = n; var r = area
        for (b in path) { val s = node as? Split ?: return null; val (ra, rb) = halves(s, r, gap, col, strip); if (!b) { node = s.a; r = ra } else { node = s.b; r = rb } }
        val s = node as? Split ?: return null
        val tot = max(1f, (if (s.vertical) r.h else r.w) - gap)
        val lo = minExtent(s.a, s.vertical, minW, minH, gap, col, strip) / tot
        val hi = 1f - minExtent(s.b, s.vertical, minW, minH, gap, col, strip) / tot
        return if (lo > hi) (0.5f to 0.5f) else (lo.coerceAtLeast(MIN_RATIO) to hi.coerceAtMost(1f - MIN_RATIO))
    }

    fun dividers(n: Node, area: Rc, gap: Float, collapsed: Set<String> = emptySet(), strip: Float = 0f): List<Divider> {
        val out = ArrayList<Divider>(); collect(n, area, gap, collapsed, strip, emptyList(), out); return out
    }
    private fun collect(n: Node, r: Rc, gap: Float, col: Set<String>, stripPx: Float, path: List<Boolean>, out: MutableList<Divider>) {
        if (n !is Split) return
        val (ra, rb) = halves(n, r, gap, col, stripPx)
        val strip = if (n.vertical) Rc(r.x, ra.b, r.w, gap) else Rc(ra.r, r.y, gap, r.h)
        out += Divider(path, n.vertical, strip, r, locked(n, col))
        collect(n.a, ra, gap, col, stripPx, path + false, out); collect(n.b, rb, gap, col, stripPx, path + true, out)
    }

    /** Muda a proporção da divisão em [path] (limitada para nenhum filho sumir). */
    fun resize(n: Node, path: List<Boolean>, ratio: Float): Node {
        if (n !is Split) return n
        if (path.isEmpty()) return Split(n.vertical, ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO), n.a, n.b)
        return if (!path[0]) Split(n.vertical, n.ratio, resize(n.a, path.drop(1), ratio), n.b) else Split(n.vertical, n.ratio, n.a, resize(n.b, path.drop(1), ratio))
    }

    /** Tira o bloco; o irmão ocupa o lugar do pai. Devolve null se era o último. */
    fun remove(n: Node, id: String): Node? = when (n) {
        is Leaf -> if (n.id == id) null else n
        is Split -> {
            val a = remove(n.a, id); val b = remove(n.b, id)
            when { a == null -> b; b == null -> a; else -> Split(n.vertical, n.ratio, a, b) }
        }
    }

    /** Encaixa [newId] ao lado de [target] na zona dada (CENTER vale como BOTTOM aqui; trocar lugar é [move]). */
    fun insert(n: Node, target: String, newId: String, zone: Zone): Node = when (n) {
        is Leaf -> if (n.id != target) n else {
            val nl = Leaf(newId)
            when (zone) {
                Zone.LEFT -> Split(false, 0.5f, nl, n); Zone.RIGHT -> Split(false, 0.5f, n, nl)
                Zone.TOP -> Split(true, 0.5f, nl, n); Zone.BOTTOM, Zone.CENTER -> Split(true, 0.5f, n, nl)
            }
        }
        is Split -> Split(n.vertical, n.ratio, insert(n.a, target, newId, zone), insert(n.b, target, newId, zone))
    }

    /** Move [id] para a zona de [target] (o resultado do soltar; a prévia usa a MESMA função). CENTER troca os dois de lugar. */
    fun move(n: Node, id: String, target: String, zone: Zone): Node {
        if (id == target || id !in ids(n) || target !in ids(n)) return n
        if (zone == Zone.CENTER) return swap(n, id, target)
        val rest = remove(n, id) ?: return n
        return insert(rest, target, id, zone)
    }
    private fun swap(n: Node, a: String, b: String): Node = when (n) {
        is Leaf -> Leaf(if (n.id == a) b else if (n.id == b) a else n.id)
        is Split -> Split(n.vertical, n.ratio, swap(n.a, a, b), swap(n.b, a, b))
    }

    /** Adiciona um bloco novo dividindo o maior bloco ao meio, no sentido do lado mais longo dele. */
    fun add(n: Node, area: Rc, gap: Float, newId: String): Node {
        if (newId in ids(n)) return n
        val rects = layout(n, area, gap)
        val big = rects.maxByOrNull { it.value.w * it.value.h } ?: return n
        return insert(n, big.key, newId, if (big.value.w >= big.value.h) Zone.RIGHT else Zone.BOTTOM)
    }

    /** Zona sob o ponto: os 25% mais próximos de uma borda valem aquela borda; o resto é o centro (trocar). Null fora de qualquer bloco ou sobre [exclude]. */
    fun zoneAt(rects: Map<String, Rc>, px: Float, py: Float, exclude: String? = null): Pair<String, Zone>? {
        for ((id, r) in rects) {
            if (id == exclude || !r.has(px, py)) continue
            val fx = (px - r.x) / r.w; val fy = (py - r.y) / r.h
            val dl = fx; val dr = 1f - fx; val dt = fy; val db = 1f - fy
            val m = min(min(dl, dr), min(dt, db))
            if (m > 0.25f) return id to Zone.CENTER
            return id to when (m) { dl -> Zone.LEFT; dr -> Zone.RIGHT; dt -> Zone.TOP; else -> Zone.BOTTOM }
        }
        return null
    }

    // ---- texto compacto: V(0.5,L(chat),H(0.4,L(a),L(b)))  (V = a em cima, H = lado a lado)
    fun encode(n: Node): String = when (n) {
        is Leaf -> "L(${n.id})"
        is Split -> "${if (n.vertical) "V" else "H"}(${"%.4f".format(java.util.Locale.US, n.ratio)},${encode(n.a)},${encode(n.b)})"
    }
    /** Lê o texto; devolve null se estiver inválido, repetir bloco ou tiver id fora de [known]. */
    fun decode(s: String, known: Set<String>): Node? {
        var i = 0
        fun parse(): Node? {
            if (i >= s.length) return null
            val c = s[i]
            if (c == 'L') {
                if (!s.startsWith("L(", i)) return null
                val e = s.indexOf(')', i); if (e < 0) return null
                val id = s.substring(i + 2, e); i = e + 1
                return if (id in known) Leaf(id) else null
            }
            if (c != 'V' && c != 'H') return null
            if (!s.startsWith("(", i + 1)) return null
            val comma = s.indexOf(',', i); if (comma < 0) return null
            val ratio = s.substring(i + 2, comma).toFloatOrNull() ?: return null
            i = comma + 1
            val a = parse() ?: return null
            if (i >= s.length || s[i] != ',') return null; i++
            val b = parse() ?: return null
            if (i >= s.length || s[i] != ')') return null; i++
            return Split(c == 'V', ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO), a, b)
        }
        val n = parse() ?: return null
        if (i != s.length) return null
        val all = ids(n); return if (all.size == all.toSet().size) n else null
    }
}

/** Layouts prontos: só pontos de partida (depois o usuário muda tudo). Cada um devolve a árvore e os blocos já recolhidos em faixa. */
class Preset(val id: String, val title: String, val hint: String, val build: (portrait: Boolean) -> Pair<Node, Set<String>>)

object Presets {
    val ALL: List<Preset> = listOf(
        Preset("empilhado", "Empilhado", "Amigos, chamada e conversa em sequência") { p ->
            (if (p) Split(true, 0.34f, Leaf("amigos"), Split(true, 0.5f, Leaf("chamada"), Leaf("conversa")))
            else Split(false, 0.30f, Leaf("amigos"), Split(false, 0.5f, Leaf("chamada"), Leaf("conversa")))) to emptySet()
        },
        Preset("chamada-conversa", "Chamada + conversa", "Quem está na sala e o texto, só isso") { p ->
            (if (p) Split(true, 0.38f, Leaf("chamada"), Leaf("conversa")) else Split(false, 0.42f, Leaf("chamada"), Leaf("conversa"))) to emptySet()
        },
        Preset("grade", "Grade 2x2", "Amigos, chamada, conversa e membros") { _ ->
            Split(true, 0.5f, Split(false, 0.5f, Leaf("amigos"), Leaf("chamada")), Split(false, 0.5f, Leaf("conversa"), Leaf("membros"))) to emptySet()
        },
        Preset("faixa", "Principal + faixa lateral", "Amigos numa faixa que recolhe e expande") { p ->
            // em paisagem a altura é pouca: chamada e conversa ficam lado a lado (colunas), não empilhadas
            Split(false, 0.34f, Leaf("amigos"), Split(p, 0.5f, Leaf("chamada"), Leaf("conversa"))) to setOf("amigos")
        },
    )
    fun find(id: String) = ALL.firstOrNull { it.id == id }
}
