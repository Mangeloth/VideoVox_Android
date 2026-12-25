package mx.mikescustoms.videovox

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

// MARK: - Miniatura de un video con barra de avance

class ThumbView(ctx: Context, private val radius: Float = 8f.dp) : FrameLayout(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val barPaint = Paint()
    private var token = ""
    var progress: Double? = null; set(v) { field = v; invalidate() }
    /** Vista extra encima de la imagen (vista previa del carrusel). */
    var overlayView: View? = null
        set(v) { field?.let { removeView(it) }; field = v; v?.let { addView(it, 1, LayoutParams(MATCH, MATCH)) } }

    init {
        addView(image, LayoutParams(MATCH, MATCH))
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, radius) }
        }
        clipToOutline = true
        setWillNotDraw(false)
    }

    fun show(v: Video) {
        token = v.id
        val cached = Thumbnails.cached(v.id)
        image.setImageBitmap(cached)
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, Thumbnails.placeholderColors(v.id))
        if (cached == null) Thumbnails.image(v) { b -> if (token == v.id) image.setImageBitmap(b) }
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        val p = progress ?: return
        val h = 3.dp.toFloat()
        barPaint.color = black(0.45f)
        c.drawRect(0f, height - h, width.toFloat(), height.toFloat(), barPaint)
        barPaint.color = Theme.accent
        c.drawRect(0f, height - h, width * p.coerceIn(0.02, 1.0).toFloat(), height.toFloat(), barPaint)
    }
}

/** Punto azul: lleno = sin ver, medio = empezado. */
class SeenDot(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var state: WatchProgress.State = WatchProgress.State.Seen
    fun set(s: WatchProgress.State) { state = s; visibility = if (s is WatchProgress.State.Seen) View.GONE else View.VISIBLE; invalidate() }
    override fun onDraw(c: Canvas) {
        val r = width / 2f
        p.color = Theme.seenBlue
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f.dp
        c.drawCircle(r, r, r - p.strokeWidth / 2, p)
        p.style = Paint.Style.FILL
        if (state is WatchProgress.State.Started) { c.save(); c.clipRect(0f, 0f, r, height.toFloat()); c.drawCircle(r, r, r, p); c.restore() }
        else c.drawCircle(r, r, r, p)
    }
}

// MARK: - Filas y tarjetas

class VideoRowView(ctx: Context) : LinearLayout(ctx) {
    val thumb = ThumbView(ctx, 8f.dp)
    val title = ctx.semibold(15f); val subtitle = ctx.label(12f); val duration = ctx.label(12f)
    val dot = SeenDot(ctx)
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        add(thumb, 112.dp, 63.dp)
        val texts = ctx.vstack(2.dp)
        texts.add(title); texts.add(subtitle); texts.add(duration)
        add(texts, 0, WRAP, 1f, start = 12.dp)
        add(dot, 10.dp, 10.dp, start = 12.dp)
        isClickable = true
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)); foreground = ta.getDrawable(0); ta.recycle()
    }
    fun configure(v: Video) {
        val t = Theme.current
        title.text = v.title; title.setTextColor(t.fg)
        subtitle.text = v.subtitle; subtitle.setTextColor(t.fg2)
        duration.text = (if (v.duration > 0) formatTime(v.duration) else "–") + v.cloudMark; duration.setTextColor(t.fg3)
        thumb.show(v); thumb.progress = v.progressFraction
        dot.set(v.progressState)
    }
}

class VideoCardView(ctx: Context) : LinearLayout(ctx) {
    val thumb = ThumbView(ctx, 10f.dp)
    val title = ctx.semibold(14f); val subtitle = ctx.label(12f)
    val dot = SeenDot(ctx)
    init {
        orientation = VERTICAL
        addView(object : FrameLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) {
                val width = MeasureSpec.getSize(w)
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY))
            }
        }.also { it.addView(thumb, FrameLayout.LayoutParams(MATCH, MATCH)) }, LayoutParams(MATCH, WRAP))
        val row = ctx.hstack(6.dp)
        row.add(dot, 10.dp, 10.dp); row.add(title, 0, WRAP, 1f)
        add(row, top = 8.dp)
        add(subtitle, top = 2.dp)
        isClickable = true
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)); foreground = ta.getDrawable(0); ta.recycle()
    }
    fun configure(v: Video, continueMode: Boolean = false) {
        val t = Theme.current
        title.text = v.title; title.setTextColor(t.fg)
        subtitle.setTextColor(t.fg2)
        if (continueMode) { subtitle.text = v.remainingText; dot.visibility = View.GONE }
        else {
            subtitle.text = v.subtitle + if (v.duration > 0) " · " + formatTime(v.duration) else ""
            subtitle.append(v.cloudMark)
            dot.set(v.progressState)
        }
        thumb.show(v); thumb.progress = v.progressFraction
    }
}

// MARK: - Biblioteca

class LibraryScreen(act: MainActivity) : Screen(act) {
    var category: VideoKind? = null; set(v) { field = v; reload() }
    private lateinit var list: RecyclerView
    private val adapter = Adapter()
    private var items: List<Video> = emptyList()
    private var continueItems: List<Video> = emptyList()
    private var kinds: List<VideoKind> = emptyList()
    private val wide get() = list.width >= 680.dp
    private val sideInset get() = if (wide) 28.dp else 20.dp
    private var columns = 1

    /** Lo que muestra el carrusel: la categoría de ahora (o todo). */
    fun flowVideos() = items.ifEmpty { VideoLibrary.videos }

    override fun build(): View {
        list = RecyclerView(ctx)
        list.clipToPadding = false
        val glm = GridLayoutManager(ctx, 1)
        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(p: Int) = if (adapter.getItemViewType(p) == T_CARD) 1 else glm.spanCount
        }
        list.layoutManager = glm
        list.adapter = adapter
        list.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(out: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                val pos = parent.getChildAdapterPosition(view); if (pos < 0) return
                val type = adapter.getItemViewType(pos)
                val s = sideInset
                when (type) {
                    T_CONT -> { out.bottom = 20.dp }
                    T_CARD -> {
                        val col = adapter.cardIndex(pos) % columns
                        val gap = 16.dp
                        val total = 2 * s + (columns - 1) * gap
                        out.left = s + col * gap - col * total / columns
                        out.right = total / columns - out.left
                        out.bottom = 20.dp
                    }
                    else -> { out.left = s; out.right = s; if (type == T_ROW) out.bottom = 8.dp }
                }
            }
        })
        list.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
            if (r - l != or - ol) list.post { relayout() }
        }
        list.listen(Events.LIBRARY) { reload() }
        list.listen(Events.PROGRESS) { reload() }
        list.listen(Events.CLOUD) { if (items.any { it.cloudFile != null }) reload() }
        list.listen(Events.SETTINGS) { reload() }
        act.onInsets { list.setPadding(padLeft, padTop + 12.dp, padRight, padBottom + 16.dp) }
        reload()
        return list
    }

    private fun relayout() {
        val c = if (wide) (if (list.width > 1000.dp) 4 else 3) else 1
        columns = c
        val glm = list.layoutManager as GridLayoutManager
        if (glm.spanCount != c) glm.spanCount = c
        adapter.notifyDataSetChanged()
        list.invalidateItemDecorations()
    }

    override fun onShow() { if (::list.isInitialized) reload() }

    fun reload() {
        if (!::list.isInitialized) return
        val lib = VideoLibrary
        kinds = VideoKind.values().filter { k -> lib.videos.any { it.kind == k } }
        val c = category
        if (c != null && c !in kinds && lib.videos.isNotEmpty()) { category = null; return }
        items = lib.videos(category)
        continueItems = if (category == null) lib.continueWatching.take(10) else emptyList()
        if (list.isComputingLayout) list.post { adapter.notifyDataSetChanged() } else adapter.notifyDataSetChanged()
    }

    // Filas: encabezado, [SEGUIR VIENDO, fila], etiqueta, videos…
    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val contOffset get() = if (continueItems.isEmpty()) 0 else 2
        override fun getItemCount() = 1 + contOffset + 1 + items.size
        override fun getItemViewType(p: Int): Int = when {
            p == 0 -> T_TOP
            p == 1 && contOffset > 0 -> T_LABEL
            p == 2 && contOffset > 0 -> T_CONT
            p == 1 + contOffset -> if (items.isEmpty()) T_EMPTY else T_LABEL
            else -> if (columns > 1) T_CARD else T_ROW
        }
        fun cardIndex(p: Int) = p - 2 - contOffset
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val v: View = when (type) {
                T_TOP -> TopView(ctx)
                T_CONT -> ContinueRow(ctx)
                T_ROW -> VideoRowView(ctx).apply { minimumHeight = 78.dp }
                T_CARD -> VideoCardView(ctx)
                else -> ctx.semibold(13f, 0)
            }
            v.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            return object : RecyclerView.ViewHolder(v) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {
            val t = Theme.current
            when (val v = h.itemView) {
                is TopView -> v.bind()
                is ContinueRow -> v.set(continueItems, sideInset, if (wide) 340.dp else 220.dp)
                is VideoRowView -> { val x = items[cardIndex(p)]; v.configure(x); v.setOnClickListener { act.open(x) }; v.setOnLongClickListener { VideoActions.menu(act, x); true } }
                is VideoCardView -> { val x = items[cardIndex(p)]; v.configure(x); v.setOnClickListener { act.open(x) }; v.setOnLongClickListener { VideoActions.menu(act, x); true } }
                is TextView -> {
                    v.setTextColor(t.fg2)
                    val type = getItemViewType(p)
                    if (type == T_EMPTY) {
                        v.textSize = 14f; v.typeface = Typeface.DEFAULT
                        v.setPadding(0, 8.dp, 0, 8.dp)
                        v.text = emptyText()
                    } else {
                        v.textSize = 13f; v.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        v.setPadding(0, 0, 0, 8.dp)
                        v.text = if (p == 1 && contOffset > 0) "SEGUIR VIENDO" else if (category == null) "AGREGADOS RECIENTEMENTE" else "${items.size} VIDEOS"
                    }
                }
            }
        }
    }

    private fun emptyText() = "Aún no hay videos.\n\nPuedes agregarlos así:\n" +
        (if (!VideoLibrary.hasPermission) "• Toca + › «Videos del equipo» y da permiso: aparecen los de la cámara, WhatsApp, descargas y la carpeta Movies.\n" else "• Los videos del equipo (cámara, WhatsApp, descargas, carpeta Movies) aparecen solos.\n") +
        "• Desde otra app, toca «Compartir» y elige VideoVox.\n• Toca + para traerlos de Archivos, Drive o una memoria USB.\n• Si los pones en carpetas llamadas Películas, Series, Conciertos o Podcasts, se acomodan solos."

    /** Encabezado: título, botones y píldoras de categorías. */
    private inner class TopView(ctx: Context) : LinearLayout(ctx) {
        val title = ctx.label(32f, bold = true)
        val flow = ctx.roundButton(Icons.carousel(), 40)
        val addB = ctx.roundButton(Icons.plus(), 40)
        val pills = ctx.hstack(8.dp)
        val pillScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(pills) }
        init {
            orientation = VERTICAL
            val top = ctx.hstack(10.dp)
            top.add(title, 0, WRAP, 1f); top.add(flow, 40.dp, 40.dp); top.add(addB, 40.dp, 40.dp)
            add(top)
            add(pillScroll, MATCH, 34.dp, top = 12.dp)
            setPadding(0, 0, 0, 14.dp)
            // En teléfono el carrusel depende solo de la posición del equipo.
            if (!act.tablet) flow.visibility = GONE
            flow.onTap { act.openFlow(flowVideos()) }
            addB.onTap { addMenu() }
        }
        fun bind() {
            title.text = category?.title ?: "Videos"; title.setTextColor(Theme.current.fg)
            pills.removeAllViews()
            val cats: List<VideoKind?> = if (kinds.size > 1) listOf<VideoKind?>(null) + kinds else emptyList()
            pillScroll.visibility = if (act.tablet || cats.isEmpty()) View.GONE else View.VISIBLE
            for (k in cats) {
                val p = PillButton(ctx, k?.title ?: "Todo", 34)
                p.isOn = k == category
                p.onTap { category = k }
                pills.add(p, WRAP, 34.dp)
            }
        }
    }

    private fun addMenu() {
        val opts = mutableListOf<Pair<String, () -> Unit>>()
        if (!VideoLibrary.hasPermission) opts.add("Videos del equipo (dar permiso)" to { act.askVideoPermission() })
        opts.add("Desde Archivos, Drive o USB" to { act.importFromFiles() })
        opts.add("Desde mi nube" to { if (act.tablet) act.showRoot(CloudScreen(act)) else act.select(1) })
        opts.add("Desde otra app (cómo)" to {
            act.alert("Otras formas", "Desde WhatsApp, Telegram, Drive o cualquier app: abre el video, toca «Compartir» y elige VideoVox. Queda guardado en «Mis videos».\n\nLos videos que grabas con la cámara o descargas aparecen solos en «Galería».")
        })
        act.actionSheet("Agregar videos", opts)
    }

    /** Fila horizontal de «Seguir viendo». */
    private inner class ContinueRow(ctx: Context) : RecyclerView(ctx) {
        private var data: List<Video> = emptyList()
        private var cardW = 220.dp
        init {
            layoutManager = LinearLayoutManager(ctx, HORIZONTAL, false)
            clipToPadding = false
            adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = data.size
                override fun onCreateViewHolder(parent: ViewGroup, type: Int) = object : RecyclerView.ViewHolder(VideoCardView(ctx)) {}
                override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {
                    val v = h.itemView as VideoCardView
                    v.layoutParams = RecyclerView.LayoutParams(cardW, WRAP).apply { marginEnd = 12.dp }
                    v.configure(data[p], true)
                    v.setOnClickListener { act.open(data[p]) }
                }
            }
        }
        fun set(v: List<Video>, inset: Int, width: Int) {
            data = v; cardW = width
            setPadding(inset, 0, inset - 12.dp, 0)
            adapter?.notifyDataSetChanged()
        }
    }

    companion object {
        const val T_TOP = 0; const val T_LABEL = 1; const val T_CONT = 2; const val T_ROW = 3; const val T_CARD = 4; const val T_EMPTY = 5
    }
}

// MARK: - Acciones de un video (dejar presionado y «Más opciones»)

object VideoActions {
    fun menu(act: MainActivity, v: Video, onDeleted: (() -> Unit)? = null) {
        val opts = mutableListOf<Pair<String, () -> Unit>>()
        if (v.progressState is WatchProgress.State.Seen) opts.add("Marcar como no visto" to { WatchProgress.markSeen(v.id, false) })
        else opts.add("Marcar como visto" to { WatchProgress.markSeen(v.id, true) })
        if (act.currentStack().screens.lastOrNull() !is DetailScreen) opts.add("Ver ficha" to { act.currentStack().push(DetailScreen(act, v)) })
        opts.add("Compartir…" to { share(act, v) })
        v.cloudFile?.let { f ->
            when {
                CloudStore.progress(f) != null -> opts.add("Cancelar descarga" to { CloudStore.cancelDownload(f) })
                v.isRemote -> opts.add("Dejar sin conexión" to { keepOffline(act, f) })
                else -> opts.add("Quitar de sin conexión" to { CloudStore.removeOffline(f) })
            }
        }
        if (v.source is VideoSource.Local) opts.add("Borrar del equipo" to {
            act.confirm("¿Borrar «${v.title}»?", "Se elimina el archivo de este equipo.", "Borrar") { VideoLibrary.deleteLocal(v); onDeleted?.invoke() }
        })
        act.actionSheet(v.title, opts)
    }

    fun keepOffline(act: MainActivity, f: CloudFile) {
        act.toast("Descargando. Deja VideoVox abierto hasta que termine.")
        CloudStore.download(f) { ok -> act.toast(if (ok) "Listo: ya lo puedes ver sin internet." else "La descarga no terminó.") }
    }

    /** Hoja de compartir de Android (Quick Share, WhatsApp, Drive…), con el archivo tal cual. */
    fun share(act: MainActivity, v: Video) {
        val uri = when (val s = v.source) {
            is VideoSource.Device -> s.uri
            is VideoSource.Local -> androidx.core.content.FileProvider.getUriForFile(act, "${act.packageName}.archivos", s.file)
            is VideoSource.Cloud -> {
                val f = CloudStore.localFile(s.file) ?: run { act.toast("Primero márcalo «Dejar sin conexión» para poder mandarlo."); return }
                androidx.core.content.FileProvider.getUriForFile(act, "${act.packageName}.archivos", f)
            }
        }
        val i = Intent(Intent.ACTION_SEND).apply {
            type = act.contentResolver.getType(uri) ?: "video/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Playback.player.pause()
        try { act.startActivity(Intent.createChooser(i, "Enviar «${v.title}»")) } catch (_: Exception) { act.toast("No hay apps para compartir") }
    }
}
