package mx.mikescustoms.videovox

import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/** Reflejo de una imagen con desvanecido (como en el iPod). */
class ReflectionView(ctx: Context) : View(ctx) {
    var bitmap: Bitmap? = null; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    override fun onDraw(c: Canvas) {
        val b = bitmap ?: return
        val w = width.toFloat(); val h = height.toFloat(); if (w <= 0 || h <= 0) return
        val sc = c.saveLayer(0f, 0f, w, h, null)
        c.save(); c.scale(1f, -1f, 0f, h / 2)
        // La imagen completa a lo ancho, volteada: se ve la parte de abajo del video.
        val full = w * 9 / 16
        val k = maxOf(w / b.width, full / b.height)
        val dw = b.width * k; val dh = b.height * k
        c.drawBitmap(b, null, RectF((w - dw) / 2, h - (full + dh) / 2, (w + dw) / 2, h - (full - dh) / 2), p)
        c.restore()
        fade.shader = LinearGradient(0f, 0f, 0f, h, white(0.25f), 0, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, fade)
        c.restoreToCount(sc)
    }
}

/** Una portada del carrusel: el frente (imagen + reflejo) y la parte de atrás con los capítulos. */
class FlowCell(ctx: Context) : FrameLayout(ctx) {
    val front = FrameLayout(ctx)
    val thumb = ThumbView(ctx, 6f.dp)
    val reflection = ReflectionView(ctx)
    val badge = ctx.semibold(10f).apply {
        text = "  VISTA PREVIA  "; setTextColor(Color.WHITE); background = roundRect(black(0.6f), 6f.dp); visibility = View.GONE; gravity = Gravity.CENTER
    }
    val back = FrameLayout(ctx)
    private val backTitle = ctx.label(13f, bold = true).apply { setTextColor(Color.WHITE) }
    val playButton = ctx.semibold(13f).apply { text = "Reproducir"; gravity = Gravity.CENTER; setTextColor(Theme.onAccent); background = roundRect(Theme.accent, 14f.dp); isClickable = true }
    private val list = RecyclerView(ctx)
    var chapters: List<Chapter> = emptyList(); private set
    var onChapter: ((Chapter) -> Unit)? = null
    var flipped = false; private set
    var video: Video? = null; private set

    init {
        clipChildren = false
        front.clipChildren = false
        front.addView(thumb); front.addView(reflection)
        thumb.addView(badge, FrameLayout.LayoutParams(WRAP, 18.dp, Gravity.TOP or Gravity.START).apply { leftMargin = 8.dp; topMargin = 8.dp })
        addView(front, LayoutParams(MATCH, MATCH))
        back.visibility = View.GONE
        back.background = roundRect(hex(0x16161B, 0.96f), 6f.dp, white(0.2f), 1)
        back.clipToOutline = true
        list.layoutManager = LinearLayoutManager(ctx)
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = chapters.size
            override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
                val row = ctx.hstack(8.dp).apply { setPadding(10.dp, 0, 10.dp, 0); layoutParams = RecyclerView.LayoutParams(MATCH, 30.dp); isClickable = true }
                row.add(ctx.semibold(12f).apply { setTextColor(Color.WHITE) }, 0, WRAP, 1f)
                row.add(ctx.label(11f).apply { setTextColor(white(0.6f)) }, WRAP, WRAP)
                return object : RecyclerView.ViewHolder(row) {}
            }
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                val row = h.itemView as LinearLayout
                (row.getChildAt(0) as TextView).text = "${i + 1}. ${chapters[i].title}"
                (row.getChildAt(1) as TextView).text = formatTime(chapters[i].start)
                row.setOnClickListener { onChapter?.invoke(chapters[i]) }
            }
        }
        back.addView(backTitle); back.addView(playButton); back.addView(list)
        addView(back)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = w * 9 / 16
        fun place(v: View, x: Int, y: Int, vw: Int, vh: Int) { v.measure(MeasureSpec.makeMeasureSpec(vw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(vh, MeasureSpec.EXACTLY)); v.layout(x, y, x + vw, y + vh) }
        place(front, 0, 0, w, b - t)
        place(thumb, 0, 0, w, h)
        place(reflection, 0, h + 3.dp, w, maxOf(b - t - h - 3.dp, 0))
        badge.measure(0, 0); badge.layout(8.dp, 8.dp, 8.dp + badge.measuredWidth, 8.dp + 18.dp)
        thumb.overlayView?.let { it.layout(0, 0, w, h) }
        place(back, 0, 0, w, h)
        place(backTitle, 10.dp, 6.dp, maxOf(w - 110.dp, 0), 24.dp)
        place(playButton, w - 98.dp, 5.dp, 90.dp, 28.dp)
        place(list, 0, 36.dp, w, maxOf(h - 36.dp, 0))
    }

    fun configure(v: Video) {
        video = v
        thumb.show(v); thumb.progress = v.progressFraction
        reflection.bitmap = Thumbnails.cached(v.id)
        if (reflection.bitmap == null) Thumbnails.image(v) { b -> if (video?.id == v.id) reflection.bitmap = b }
        backTitle.text = v.title
        if (flipped) setFlipped(false, false)
        setPreview(null)
    }

    fun setPreview(view: View?) {
        (view?.parent as? ViewGroup)?.removeView(view)
        thumb.overlayView = view
        badge.visibility = if (view == null) View.GONE else View.VISIBLE
        badge.bringToFront()
    }

    fun showChapters(c: List<Chapter>) { chapters = c; list.adapter?.notifyDataSetChanged() }

    /** Se voltea como en el iPod (media vuelta sobre el eje vertical). */
    fun setFlipped(f: Boolean, animated: Boolean) {
        flipped = f
        val swap = { front.visibility = if (f) View.GONE else View.VISIBLE; back.visibility = if (f) View.VISIBLE else View.GONE }
        if (!animated) { swap(); return }
        cameraDistance = 8000f * resources.displayMetrics.density
        val dir = if (f) 1f else -1f
        animate().rotationY(90f * dir).setDuration(220).withEndAction {
            swap(); rotationY = -90f * dir
            animate().rotationY(0f).setDuration(220).start()
        }.start()
    }
}

/** Carrusel de portadas (como Cover Flow del iPod, pero con video). */
class FlowScreen(act: MainActivity, private val videos: List<Video>) : Overlay(act), Rotatable {
    private val ctx = act
    private lateinit var box: FrameLayout
    private val list = RecyclerView(ctx)
    private val lm = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
    private val closeB = ctx.roundButton(Icons.close(), 40)
    private val titleL = ctx.label(22f, bold = true).apply { gravity = Gravity.CENTER }
    private val subL = ctx.label(13f).apply { gravity = Gravity.CENTER }
    private var current = -1
    private var itemW = 0
    private var preview: ExoPlayer? = null
    private var previewView: TextureView? = null
    private var zooming = false

    override fun build(): View {
        box = object : FrameLayout(ctx) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); layoutAll() }
        }
        box.addView(STGBackgroundView(ctx), FrameLayout.LayoutParams(MATCH, MATCH))
        box.isClickable = true
        list.layoutManager = lm
        list.clipChildren = false; list.clipToPadding = false
        list.overScrollMode = View.OVER_SCROLL_NEVER
        LinearSnapHelper().attachToRecyclerView(list)
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = videos.size
            override fun onCreateViewHolder(p: ViewGroup, t: Int) = object : RecyclerView.ViewHolder(FlowCell(ctx)) {}
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                val c = h.itemView as FlowCell
                c.layoutParams = RecyclerView.LayoutParams(itemW, (itemW * 9 / 16 * 1.4f).toInt())
                c.rotationY = 0f
                c.configure(videos[i])
                c.playButton.setOnClickListener { play(videos[i], null) }
                c.onChapter = { ch -> play(videos[i], ch.start) }
                if (i == current) attachPreview(c)
                val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(e: MotionEvent) = true
                    override fun onSingleTapUp(e: MotionEvent): Boolean { tapped(h.bindingAdapterPosition, c); return true }
                    override fun onLongPress(e: MotionEvent) { longPressed(h.bindingAdapterPosition, c) }
                })
                c.front.setOnTouchListener { _, e -> gd.onTouchEvent(e); false }
                c.front.isClickable = true
            }
        }
        // Las portadas se enciman: la del centro va hasta arriba.
        list.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(out: Rect, v: View, parent: RecyclerView, s: RecyclerView.State) {
                val pos = parent.getChildAdapterPosition(v)
                val overlap = (itemW * 0.42f).toInt()
                out.left = if (pos == 0) 0 else -overlap / 2
                out.right = if (pos == videos.size - 1) 0 else -overlap / 2
            }
        })
        list.setChildDrawingOrderCallback { count, i ->
            val mid = list.width / 2f
            val order = (0 until count).sortedByDescending { abs(list.getChildAt(it).let { c -> c.left + c.width / 2f } - mid) }
            order[i]
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) { transform(); centerChanged(false) }
        })
        box.addView(list)
        box.addView(closeB); box.addView(titleL); box.addView(subL)
        if (!act.tablet) closeB.visibility = View.GONE   // en teléfono se sale girando
        closeB.onTap { close() }
        box.listen(Events.SETTINGS) { paint() }
        paint()
        return box
    }

    private fun paint() { val t = Theme.current; titleL.setTextColor(t.fg); subL.setTextColor(t.fg2) }

    override fun onShow() {
        WindowInsetsHelper.hideStatus(act, true)
        list.post { list.scrollToPosition(0); list.post { transform(); centerChanged(true) } }
    }

    /** La app pasó a segundo plano o regresó. */
    fun active(on: Boolean) { if (!on) stopPreview() else if (act.overlays.lastOrNull() === this) centerChanged(true) }
    override fun back(): Boolean { if (act.tablet) return false; act.moveTaskToBack(true); return true }

    override fun onClose() { stopPreview(); WindowInsetsHelper.hideStatus(act, false) }
    override fun rotated() { val i = maxOf(current, 0); box.post { box.requestLayout(); list.post { scrollTo(i, false) } } }

    private fun layoutAll() {
        val W = box.width; val H = box.height; if (W == 0) return
        val sl = maxOf(act.insetLeft, 16.dp); val st = maxOf(act.insetTop, 12.dp); val sb = maxOf(act.insetBottom, 10.dp)
        fun place(v: View, x: Int, y: Int, w: Int, h: Int) { v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); v.layout(x, y, x + w, y + h) }
        place(closeB, sl, st, 40.dp, 40.dp)
        val ch = maxOf(H - 140.dp - 20.dp, 120.dp)
        val newW = minOf(ch * 0.62f * 16 / 9, W * 0.5f).toInt()
        val side = (W - newW) / 2
        if (newW != itemW) {
            itemW = newW
            list.setPadding(side, 0, side, 0)
            list.adapter?.notifyDataSetChanged()
            list.invalidateItemDecorations()
        }
        place(list, 0, st + 40.dp, W, ch)
        place(titleL, 20.dp, H - sb - 58.dp, W - 40.dp, 28.dp)
        place(subL, 20.dp, H - sb - 28.dp, W - 40.dp, 18.dp)
        list.post { transform() }
    }

    /** Perspectiva tipo iPod: las de los lados giran y se apilan. */
    private fun transform() {
        val mid = list.width / 2f
        if (itemW == 0) return
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i) as? FlowCell ?: continue
            val d = (c.left + c.width / 2f - mid) / itemW
            val k = (d * 1.6f).coerceIn(-1f, 1f)
            c.cameraDistance = 7000f * ctx.resources.displayMetrics.density
            if (!c.flipped || abs(d) > 0.1f) c.rotationY = -k * 60f
            c.pivotX = c.width / 2f; c.pivotY = c.height / 2f
            val s = 1f - abs(k) * 0.18f
            c.scaleX = s; c.scaleY = s
            c.translationX = if (abs(d) > 0.6f) (if (d > 0) itemW * 0.12f else -itemW * 0.12f) else 0f
        }
        list.invalidate()
    }

    private fun centerIndex(): Int {
        val mid = list.width / 2f
        var best = -1; var bd = Float.MAX_VALUE
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i); val d = abs(c.left + c.width / 2f - mid)
            if (d < bd) { bd = d; best = list.getChildAdapterPosition(c) }
        }
        return best
    }

    private fun cellAt(i: Int) = lm.findViewByPosition(i) as? FlowCell

    private fun centerChanged(force: Boolean) {
        val i = centerIndex(); if (i < 0) return
        if (!force && i == current) return
        cellAt(current)?.let { it.setPreview(null); if (it.flipped) it.setFlipped(false, true) }
        current = i
        val v = videos[i]
        titleL.text = v.title
        var s = v.subtitle
        if (v.duration > 0) s += " · " + formatTime(v.duration)
        subL.text = "$s · toca para ver · deja presionado para los capítulos"
        startPreview(v)
    }

    private fun scrollTo(i: Int, smooth: Boolean) {
        val c = cellAt(i)
        if (c != null) { val dx = (c.left + c.width / 2) - list.width / 2; if (smooth) list.smoothScrollBy(dx, 0) else list.scrollBy(dx, 0) }
        else lm.scrollToPositionWithOffset(i, (list.width - itemW) / 2 - list.paddingLeft)
    }

    private fun tapped(i: Int, c: FlowCell) {
        if (i < 0) return
        if (i != current) { scrollTo(i, true); return }
        // Tocar la del centro: zoom y a reproducir. (Si estaba volteada, regresa al frente.)
        if (c.flipped) { c.setFlipped(false, true); return }
        zoomAndPlay(c, videos[i])
    }

    /** Dejar presionada la del centro la voltea y muestra los capítulos. */
    private fun longPressed(i: Int, c: FlowCell) {
        if (i != current) return
        c.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val v = videos[i]
        if (!c.flipped) {
            c.showChapters(Chapters.automatic(v.duration))
            Chapters.load(ctx, v, v.duration) { list, _ -> c.showChapters(list) }
        }
        c.setFlipped(!c.flipped, true)
    }

    /** La portada crece hasta llenar la pantalla y arranca el video. */
    private fun zoomAndPlay(c: FlowCell, v: Video) {
        if (zooming) return
        zooming = true
        val loc = IntArray(2); c.thumb.getLocationInWindow(loc)
        val bl = IntArray(2); box.getLocationInWindow(bl)
        val zoom = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.BLACK); setImageDrawable(c.thumb.image.drawable) }
        val sw = (c.thumb.width * c.scaleX).toInt(); val sh = (c.thumb.height * c.scaleY).toInt()
        val dim = View(ctx).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
        box.addView(dim, FrameLayout.LayoutParams(MATCH, MATCH))
        box.addView(zoom, FrameLayout.LayoutParams(sw, sh))
        zoom.x = (loc[0] - bl[0]).toFloat(); zoom.y = (loc[1] - bl[1]).toFloat()
        c.alpha = 0f
        val W = box.width.toFloat(); val H = box.height.toFloat()
        var ew = W; var eh = H
        if (W / H > 16f / 9) ew = H * 16 / 9 else eh = W * 9 / 16
        zoom.pivotX = 0f; zoom.pivotY = 0f
        zoom.animate().x((W - ew) / 2).y((H - eh) / 2).scaleX(ew / sw).scaleY(eh / sh).setDuration(420)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).withEndAction {
                stopPreview()
                act.present(PlayerScreen(act, v, null), fade = false)
                box.postDelayed({ box.removeView(zoom); box.removeView(dim); c.alpha = 1f; zooming = false }, 300)
            }.start()
        dim.animate().alpha(1f).setDuration(420).start()
    }

    // Vista previa muda del video del centro.
    private fun startPreview(v: Video) {
        stopPreview()
        if (Settings.lite || v.isRemote) return   // de la nube no se gastan datos en la vista previa
        val p = ExoPlayer.Builder(ctx).build()
        p.volume = 0f
        p.repeatMode = Player.REPEAT_MODE_ONE
        p.setMediaItem(MediaItem.fromUri(v.uri))
        p.prepare()
        p.seekTo(((if (v.duration > 0) v.duration * 0.2 else 30.0) * 1000).toLong())
        p.playWhenReady = true
        preview = p
        val tv = TextureView(ctx)
        // El video se ve recortado para llenar la portada, igual que la imagen.
        p.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(s: androidx.media3.common.VideoSize) {
                if (s.width == 0) return
                tv.post {
                    val vw = tv.width.toFloat(); val vh = tv.height.toFloat(); if (vw == 0f) return@post
                    val ar = s.width * s.pixelWidthHeightRatio / s.height
                    val m = Matrix()
                    if (ar > vw / vh) m.setScale(ar / (vw / vh), 1f, vw / 2, vh / 2) else m.setScale(1f, (vw / vh) / ar, vw / 2, vh / 2)
                    tv.setTransform(m)
                }
            }
        })
        p.setVideoTextureView(tv)
        previewView = tv
        cellAt(current)?.let { attachPreview(it) }
    }

    private fun attachPreview(c: FlowCell) { previewView?.let { c.setPreview(it) } }

    private fun stopPreview() {
        previewView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        cellAt(current)?.setPreview(null)
        preview?.release(); preview = null; previewView = null
    }

    private fun play(v: Video, from: Double?) {
        cellAt(current)?.let { if (it.flipped) it.setFlipped(false, false) }
        stopPreview()
        act.present(PlayerScreen(act, v, from))
    }

    override fun onReturn() { WindowInsetsHelper.hideStatus(act, true); list.post { transform(); centerChanged(true) } }
}

object WindowInsetsHelper {
    fun hideStatus(act: MainActivity, hide: Boolean) {
        val c = androidx.core.view.WindowInsetsControllerCompat(act.window, act.window.decorView)
        if (hide) { c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars()) }
        else c.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
    }
}
