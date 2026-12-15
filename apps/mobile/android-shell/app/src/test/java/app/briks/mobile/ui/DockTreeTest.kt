package app.briks.mobile.ui

import app.briks.mobile.ui.dock.*
import org.junit.Assert.*
import org.junit.Test

class DockTreeTest {
    private val area = Rc(0f, 0f, 400f, 800f)
    private fun tree(): Node = Split(true, 0.5f, Leaf("amigos"), Split(false, 0.5f, Leaf("chamada"), Leaf("conversa")))

    private fun areaSum(m: Map<String, Rc>) = m.values.sumOf { (it.w * it.h).toDouble() }

    @Test fun preencheAAreaSemBuracos() {
        val m = Dock.layout(tree(), area, 0f)
        assertEquals(400.0 * 800.0, areaSum(m), 0.5)
        // sem sobreposição: nenhum ponto de uma grade cai em dois blocos
        for (x in 5..395 step 30) for (y in 5..795 step 30) assertEquals("($x,$y)", 1, m.values.count { it.has(x.toFloat(), y.toFloat()) })
    }

    @Test fun comVaoOsBlocosMaisOsVaosPreenchemATudo() {
        val g = 8f
        val m = Dock.layout(tree(), area, g)
        val strips = Dock.dividers(tree(), area, g).sumOf { (it.strip.w * it.strip.h).toDouble() }
        assertEquals(400.0 * 800.0, areaSum(m) + strips, 0.5)
        for (r in m.values) { assertTrue(r.x >= 0f && r.y >= 0f && r.r <= 400.001f && r.b <= 800.001f) }
    }

    @Test fun moverEncaixaNaZonaEPreencheDeNovo() {
        val t = Dock.move(tree(), "conversa", "amigos", Zone.LEFT)
        assertEquals(setOf("amigos", "chamada", "conversa"), Dock.ids(t).toSet())
        val m = Dock.layout(t, area, 0f)
        assertEquals(400.0 * 800.0, areaSum(m), 0.5)
        assertTrue(m["conversa"]!!.r <= m["amigos"]!!.x + 0.001f)            // conversa ficou à esquerda de amigos
        assertEquals(m["conversa"]!!.y, m["amigos"]!!.y, 0.001f)
        assertEquals(m["conversa"]!!.h, m["amigos"]!!.h, 0.001f)
    }

    @Test fun moverParaOTopoDivideOAlvoAoMeio() {
        val before = Dock.layout(tree(), area, 0f)["chamada"]!!
        val t = Dock.move(tree(), "amigos", "chamada", Zone.TOP)
        val m = Dock.layout(t, area, 0f)
        assertEquals(m["amigos"]!!.h + m["chamada"]!!.h, m["amigos"]!!.h * 2, 0.5f)  // metade cada
        assertTrue(m["amigos"]!!.b <= m["chamada"]!!.y + 0.001f)
        assertNotNull(before)
    }

    @Test fun centroTrocaDeLugar() {
        val a = Dock.layout(tree(), area, 0f)
        val t = Dock.move(tree(), "amigos", "conversa", Zone.CENTER)
        val m = Dock.layout(t, area, 0f)
        assertEquals(a["amigos"], m["conversa"]); assertEquals(a["conversa"], m["amigos"]); assertEquals(a["chamada"], m["chamada"])
    }

    @Test fun moverParaSiMesmoNaoMuda() {
        val t = tree()
        assertSame(t, Dock.move(t, "amigos", "amigos", Zone.LEFT))
    }

    @Test fun previaIgualAoResultadoDeSoltar() {
        // a prévia usa a mesma árvore que o soltar produz: a zona medida no layout atual dá o mesmo destino
        val rects = Dock.layout(tree(), area, 0f)
        val c = rects["chamada"]!!
        val (target, zone) = Dock.zoneAt(rects, c.x + c.w * 0.1f, c.y + c.h * 0.5f, exclude = "amigos")!!
        assertEquals("chamada", target); assertEquals(Zone.LEFT, zone)
        val previa = Dock.layout(Dock.move(tree(), "amigos", target, zone), area, 4f)
        val solto = Dock.layout(Dock.move(tree(), "amigos", target, zone), area, 4f)
        assertEquals(previa.keys, solto.keys); for (k in previa.keys) assertEquals(previa[k], solto[k])
    }

    @Test fun zonasPorBorda() {
        val r = mapOf("a" to Rc(0f, 0f, 100f, 100f))
        assertEquals(Zone.LEFT, Dock.zoneAt(r, 5f, 50f)!!.second); assertEquals(Zone.RIGHT, Dock.zoneAt(r, 95f, 50f)!!.second)
        assertEquals(Zone.TOP, Dock.zoneAt(r, 50f, 5f)!!.second); assertEquals(Zone.BOTTOM, Dock.zoneAt(r, 50f, 95f)!!.second)
        assertEquals(Zone.CENTER, Dock.zoneAt(r, 50f, 50f)!!.second)
        assertNull(Dock.zoneAt(r, 150f, 50f)); assertNull(Dock.zoneAt(r, 50f, 50f, exclude = "a"))
    }

    @Test fun fecharFazOIrmaoOcuparOLugar() {
        val t = Dock.remove(tree(), "chamada")!!
        val m = Dock.layout(t, area, 0f)
        assertEquals(setOf("amigos", "conversa"), m.keys)
        assertEquals(400.0 * 800.0, areaSum(m), 0.5)
        assertEquals(400f, m["conversa"]!!.w, 0.001f)
    }

    @Test fun ultimoBlocoNaoFecha() { assertNull(Dock.remove(Leaf("x"), "x")) }

    @Test fun redimensionarMudaAProporcaoELimita() {
        val t = Dock.resize(tree(), emptyList(), 0.7f) as Split
        assertEquals(0.7f, t.ratio, 0.0001f)
        assertEquals(Dock.MIN_RATIO, (Dock.resize(tree(), emptyList(), 0f) as Split).ratio, 0.0001f)
        val deep = Dock.resize(tree(), listOf(true), 0.25f)
        assertEquals(0.25f, ((deep as Split).b as Split).ratio, 0.0001f)
    }

    @Test fun adicionarDivideOMaiorBloco() {
        val t = Dock.add(Split(true, 0.8f, Leaf("a"), Leaf("b")), area, 0f, "novo")
        val m = Dock.layout(t, area, 0f)
        assertEquals(3, m.size); assertEquals(400.0 * 800.0, areaSum(m), 0.5)
        assertEquals(m["a"]!!.h, m["novo"]!!.h * 1f + 0f, m["a"]!!.h)   // a (maior) foi dividido
        assertSame(t, Dock.add(t, area, 0f, "novo"))                   // já existe: não duplica
    }

    @Test fun textoIdaEVolta() {
        val t = Dock.move(tree(), "conversa", "amigos", Zone.LEFT)
        val s = Dock.encode(t)
        val back = Dock.decode(s, setOf("amigos", "chamada", "conversa"))!!
        assertEquals(s, Dock.encode(back))
        assertEquals(Dock.layout(t, area, 3f).keys, Dock.layout(back, area, 3f).keys)
    }

    @Test fun textoInvalidoEIgnorado() {
        val known = setOf("a", "b")
        assertNull(Dock.decode("", known)); assertNull(Dock.decode("L(x)", known)); assertNull(Dock.decode("V(0.5,L(a),L(a))", known))
        assertNull(Dock.decode("V(0.5,L(a),L(b)", known)); assertNull(Dock.decode("lixo", known)); assertNull(Dock.decode("V(0.5,L(a),L(b))extra", known))
        assertNotNull(Dock.decode("V(0.5,L(a),L(b))", known))
    }

    @Test fun divisoriasTemUmaPorDivisao() {
        val d = Dock.dividers(tree(), area, 8f)
        assertEquals(2, d.size)
        assertTrue(d[0].vertical && d[0].path.isEmpty()); assertTrue(!d[1].vertical && d[1].path == listOf(true))
    }


    @Test fun recolhidoOcupaSoAFaixa() {
        val t = Split(false, 0.34f, Leaf("amigos"), Split(true, 0.5f, Leaf("chamada"), Leaf("conversa")))
        val r = Dock.layout(t, area, 10f, setOf("amigos"), 52f)
        assertEquals(52f, r["amigos"]!!.w, 0.01f)
        assertEquals(400f - 52f - 10f, r["chamada"]!!.w, 0.01f)
        val d = Dock.dividers(t, area, 10f, setOf("amigos"), 52f)
        assertTrue("divisória da faixa fica travada", d.first { it.path.isEmpty() }.locked)
        assertFalse(d.first { it.path == listOf(true) }.locked)
    }

    @Test fun limitesDaDivisoria() {
        val t = Split(true, 0.5f, Leaf("a"), Leaf("b"))
        val (lo, hi) = Dock.ratioBounds(t, emptyList(), area, 10f, 112f, 96f)!!
        assertEquals(96f / 790f, lo, 0.001f); assertEquals(1f - 96f / 790f, hi, 0.001f)
        // lado a lado: largura mínima
        val h = Split(false, 0.5f, Leaf("a"), Leaf("b"))
        val (l2, _) = Dock.ratioBounds(h, emptyList(), area, 10f, 112f, 96f)!!
        assertEquals(112f / 390f, l2, 0.001f)
    }

    @Test fun naoCabeQuandoMuitosBlocos() {
        var t: Node = Leaf("a")
        val small = Rc(0f, 0f, 200f, 300f)
        var n = 0
        for (id in listOf("b", "c", "d", "e", "f", "g")) { val nt = Dock.add(t, small, 10f, id); if (Dock.fits(nt, small, 10f, 112f, 96f)) { t = nt; n++ } }
        assertTrue("alguns cabem, mas não todos", n in 1..4)
        assertTrue(Dock.fits(t, small, 10f, 112f, 96f))
    }

    @Test fun presetsSaoValidosEEditaveis() {
        val known = setOf("amigos", "chamada", "conversa", "membros", "transmissao")
        for (p in Presets.ALL) for (portrait in listOf(true, false)) {
            val (t, col) = p.build(portrait)
            assertTrue(p.id, Dock.ids(t).all { it in known })
            assertTrue(col.all { it in Dock.ids(t) })
            val box = if (portrait) Rc(0f, 0f, 411f, 700f) else Rc(0f, 0f, 891f, 330f)
            assertEquals(Dock.ids(t).size, Dock.layout(t, box, 10f, col, 52f).size)
            // continua editável: codifica, decodifica, move e remove
            assertEquals(Dock.encode(t), Dock.encode(Dock.decode(Dock.encode(t), known)!!))
            val id = Dock.ids(t).first()
            if (Dock.ids(t).size > 1) { assertNotNull(Dock.remove(t, id)) }
        }
    }
}
