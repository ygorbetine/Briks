package app.briks.mobile.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Gradiente de tema: 3 paradas (como "Temas prontos" do desktop, apps/desktop-cui/src/themes.c). */
class Preset(val id: String, val name: String, val angle: Float, val c: IntArray, val vivid: Boolean = false, val custom: Boolean = false)

/** Cores derivadas de um preset num modo (claro/escuro): é isso que a interface e as prévias desenham. */
class Palette(
    val light: Boolean, val night: Int, val indigo: Int, val dusk: Int, val accA: Int, val accB: Int, val onAccent: Int,
    val ink: Int, val dim: Int, val glass: Int, val glassStrong: Int, val glassStroke: Int, val field: Int, val fieldStroke: Int,
    val link: Int, val glowTop: Int, val glowBottom: Int, val navBg: Int,
    /** Manchas do fundo (cor com a opacidade do desktop no alfa): só no escuro; vazio no claro. */
    val blobs: IntArray = IntArray(0),
    /** Balão enviado: c2 do tema com alfa 0xBD, como o desktop (bubble_own); 0 no tema claro. */
    val bubble: Int = 0,
)

/** Escolhas de aparência do usuário. `toSyncValue` é o que vai para `sync.state.put {key:"theme"}` (mesmo esquema de theme-gradients.json do desktop + extras do app). */
class ThemePrefs(
    var themeId: String = "violeta", var mode: String = "dark",   // dark | light | auto
    var accent: Int = 0,                                        // 0 = a do tema
    var textStep: Int = 1, var density: Int = 1, var radius: Int = 1,
    val custom: MutableList<Preset> = mutableListOf(), var rev: Long = 0,
)

object Themes {
    val PRESETS: List<Preset> = listOf(
        // os 9 do desktop (themes.c), mesmas paradas
        Preset("violeta", "Violeta noite", 135f, intArrayOf(0xb01fcf, 0x6d5cf6, 0x8b5cf6)),
        Preset("aurora", "Aurora", 135f, intArrayOf(0x12c9a0, 0x3b82f6, 0x9b6cf6)),
        Preset("por-do-sol", "Pôr do sol", 160f, intArrayOf(0xff5e7e, 0xff8a3d, 0xb04fd8)),
        Preset("oceano", "Oceano", 135f, intArrayOf(0x0ea5c6, 0x2f6bff, 0x5aa9ff)),
        Preset("floresta", "Floresta", 135f, intArrayOf(0x1fbf75, 0x0e9f9a, 0x6fdc8c)),
        Preset("grafite", "Grafite", 135f, intArrayOf(0x4a4a4a, 0x6e6e6e, 0xd4d4d4)),
        Preset("unreal5", "Unreal 5", 135f, intArrayOf(0x14406e, 0x0a6cd6, 0x58a6ff)),
        Preset("unity", "Unity", 135f, intArrayOf(0x3b4a5c, 0x2f73b5, 0x7fb2e5)),
        // Becine do app: azul + roxo + preto (o "becine" do desktop é magenta + amarelo; ver docs/plans/mobile-paridade.md)
        Preset("becine", "Becine", 135f, intArrayOf(0x0b0b1a, 0x3b2bd9, 0x8b5cf6)),
        // o gradiente magenta/amarelo que antes se chamava Becine, com nome próprio
        Preset("magenta-solar", "Magenta solar", 135f, intArrayOf(0x2a1260, 0x7e217a, 0xf6ff54)),
        // novos, de cor intensa: destaque saturado de ponta a ponta
        Preset("neon", "Neon", 135f, intArrayOf(0xff1fd1, 0x7b2cff, 0x00e5ff), vivid = true),
        Preset("supernova", "Supernova", 150f, intArrayOf(0xff2d55, 0xff7a00, 0xffd60a), vivid = true),
        Preset("eletrico", "Elétrico", 135f, intArrayOf(0x3a1cff, 0x0a66ff, 0x00d4ff), vivid = true),
    )

    var prefs = ThemePrefs()
        private set

    fun all(): List<Preset> = PRESETS + prefs.custom
    fun find(id: String): Preset = all().firstOrNull { it.id == id } ?: PRESETS[0]

    // ------------------------------------------------------------------ matemática de cor
    private fun rgb(c: Int) = c or (0xFF shl 24)
    private fun lum(c: Int): Double {
        fun ch(v: Int) = (v / 255.0).pow(2.2)
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }
    private fun scale(c: Int, k: Float) = Color.rgb(min(255, (Color.red(c) * k).toInt()), min(255, (Color.green(c) * k).toInt()), min(255, (Color.blue(c) * k).toInt()))
    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
    private fun alpha(c: Int, a: Int) = (c and 0xFFFFFF) or (a shl 24)
    private fun contrast(a: Int, b: Int): Double { val x = lum(a) + 0.05; val y = lum(b) + 0.05; return max(x, y) / min(x, y) }

    /** Deriva a paleta de um preset (mesma regra do `derive()` do desktop: fundo = meio escurecido; c1 clareia, c3 clareia, c2 escurece por luminância). */
    fun derive(p: Preset, light: Boolean, accentOverride: Int = 0): Palette {
        val c0 = rgb(p.c[0]); val mid = rgb(p.c[1]); val c3o = rgb(p.c[2])
        var c1 = c0; var c2 = mid; var c3 = c3o
        if (!p.vivid) {
            var k = 0; while (k++ < 8 && lum(c1) < 0.10) c1 = mix(c1, Color.WHITE, 0.2f)
            k = 0; while (k++ < 8 && lum(c3) < 0.30) c3 = mix(c3, Color.WHITE, 0.2f)
            k = 0; while (k++ < 8 && lum(c2) > 0.25) c2 = scale(c2, 0.85f)
        }
        var accA: Int; var accB: Int
        val violet = p.id == "violeta"
        val becine = p.id == "becine"
        when {
            violet -> { accA = 0xFF3B82F6.toInt(); accB = 0xFF8B5CF6.toInt() }
            becine -> { accA = 0xFF3B5BFF.toInt(); accB = 0xFF8B5CF6.toInt() }
            p.vivid -> { accA = c1; accB = c3 }
            lum(c3) > 0.45 -> { accA = scale(c3, 0.8f); accB = c3 }
            else -> { accA = mix(c2, c3, 0.35f); accB = c3 }
        }
        if (accentOverride != 0) { accB = rgb(accentOverride); accA = mix(accB, Color.BLACK, 0.18f) }
        if (light) {
            var k = 0
            while (k++ < 8 && lum(accA) > 0.35) accA = scale(accA, 0.85f)
            k = 0; while (k++ < 8 && lum(accB) > 0.45) accB = scale(accB, 0.88f)
        }
        val avg = mix(accA, accB, 0.5f)
        val onAcc = if (contrast(Color.WHITE, avg) >= 3.6) Color.WHITE else 0xFF0B0D24.toInt()
        val link = if (light) scale(accB, 0.8f) else mix(accB, Color.WHITE, 0.35f)
        if (light) {
            val a = if (p.vivid) 0.18f else 0.10f
            val night = mix(Color.WHITE, c3, a * 0.6f); val indigo = mix(Color.WHITE, mid, a + 0.04f); val dusk = mix(Color.WHITE, c0, a + 0.12f)
            return Palette(true, night, indigo, dusk, accA, accB, onAcc, 0xFF14173A.toInt(), 0xFF4F5688.toInt(),
                0x99FFFFFF.toInt(), 0xCCFFFFFF.toInt(), 0x1F10163A, 0xCCFFFFFF.toInt(), 0x2210163A, link,
                alpha(c3, 0x40), alpha(c1, 0x40), 0xB3FFFFFF.toInt())
        }
        // ---- escuro: porte do derive() do desktop (themes.c + theme_cfg.c): fundo chapado quase preto + 3 manchas com a opacidade do desktop
        val ink = 0xFFEDF1F7.toInt(); var dim = 0xFFA4ABD6.toInt()
        val bg: Int; val glassRgb: Int
        val blobC = IntArray(3); val blobA = floatArrayOf(0.40f, 0.55f, 0.42f)
        if (violet) {
            bg = 0xFF0F0316.toInt(); glassRgb = 0xFF13051E.toInt()
            blobC[0] = 0xFFB01FCF.toInt(); blobC[1] = 0xFF3B34D8.toInt(); blobC[2] = 0xFF8B5CF6.toInt()
        } else {
            bg = scale(mid, 0.075f); glassRgb = scale(mid, 0.09f)
            val pos = arrayOf(floatArrayOf(0.17f, 0f), floatArrayOf(0.95f, 0.10f), floatArrayOf(0.55f, 1.06f))
            val ang = Math.toRadians(p.angle.toDouble())
            for (i in 0..2) {
                val t = (0.5 + (pos[i][0] - 0.5) * Math.cos(ang) + (pos[i][1] - 0.5) * Math.sin(ang)).toFloat().coerceIn(0f, 1f)
                val col = if (t <= 0.5f) mix(rgb(p.c[0]), rgb(p.c[1]), t / 0.5f) else mix(rgb(p.c[1]), rgb(p.c[2]), (t - 0.5f) / 0.5f)
                blobC[i] = col
                val cap = (if (p.vivid) 0.22 else 0.13) / max(lum(col), 0.001)
                if (cap < blobA[i]) blobA[i] = cap.toFloat()
            }
        }
        val blobs = IntArray(3) { alpha(blobC[it], (blobA[it].coerceIn(0f, 0.8f) * 255).toInt()) }
        val night = bg
        val indigo = mix(bg, accA, 0.16f); val dusk = mix(bg, accB, 0.22f)   // só a tela de login usa o degradê vertical
        val glowTop = alpha(blobC[1], (blobA[1] * 255 * 0.7f).toInt().coerceAtMost(255)); val glowBottom = alpha(blobC[2], (blobA[2] * 255 * 0.8f).toInt().coerceAtMost(255))
        if (!violet && !becine) dim = mix(dim, c3, 0.10f)
        // cartões: tinta do matiz do tema a 12% (medido no desktop: cartão ≈ fundo + 14/12/26 no Becine); borda branca 11%
        val tint = mix(mid, Color.WHITE, 0.3f)
        return Palette(false, night, indigo, dusk, accA, accB, onAcc, ink, dim, alpha(tint, 0x1E), alpha(tint, 0x33), 0x1CFFFFFF,
            alpha(glassRgb, 0x99), 0x26FFFFFF, link, glowTop, glowBottom, alpha(glassRgb, 0xD0), blobs, alpha(if (violet) rgb(0x6d5cf6) else c2, 0xBD))
    }

    // ------------------------------------------------------------------ aplicar
    private fun isLight(ctx: Context): Boolean = when (prefs.mode) {
        "light" -> true; "dark" -> false
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES
    }

    fun current(ctx: Context): Palette = derive(find(prefs.themeId), isLight(ctx), prefs.accent)

    /** Copia a paleta para os tokens globais [Brand], liga escala de texto/densidade/raio e ajusta as barras do sistema. */
    fun apply(a: Activity) {
        val pl = current(a)
        Brand.NIGHT = pl.night; Brand.INDIGO = pl.indigo; Brand.DUSK = pl.dusk; Brand.BLUE = pl.accA; Brand.VIOLET = pl.accB
        Brand.ON_ACCENT = pl.onAccent; Brand.INK = pl.ink; Brand.DIM = pl.dim; Brand.FAINT = alpha(pl.dim, 0x99)
        Brand.GLASS = pl.glass; Brand.GLASS_STRONG = pl.glassStrong; Brand.GLASS_STROKE = pl.glassStroke
        Brand.FIELD = pl.field; Brand.FIELD_STROKE = pl.fieldStroke; Brand.LINK = pl.link
        Brand.GLOW_TOP = pl.glowTop; Brand.GLOW_BOTTOM = pl.glowBottom; Brand.NAV_BG = pl.navBg
        Brand.BLOBS = pl.blobs; Brand.BUBBLE_OWN = pl.bubble
        Brand.ACCENT_SOFT = alpha(pl.accB, 0x2A); Brand.ACCENT_LINE = alpha(pl.accB, 0xCC)
        Brand.RIPPLE = if (pl.light) 0x2210163A else 0x33FFFFFF
        Brand.light = pl.light
        Brand.textScale = floatArrayOf(0.92f, 1.0f, 1.12f, 1.25f)[prefs.textStep.coerceIn(0, 3)]
        Brand.spaceK = floatArrayOf(0.88f, 1.0f)[prefs.density.coerceIn(0, 1)]
        Brand.radiusK = floatArrayOf(0.4f, 1.0f, 1.3f)[prefs.radius.coerceIn(0, 2)]
        a.window.statusBarColor = pl.night; a.window.navigationBarColor = pl.dusk
        val flags = if (pl.light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        a.window.decorView.systemUiVisibility = flags
    }

    // ------------------------------------------------------------------ persistência e sincronização
    private const val FILE = "briks_ui"

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val s = sp.getString("theme", null) ?: return
        try { fromJson(JSONObject(s)) } catch (_: Exception) {}
    }

    fun save(ctx: Context, touch: Boolean = true) {
        if (touch) prefs.rev = System.currentTimeMillis()
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("theme", toJson().toString()).apply()
    }

    fun toJson(): JSONObject {
        val items = JSONArray()
        for (p in prefs.custom) items.put(JSONObject().put("id", p.id).put("name", p.name).put("type", 0).put("angle", p.angle.toInt()).put("stops",
            JSONArray().also { st -> p.c.forEachIndexed { i, c -> st.put(JSONObject().put("p", i / 2.0).put("c", String.format("#%06x", c and 0xFFFFFF))) } }))
        return JSONObject().put("active", prefs.themeId).put("items", items)
            .put("android", JSONObject().put("mode", prefs.mode).put("accent", if (prefs.accent == 0) "" else String.format("#%06x", prefs.accent and 0xFFFFFF))
                .put("text", prefs.textStep).put("density", prefs.density).put("radius", prefs.radius)).put("rev", prefs.rev)
    }

    /** Lê o mesmo JSON (local ou vindo de `sync.apply kind:state key:theme`). Devolve false se o valor for mais antigo que o atual. */
    fun fromJson(j: JSONObject, requireNewer: Boolean = false): Boolean {
        val rev = j.optLong("rev", 0)
        if (requireNewer && rev <= prefs.rev) return false
        val n = ThemePrefs(rev = rev)
        n.themeId = j.optString("active", "violeta")
        val items = j.optJSONArray("items") ?: JSONArray()
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i); val st = o.optJSONArray("stops") ?: continue
            if (st.length() < 2) continue
            val cs = IntArray(3) { k -> val idx = if (st.length() >= 3) k else min(k, st.length() - 1)
                (st.getJSONObject(idx).optString("c", "#000000").removePrefix("#").toLongOrNull(16) ?: 0).toInt() }
            n.custom.add(Preset(o.optString("id"), o.optString("name", "Meu gradiente"), o.optDouble("angle", 135.0).toFloat(), cs, custom = true))
        }
        j.optJSONObject("android")?.let { a ->
            n.mode = a.optString("mode", "dark").let { if (it in setOf("dark", "light", "auto")) it else "dark" }
            n.accent = a.optString("accent", "").removePrefix("#").toLongOrNull(16)?.toInt() ?: 0
            n.textStep = a.optInt("text", 1).coerceIn(0, 3); n.density = a.optInt("density", 1).coerceIn(0, 1); n.radius = a.optInt("radius", 1).coerceIn(0, 2)
        }
        prefs = n
        if (all().none { it.id == n.themeId }) n.themeId = "violeta"
        return true
    }

    fun update(block: ThemePrefs.() -> Unit) { prefs.block() }
}
