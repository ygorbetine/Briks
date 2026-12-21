package app.briks.mobile.ui.dock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.briks.mobile.R
import app.briks.mobile.ui.*
import kotlin.math.abs
import kotlin.math.exp

/** Um bloco do Espaço: id estável (guardado no layout), título, ícone e o conteúdo. */
class DockPanel(val id: String, val title: String, val icon: Int, val content: View)

/**
 * Blocos modulares (ideia do dock do PC): cada bloco é uma folha da árvore [Dock]; as divisórias arrastam, pressionar e segurar o
 * título levanta o bloco e o solta em outra zona (a prévia é o layout já reajustado, com a mesma função de soltar), blocos entram e
 * saem, tudo anima por interpolação exponencial e o layout é lembrado por orientação.
 */
class DockLayout(
    private val c: Context,
    private val key: String,
    val panels: List<DockPanel>,
    private val defaultTree: (portrait: Boolean) -> Node,
    private val onChanged: () -> Unit = {},
) : ViewGroup(c) {
    private val prefs = c.getSharedPreferences("briks_ui", Context.MODE_PRIVATE)
    private val known = panels.map { it.id }.toSet()
    private val frames = LinkedHashMap<String, PanelFrame>()
    private var tree: Node = Leaf(panels.first().id)
    private var preview: Node? = null
    private var orient = ""
    private val cur = HashMap<String, Rc>()
    private val gap get() = c.dpf(10f)
    private val stripPx get() = c.dpf(52f)
    private val minW get() = c.dpf(150f)      // cabe o título e os dois botões (cabeçalho compacto)
    private val minH get() = c.dpf(96f)
    private var collapsed: Set<String> = emptySet()
    val collapsedIds get() = collapsed
    private var dragId: String? = null
    private var dragTarget: Pair<String, Zone>? = null
    private var pendingZone: Pair<String, Zone>? = null
    private var pendingSince = 0L
    private var resizing: Divider? = null
    private var lastTick = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slop = c.dpf(14f)

    val dragging get() = dragId != null
    val count get() = Dock.count(tree)
    fun absent(): List<DockPanel> = panels.filter { it.id !in Dock.ids(tree) }
    fun layoutText() = Dock.encode(tree)

    init {
        clipChildren = false; clipToPadding = false
        for (p in panels) { val f = PanelFrame(p); frames[p.id] = f; addView(f); f.visibility = View.GONE }
        setWillNotDraw(false)
    }

    private fun areaR() = Rc(0f, 0f, width.toFloat(), height.toFloat())
    private fun targets(): Map<String, Rc> = Dock.layout(preview ?: tree, areaR(), gap, collapsed, stripPx)

    // ---------------------------------------------------------------- orientação e persistência
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0 || h <= 0) return
        val o = if (h >= w) "p" else "l"
        if (o != orient) {
            if (orient.isNotEmpty()) save()
            orient = o
            val saved = prefs.getString("dock_${key}_$o", null)
            tree = (saved?.let { Dock.decode(it, known) }) ?: defaultTree(o == "p")
            // layout guardado com blocos mais estreitos que o mínimo atual volta ao padrão
            if (saved != null && !Dock.fits(tree, areaR(), gap, minW, minH, collapsed, stripPx)) tree = defaultTree(o == "p")
            collapsed = (prefs.getString("dock_${key}_${o}_c", "") ?: "").split(',').filter { it in known && it in Dock.ids(tree) }.toSet()
            preview = null; syncVisibility(false); snapNow()   // visibilidade primeiro: ela inicia os blocos novos 'encolhidos'; o snap os leva ao lugar
        } else snapNow()
    }

    private fun save() { if (orient.isNotEmpty()) prefs.edit().putString("dock_${key}_$orient", Dock.encode(tree)).putString("dock_${key}_${orient}_c", collapsed.joinToString(",")).apply() }

    /** Aplica um layout em texto (ex.: V(0.4,L(amigos),L(chamada))); inválido é ignorado. */
    fun setLayoutText(t: String) { val n = Dock.decode(t, known) ?: return; tree = n; collapsed = emptySet(); preview = null; save(); syncVisibility(false); snapNow() }

    /** Layout pronto: só um ponto de partida, o usuário muda tudo depois. Blocos fora dele saem da tela (a chamada segue viva). */
    fun applyPreset(p: Preset) {
        val (t0, col0) = p.build(orient != "l")
        if (!Dock.ids(t0).all { it in known }) return
        var t = t0; var col = col0
        if (!Dock.fits(t, areaR(), gap, minW, minH, col, stripPx)) {
            // não cabe (ex.: grade em paisagem): adapta. 1) todos em linha/coluna; 2) tira o último bloco até caber
            val ids = Dock.ids(t0).toMutableList()
            val land = orient == "l"
            fun chain(l: List<String>): Node { var n: Node = Leaf(l.last()); for (i in l.size - 2 downTo 0) n = Split(!land, 1f / (l.size - i), Leaf(l[i]), n); return n }
            while (true) {
                val cand = chain(ids); val cc = col0.filter { it in ids }.toSet()
                if (Dock.fits(cand, areaR(), gap, minW, minH, cc, stripPx) || ids.size == 1) { t = cand; col = cc; break }
                ids.removeAt(ids.size - 1)
            }
        }
        tree = t; collapsed = col; preview = null; save(); syncVisibility(true); animateToTargets(); onChanged()
    }
    /** Recolhe o bloco numa faixa estreita (ou expande de volta). */
    fun toggleCollapse(id: String) {
        if (id !in Dock.ids(tree)) return
        collapsed = if (id in collapsed) collapsed - id else collapsed + id
        frames[id]?.setCollapsed(id in collapsed); save(); animateToTargets(); onChanged()
    }
    fun ratioOf(i: Int): Float { val d = Dock.dividers(tree, areaR(), gap, collapsed, stripPx)[i]; var n = tree; for (b in d.path) n = if (!b) (n as Split).a else (n as Split).b; return (n as Split).ratio }

    fun resetLayout() { tree = defaultTree(orient != "l"); collapsed = emptySet(); preview = null; save(); syncVisibility(true); animateToTargets(); onChanged() }

    private fun syncVisibility(animate: Boolean) {
        for ((id, f) in frames) f.setCollapsed(id in collapsed)
        val inTree = Dock.ids(tree).toSet()
        for ((id, f) in frames) {
            if (id in inTree) {
                if (f.visibility != View.VISIBLE) {
                    f.visibility = View.VISIBLE
                    cur[id] = targets()[id]?.let { shrunk(it) } ?: Rc(0f, 0f, 0f, 0f)
                    if (animate) { f.alpha = 0f; f.animate().alpha(1f).setDuration(180).start() } else f.alpha = 1f
                }
            } else if (f.visibility == View.VISIBLE) {
                if (animate) f.animate().alpha(0f).setDuration(140).withEndAction { if (id !in Dock.ids(tree)) f.visibility = View.GONE; f.alpha = 1f }.start() else f.visibility = View.GONE
            }
        }
    }
    private fun shrunk(r: Rc) = Rc(r.x + r.w * 0.06f, r.y + r.h * 0.06f, r.w * 0.88f, r.h * 0.88f)

    // ---------------------------------------------------------------- animação (exponencial, tau 55 ms como no PC)
    private fun snapNow() { val t = targets(); for ((id, r) in t) cur[id] = r; requestLayout(); invalidate() }
    /** Termina as animações na hora (renders e testes). */
    fun finishAnimations() {
        snapNow(); val inTree = Dock.ids(tree).toSet()
        for ((id, f) in frames) { f.animate().cancel(); f.alpha = 1f; f.visibility = if (id in inTree) View.VISIBLE else View.GONE }
    }

    private fun animateToTargets() { lastTick = 0L; postOnAnimation(tick) }
    private val tick = object : Runnable {
        override fun run() {
            val now = System.nanoTime(); val dt = if (lastTick == 0L) 1f / 60f else ((now - lastTick) / 1e9f).coerceAtMost(0.05f); lastTick = now
            val k = 1f - exp(-dt / 0.055f)
            var moving = false
            for ((id, t) in targets()) {
                val c0 = cur[id] ?: t
                val nx = c0.x + (t.x - c0.x) * k; val ny = c0.y + (t.y - c0.y) * k; val nw = c0.w + (t.w - c0.w) * k; val nh = c0.h + (t.h - c0.h) * k
                val done = abs(t.x - nx) < 0.5f && abs(t.y - ny) < 0.5f && abs(t.w - nw) < 0.5f && abs(t.h - nh) < 0.5f
                cur[id] = if (done) t else Rc(nx, ny, nw, nh); if (!done) moving = true
            }
            requestLayout(); invalidate()
            if (moving) postOnAnimation(this) else lastTick = 0L
        }
    }

    // ---------------------------------------------------------------- medida e posição
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(resolveSize(suggestedMinimumWidth, wSpec), resolveSize(suggestedMinimumHeight, hSpec))
        for ((id, f) in frames) {
            if (f.visibility == View.GONE) continue
            val r = cur[id] ?: continue
            f.measure(MeasureSpec.makeMeasureSpec(r.w.toInt().coerceAtLeast(0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(r.h.toInt().coerceAtLeast(0), MeasureSpec.EXACTLY))
        }
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for ((id, f) in frames) {
            if (f.visibility == View.GONE) continue
            val q = cur[id] ?: continue
            val fw = q.w.toInt().coerceAtLeast(0); val fh = q.h.toInt().coerceAtLeast(0)
            if (f.measuredWidth != fw || f.measuredHeight != fh) f.measure(MeasureSpec.makeMeasureSpec(fw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(fh, MeasureSpec.EXACTLY))   // nunca lay out sem medir (filhos ficavam com altura 0)
            f.layout(q.x.toInt(), q.y.toInt(), (q.x + q.w).toInt(), (q.y + q.h).toInt())
        }
    }

    // ---------------------------------------------------------------- divisórias: alça desenhada e arraste
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val dg = dragId
        if (dg != null) {   // zona de destino em destaque: o espaço onde o bloco vai ficar ao soltar
            val r = cur[dg] ?: return
            paint.color = (Brand.VIOLET and 0xFFFFFF) or (0x2A shl 24)
            canvas.drawRoundRect(android.graphics.RectF(r.x, r.y, r.r, r.b), c.rpx(20f), c.rpx(20f), paint)
            return
        }
        for (d in Dock.dividers(tree, areaR(), gap, collapsed, stripPx)) {
            if (d.locked) continue
            val active = resizing === d || (resizing != null && resizing!!.path == d.path)
            paint.color = if (active) Brand.VIOLET else (Brand.DIM and 0xFFFFFF) or (0x88 shl 24)
            val cx = d.strip.x + d.strip.w / 2; val cy = d.strip.y + d.strip.h / 2
            val len = c.dpf(if (active) 56f else 40f); val th = c.dpf(if (active) 5f else 4f)
            val rr = if (d.vertical) android.graphics.RectF(cx - len / 2, cy - th / 2, cx + len / 2, cy + th / 2) else android.graphics.RectF(cx - th / 2, cy - len / 2, cx + th / 2, cy + len / 2)
            canvas.drawRoundRect(rr, th, th, paint)
        }
    }

    private fun dividerAt(x: Float, y: Float): Divider? = Dock.dividers(tree, areaR(), gap, collapsed, stripPx).firstOrNull {
        val s = it.strip
        !it.locked && x >= s.x - (if (it.vertical) 0f else slop) && x < s.r + (if (it.vertical) 0f else slop) && y >= s.y - (if (it.vertical) slop else 0f) && y < s.b + (if (it.vertical) slop else 0f)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (dragId != null) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { val d = dividerAt(e.x, e.y); if (d != null) { resizing = d; parent?.requestDisallowInterceptTouchEvent(true); invalidate(); return true } }
        return false
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val d = resizing ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> setRatio(d, e.x, e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { resizing = null; save(); onChanged(); invalidate() }
        }
        return true
    }
    private fun setRatio(d: Divider, x: Float, y: Float) {
        val p = d.parent
        val ratio = if (d.vertical) (y - p.y - gap / 2) / (p.h - gap) else (x - p.x - gap / 2) / (p.w - gap)
        val b = Dock.ratioBounds(tree, d.path, areaR(), gap, minW, minH, collapsed, stripPx)
        tree = Dock.resize(tree, d.path, if (b != null) ratio.coerceIn(b.first, b.second) else ratio); snapNow()
    }
    /** Para testes/renders: arrasta a divisória de índice [i] para a proporção [ratio] (sem toque). */
    fun debugResize(i: Int, ratio: Float) { val d = Dock.dividers(tree, areaR(), gap, collapsed, stripPx)[i]; resizing = d; setRatioValue(d, ratio); invalidate() }
    private fun setRatioValue(d: Divider, ratio: Float) { val b = Dock.ratioBounds(tree, d.path, areaR(), gap, minW, minH, collapsed, stripPx); tree = Dock.resize(tree, d.path, if (b != null) ratio.coerceIn(b.first, b.second) else ratio); snapNow() }
    fun debugEndResize() { resizing = null; invalidate() }

    // ---------------------------------------------------------------- arrastar bloco (pressionar e segurar o título)
    fun beginDrag(id: String) {
        if (dragId != null || count < 2) return
        dragId = id; dragTarget = null; pendingZone = null; preview = null
        parent?.requestDisallowInterceptTouchEvent(true)
        frames[id]?.apply { setDragging(true); bringToFront(); performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
        invalidate()
    }
    /** [x],[y] em coordenadas deste componente. */
    fun dragMove(x: Float, y: Float) {
        val id = dragId ?: return
        // a zona é medida no layout ATUAL (estável: evita realimentação); a primeira vale na hora, uma nova só depois de 0,10 s
        val z = Dock.zoneAt(Dock.layout(tree, areaR(), gap, collapsed, stripPx), x, y, exclude = id) ?: return
        if (dragTarget == null) { applyZone(id, z); return }
        if (z == dragTarget) { pendingZone = null; return }
        val now = System.currentTimeMillis()
        if (pendingZone != z) { pendingZone = z; pendingSince = now; postDelayed({ if (pendingZone == z && dragId == id) { applyZone(id, z); pendingZone = null } }, 110) }
        else if (now - pendingSince >= 100) { applyZone(id, z); pendingZone = null }
    }
    private fun applyZone(id: String, z: Pair<String, Zone>) {
        val t = Dock.move(tree, id, z.first, z.second)
        if (!Dock.fits(t, areaR(), gap, minW, minH, collapsed, stripPx)) return   // não cabe (tamanho mínimo): zona inválida
        dragTarget = z; preview = t; animateToTargets()
    }
    fun endDrag(commit: Boolean) {
        val id = dragId ?: return
        dragId = null
        if (commit && preview != null) { tree = preview!!; save(); onChanged() }
        preview = null; dragTarget = null; pendingZone = null
        frames[id]?.setDragging(false)
        animateToTargets(); invalidate()
    }
    /** Para testes/renders: levanta [id] e o leva até o ponto, com a prévia já aplicada. */
    fun debugDrag(id: String, x: Float, y: Float) { beginDrag(id); val z = Dock.zoneAt(Dock.layout(tree, areaR(), gap, collapsed, stripPx), x, y, exclude = id); if (z != null) applyZone(id, z); finishAnimations() }

    // ---------------------------------------------------------------- adicionar / fechar
    /** false se já está na tela ou não cabe (tamanho mínimo). */
    fun addPanel(id: String): Boolean {
        if (id !in known || id in Dock.ids(tree)) return false
        val t = Dock.add(tree, areaR(), gap, id)
        if (!Dock.fits(t, areaR(), gap, minW, minH, collapsed, stripPx)) return false
        tree = t; save(); syncVisibility(true); animateToTargets(); onChanged(); return true
    }
    fun closePanel(id: String) {
        val t = Dock.remove(tree, id) ?: return
        tree = t; collapsed = collapsed - id; save(); syncVisibility(true); animateToTargets(); onChanged()
    }

    // ---------------------------------------------------------------- moldura de cada bloco
    private inner class PanelFrame(val p: DockPanel) : LinearLayout(c) {
        private val radius = c.rpx(20f)
        private val title = c.label(p.title, 14f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        private val head = LinearLayout(c).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(12), 0, c.dp(4), 0) }
        private var lift = false
        private var foldBtn: View? = null
        private var closeBtn: View? = null
        private val dragIcon = c.icon(R.drawable.ic_drag, Brand.FAINT, 14)
        private val typeIcon = c.icon(p.icon, Brand.DIM, 18)
        private var folded = false
        private var narrow = false
        /** Bloco estreito: some a alça e o ícone e os botões encolhem, para o título caber inteiro. */
        private fun applyWidth() {
            val small = narrow && !folded
            dragIcon.visibility = if (folded || small) View.GONE else View.VISIBLE
            typeIcon.visibility = if (small) View.GONE else View.VISIBLE
            (title.layoutParams as LayoutParams).marginStart = if (small) 0 else c.dp(8)
            for (b in listOfNotNull(foldBtn, closeBtn)) {
                val s = c.dp(if (small) 32 else 40); val pad = c.dp(if (small) 7 else if (b === closeBtn) 10 else 11)
                b.layoutParams.width = s; b.layoutParams.height = s; b.setPadding(pad, pad, pad, pad)
            }
            head.setPadding(c.dp(if (folded) 4 else if (small) 10 else 12), 0, c.dp(4), 0)
        }
        override fun onMeasure(w: Int, h: Int) {
            val small = MeasureSpec.getSize(w) < c.dp(220)
            if (small != narrow) { narrow = small; applyWidth() }
            super.onMeasure(w, h)
        }
        fun setCollapsed(on: Boolean) {
            folded = on
            p.content.visibility = if (on) View.GONE else View.VISIBLE
            title.visibility = if (on) View.GONE else View.VISIBLE
            dragIcon.visibility = if (on) View.GONE else View.VISIBLE
            closeBtn?.visibility = if (on) View.GONE else View.VISIBLE
            foldBtn?.rotation = if (on) -90f else 0f
            foldBtn?.contentDescription = (if (on) "Expandir bloco " else "Recolher bloco ") + p.title
            head.gravity = Gravity.CENTER_VERTICAL or (if (on) Gravity.CENTER_HORIZONTAL else Gravity.START)
            applyWidth()
        }
        init {
            orientation = VERTICAL
            background = c.glass(20f)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, radius) } }
            head.addView(dragIcon, LayoutParams(c.dp(14), c.dp(14)))
            head.addView(typeIcon, LayoutParams(c.dp(18), c.dp(18)).apply { marginStart = c.dp(8) })
            head.addView(title, LayoutParams(0, -2, 1f).apply { marginStart = c.dp(8) })
            val fold = c.icon(R.drawable.ic_collapse, Brand.DIM, 18).apply { setPadding(c.dp(11), c.dp(11), c.dp(11), c.dp(11)); contentDescription = "Recolher bloco ${p.title}"; background = c.ripple(c.rounded(0, 16f), 16f) }
            fold.setOnClickListener { toggleCollapse(p.id) }
            foldBtn = fold
            head.addView(fold, LayoutParams(c.dp(40), c.dp(40)))
            val x = c.icon(R.drawable.ic_close, Brand.DIM, 16).apply { setPadding(c.dp(10), c.dp(10), c.dp(10), c.dp(10)); contentDescription = "Fechar bloco ${p.title}"; background = c.ripple(c.rounded(0, 16f), 16f, oval = true) }
            x.setOnClickListener { closePanel(p.id) }
            closeBtn = x
            head.addView(x, LayoutParams(c.dp(40), c.dp(40)))
            addView(head, LayoutParams(-1, c.dp(40)))
            addView(p.content, LayoutParams(-1, 0, 1f))
            // pressionar e segurar o título levanta o bloco; depois é só arrastar e soltar
            var down = false; var lx = 0f; var ly = 0f; var sx = 0f; var sy = 0f
            val hold = Runnable { if (down) { beginDrag(p.id) } }
            head.setOnTouchListener { v, e ->
                val loc = IntArray(2); this@DockLayout.getLocationOnScreen(loc)
                val gx = e.rawX - loc[0]; val gy = e.rawY - loc[1]
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { down = true; sx = e.rawX; sy = e.rawY; v.postDelayed(hold, 350); true }
                    MotionEvent.ACTION_MOVE -> {
                        if (dragging) { dragMove(gx, gy) }
                        else if (abs(e.rawX - sx) > c.dpf(10f) || abs(e.rawY - sy) > c.dpf(10f)) { down = false; v.removeCallbacks(hold) }
                        true
                    }
                    MotionEvent.ACTION_UP -> { down = false; v.removeCallbacks(hold); if (dragging) endDrag(true); true }
                    MotionEvent.ACTION_CANCEL -> { down = false; v.removeCallbacks(hold); if (dragging) endDrag(false); true }
                    else -> true
                }
            }
        }
        fun setDragging(on: Boolean) {
            lift = on
            background = if (on) c.rounded(Brand.GLASS_STRONG, 20f, Brand.VIOLET, 2) else c.glass(20f)
            title.setTextColor(if (on) Brand.VIOLET else Brand.INK)
            translationZ = if (on) c.dpf(8f) else 0f
        }
    }
}
