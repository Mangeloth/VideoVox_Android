package mx.mikescustoms.videovox

import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/** Columna centrada de hasta 640 dp (como las pantallas de iPad). */
class MaxWidthColumn(ctx: android.content.Context, private val maxDp: Int = 640) : LinearLayout(ctx) {
    init { orientation = VERTICAL }
    override fun onMeasure(w: Int, h: Int) {
        val avail = MeasureSpec.getSize(w)
        val target = minOf(avail, maxDp.dp)
        val side = (avail - target) / 2
        setPadding(side + 20.dp, paddingTop, side + 20.dp, paddingBottom)
        super.onMeasure(w, h)
    }
}

/** Ficha de un video: portada, reanudar, capítulos y datos. */
class DetailScreen(act: MainActivity, private var video: Video) : Screen(act) {
    private val hero = ThumbView(ctx, 0f)
    private val shade = View(ctx)
    private val column = MaxWidthColumn(ctx)
    private val spacer = View(ctx)
    private var chapters: List<Chapter> = emptyList()
    private var realChapters = false
    private var tech: TechInfo? = null
    private val chapterThumbs = HashMap<Int, Bitmap>()

    override fun build(): View {
        val box = FrameLayout(ctx)
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; clipToPadding = false }
        val inner = FrameLayout(ctx)
        inner.addView(hero, FrameLayout.LayoutParams(MATCH, 260.dp))
        inner.addView(shade, FrameLayout.LayoutParams(MATCH, 260.dp))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.add(spacer, MATCH, 240.dp)
        col.add(column)
        inner.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        scroll.addView(inner)
        box.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))

        val back = ctx.roundButton(Icons.chevronLeft(), 44, dark = true)
        val share = ctx.roundButton(Icons.share(), 44, dark = true)
        box.addView(back, FrameLayout.LayoutParams(44.dp, 44.dp, Gravity.TOP or Gravity.START))
        box.addView(share, FrameLayout.LayoutParams(44.dp, 44.dp, Gravity.TOP or Gravity.END))
        back.onTap { pop() }
        share.onTap { VideoActions.share(act, video) }

        act.onInsets {
            (back.layoutParams as FrameLayout.LayoutParams).apply { topMargin = padTop + 8.dp; leftMargin = padLeft + 16.dp }
            (share.layoutParams as FrameLayout.LayoutParams).apply { topMargin = padTop + 8.dp; rightMargin = padRight + 16.dp }
            back.requestLayout(); share.requestLayout()
            column.setPadding(0, 0, 0, padBottom + 24.dp)
        }
        box.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) box.post { sizeHero(r - l, b - t) } }
        box.listen(Events.PROGRESS) { rebuild() }
        box.listen(Events.SETTINGS) { rebuild() }
        box.listen(Events.CLOUD) { if (video.cloudFile != null) rebuild() }
        load()
        rebuild()
        return box
    }

    private fun sizeHero(w: Int, h: Int) {
        val hh = minOf(w * 9 / 16 + padTop, (h * 0.55f).toInt())
        hero.layoutParams = (hero.layoutParams as FrameLayout.LayoutParams).apply { height = hh }
        shade.layoutParams = (shade.layoutParams as FrameLayout.LayoutParams).apply { height = hh }
        spacer.layoutParams = (spacer.layoutParams as LinearLayout.LayoutParams).apply { height = maxOf(hh - 16.dp + 4.dp, 0) }
        paintShade()
    }

    private fun paintShade() {
        val b = Theme.current.base
        shade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(black(0.35f), 0, 0, withAlpha(b, 0.9f)))
    }

    override fun onShow() {
        VideoLibrary.video(video.id)?.let { video = it }
        if (root != null) rebuild()
    }

    private fun load() {
        Chapters.load(ctx, video, video.duration) { list, real ->
            chapters = list; realChapters = real; rebuild(); loadChapterThumbs()
        }
        TechInfo.load(ctx, video) { tech = it; rebuild() }
    }

    /** Miniaturas de cada capítulo. */
    private fun loadChapterThumbs() {
        if (video.isRemote) return
        val list = chapters; val uri = video.uri
        background {
            list.forEachIndexed { i, c ->
                val img = Thumbnails.frame(uri, c.start + 3, 240) ?: return@forEachIndexed
                onMain { chapterThumbs[i] = img; if (i == list.size - 1 || i % 4 == 3) rebuild() }
            }
        }
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, semibold: Boolean = false, lines: Int = 0) =
        (if (semibold) ctx.semibold(size, lines) else ctx.label(size, bold, lines)).apply { text = s; setTextColor(color) }

    private fun rebuild() {
        val t = Theme.current
        val v = video
        hero.show(v)
        paintShade()
        column.removeAllViews()
        column.add(text(v.title, 26f, t.fg, bold = true))
        var sub = v.subtitle
        if (v.duration > 0) sub += " · " + formatTime(v.duration)
        column.add(text(sub, 14f, t.fg2), top = 14.dp)

        val pos = WatchProgress.position(v.id)
        if (pos > 5) {
            column.add(ctx.bigButton("Reanudar desde ${formatTime(pos)}", true, Icons.play()) { act.play(video, null) }, top = 14.dp)
            column.add(ctx.bigButton("Desde el inicio", false) { act.play(video, 0.0) }, top = 14.dp)
        } else column.add(ctx.bigButton("Reproducir", true, Icons.play()) { act.play(video, 0.0) }, top = 14.dp)
        v.cloudFile?.let { f ->
            val p = CloudStore.progress(f)
            when {
                p != null -> column.add(ctx.bigButton("Descargando… ${(p * 100).toInt()} % · tocar para cancelar", false) { CloudStore.cancelDownload(f) }, top = 14.dp)
                v.isRemote -> column.add(ctx.bigButton("Dejar sin conexión", false, Icons.download()) { VideoActions.keepOffline(act, f) }, top = 14.dp)
                else -> column.add(ctx.bigButton("Guardado sin conexión · quitar", false, Icons.download()) { CloudStore.removeOffline(f) }, top = 14.dp)
            }
        }
        column.add(ctx.bigButton("Más opciones", false) { VideoActions.menu(act, video) { pop() } }, top = 14.dp)

        if (chapters.isNotEmpty()) {
            column.add(text(if (realChapters) "CAPÍTULOS" else "PARTES", 13f, t.fg2, semibold = true), top = 22.dp)
            val card = GlassLayout(ctx)
            val list = ctx.vstack()
            list.setPadding(14.dp, 6.dp, 14.dp, 6.dp)
            chapters.forEachIndexed { i, c ->
                val row = ctx.hstack(12.dp)
                row.setPadding(0, 6.dp, 0, 6.dp)
                row.add(text("${i + 1}", 13f, t.fg3, semibold = true).apply { gravity = Gravity.CENTER }, 20.dp, WRAP)
                val th = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = roundRect(t.glass2, 5f.dp); clipToOutline = true
                    setImageBitmap(chapterThumbs[i])
                }
                row.add(th, 64.dp, 36.dp)
                row.add(text(c.title, 15f, t.fg, semibold = true, lines = 1), 0, WRAP, 1f)
                row.add(text(formatTime(c.start), 13f, t.fg3), WRAP, WRAP)
                row.isClickable = true
                val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)); row.foreground = ta.getDrawable(0); ta.recycle()
                row.setOnClickListener { act.play(video, c.start) }
                list.add(row)
            }
            card.addView(list)
            column.add(card, top = 14.dp)
        }

        // Datos
        val info = ctx.vstack(10.dp)
        info.setPadding(14.dp, 14.dp, 14.dp, 14.dp)
        fun row(k: String, value: String) {
            val h = ctx.hstack(12.dp)
            h.add(text(k, 14f, t.fg2), WRAP, WRAP)
            h.add(text(value, 14f, t.fg, semibold = true).apply { gravity = Gravity.END }, 0, WRAP, 1f)
            info.add(h)
        }
        if (!v.isRemote) tech?.let { x ->
            row("Audio", if (x.audio.isEmpty()) "Una pista" else x.audio.joinToString(", "))
            row("Subtítulos", if (x.subtitles.isEmpty()) "No trae" else x.subtitles.joinToString(", "))
            row("Formato", x.codec + if (x.size.isEmpty()) "" else " · " + x.size)
        }
        row("Origen", v.originName)
        if (tech?.hevcWarning == true) info.add(text("Este video está en HEVC. Este equipo no tiene chip para ese formato, así que puede verse lento o trabado. Si pasa, conviértelo a H.264 en la computadora.", 12f, Theme.accent))
        val card = GlassLayout(ctx).apply { addView(info) }
        column.add(card, top = 22.dp)
    }
}
