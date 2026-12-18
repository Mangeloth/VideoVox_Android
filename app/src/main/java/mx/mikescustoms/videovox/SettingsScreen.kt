package mx.mikescustoms.videovox

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Base de las pantallas tipo lista (Ajustes, Nube): columna con scroll, máximo 640 dp en tablet. */
abstract class ColumnScreen(act: MainActivity) : Screen(act) {
    protected val column by lazy { MaxWidthColumn(ctx) }
    override fun build(): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; clipToPadding = false }
        scroll.addView(column)
        act.onInsets { column.setPadding(0, padTop + 16.dp, 0, padBottom + 24.dp) }
        scroll.listen(Events.SETTINGS) { rebuild() }
        rebuild()
        return scroll
    }
    override fun onShow() { if (root != null) rebuild() }
    abstract fun rebuild()

    protected fun title(s: String) = column.add(ctx.label(32f, bold = true).apply { text = s; setTextColor(Theme.current.fg) })
    protected fun section(s: String) = column.add(ctx.semibold(13f).apply { text = s.uppercase(); setTextColor(Theme.current.fg2) }, top = 24.dp)
    protected fun note(s: String, top: Int = 14.dp) = column.add(ctx.label(12f, lines = 0).apply { text = s; setTextColor(Theme.current.fg3) }, top = top)
    protected fun card(content: View, top: Int = 14.dp) = column.add(GlassLayout(ctx).apply {
        content.setPadding(14.dp, 4.dp, 14.dp, 4.dp); addView(content)
    }, top = top)

    /** Cuadrícula de píldoras con `columns` columnas. */
    protected fun pillGrid(items: List<View>, columns: Int, top: Int = 14.dp) {
        val v = ctx.vstack(8.dp)
        items.chunked(columns).forEach { chunk ->
            val row = ctx.hstack(8.dp)
            for (i in 0 until columns) row.add(chunk.getOrNull(i) ?: View(ctx), 0, WRAP, 1f)
            v.add(row)
        }
        column.add(v, top = top)
    }

    /** Fila con título, explicación y un interruptor. */
    protected fun toggleRow(title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val t = Theme.current
        val row = ctx.hstack(12.dp)
        row.setPadding(0, 10.dp, 0, 10.dp)
        val texts = ctx.vstack(2.dp)
        texts.add(ctx.semibold(16f, 0).apply { text = title; setTextColor(t.fg) })
        texts.add(ctx.label(12f, lines = 0).apply { text = subtitle; setTextColor(t.fg2) })
        row.add(texts, 0, WRAP, 1f)
        val sw = Switch(ctx).apply {
            isChecked = value
            thumbTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Theme.accent, hex(0xE0E0E6)))
            trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(withAlpha(Theme.accent, 0.5f), t.track))
            setOnCheckedChangeListener { _, b -> onChange(b) }
        }
        row.add(sw, WRAP, WRAP)
        return row
    }

    /** Fila tocable con título y detalle, para menús. */
    protected fun menuRow(title: String, detail: String, action: () -> Unit): View {
        val t = Theme.current
        val row = ctx.hstack(10.dp)
        row.setPadding(0, 12.dp, 0, 12.dp)
        val texts = ctx.vstack(2.dp)
        texts.add(ctx.semibold(16f, 0).apply { text = title; setTextColor(t.fg) })
        texts.add(ctx.label(12f, lines = 0).apply { text = detail; setTextColor(t.fg2) })
        row.add(texts, 0, WRAP, 1f)
        row.add(ctx.label(24f).apply { text = "›"; setTextColor(t.fg3) }, WRAP, WRAP)
        row.isClickable = true
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)); row.foreground = ta.getDrawable(0); ta.recycle()
        row.setOnClickListener { action() }
        return row
    }
}

/** Ajustes: apariencia STG, reproducción y de dónde salen los videos. */
class SettingsScreen(act: MainActivity) : ColumnScreen(act) {
    override fun rebuild() {
        val t = Theme.current
        val s = Settings
        column.removeAllViews()
        title("Ajustes")

        section("Apariencia")
        val dark = PillButton(ctx, "Oscuro", 38).apply { isOn = s.dark; onTap { Settings.dark = true } }
        val light = PillButton(ctx, "Claro", 38).apply { isOn = !s.dark; onTap { Settings.dark = false } }
        pillGrid(listOf(dark, light), 2)
        card(ctx.vstack().apply {
            add(toggleRow("Fondo animado", "Las luces STG detrás de las pantallas.", s.backgroundOn) { Settings.backgroundOn = it })
            add(toggleRow("Modo ligero", "Menos efectos para que los teléfonos sencillos vayan fluidos.", s.lite) { Settings.lite = it })
        })
        column.add(ctx.semibold(13f).apply { text = "Colores"; setTextColor(t.fg2) }, top = 14.dp)
        pillGrid(STGPalette.values().map { p -> PillButton(ctx, p.key.lowercase().replaceFirstChar { it.uppercase() }, 34).apply { isOn = s.palette == p; onTap { Settings.palette = p } } }, 4)
        column.add(ctx.semibold(13f).apply { text = "Animación"; setTextColor(t.fg2) }, top = 14.dp)
        pillGrid(STGAnimation.values().map { a -> PillButton(ctx, a.title, 34).apply { isOn = s.animation == a; onTap { Settings.animation = a } } }, 4)

        section("Reproducción")
        card(ctx.vstack().apply {
            add(toggleRow("Modo ambiente", "Cuando el video no llena la pantalla, las franjas de los lados brillan con sus colores.", s.ambient) { Settings.ambient = it })
            add(toggleRow("Tocar un video lo reproduce", "Entra directo a la reproducción. La ficha (capítulos y datos) queda en el menú «…» del video.", Settings.tapPlays) { Settings.tapPlays = it })
            add(toggleRow("Clic de la rueda", "El sonidito de iPod al girar la rueda del control de la tele.", s.wheelClick) { Settings.wheelClick = it })
        })
        note("Avance fino como en el iPod: arrastra la barra de tiempo y aleja el dedo hacia abajo para ir más despacio. Toca dos veces a un lado del video para saltar 15 segundos.")

        section("De dónde salen tus videos")
        val perm = VideoLibrary.hasPermission
        card(ctx.vstack().apply {
            add(menuRow("Videos del equipo", if (perm) "Permitido. Los de la cámara, WhatsApp, descargas y la carpeta Movies aparecen en «Galería»." else "Toca para permitir que VideoVox muestre los videos de tu equipo.") { act.askVideoPermission() })
            add(menuRow("Agregar desde Archivos", "Drive, memorias USB o cualquier app de archivos.") { act.importFromFiles() })
            add(menuRow("Nube", "Dropbox, Google Drive, OneDrive y WebDAV.") { if (act.tablet) act.showRoot(CloudScreen(act)) else act.select(1) })
            add(menuRow("Actualizar biblioteca", "Vuelve a buscar videos nuevos.") { VideoLibrary.reload(); act.toast("Buscando videos…") })
        })
        note("Desde otra app: abre un video, toca «Compartir» y elige VideoVox; queda en «Mis videos».\n\nSi tus videos están en carpetas llamadas Películas, Series, Conciertos o Podcasts, se acomodan solos.")

        section("Acerca de")
        val info = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0) } catch (_: Exception) { null }
        @Suppress("DEPRECATION")
        val build = info?.let { if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode.toString() else it.versionCode.toString() } ?: ""
        note("VideoVox ${info?.versionName ?: ""} ($build) · Mike's Customs · STG\n\nFormatos: MP4, M4V, MOV, MKV y WebM con video H.264, HEVC, VP9 o AV1 (según lo que soporte tu equipo). En equipos sin chip para HEVC esos videos pueden ir lentos: conviene H.264.")
    }
}

/** Nube: llega en la siguiente tanda (Dropbox, Google Drive, OneDrive y WebDAV). */
class CloudScreen(act: MainActivity) : ColumnScreen(act) {
    override fun rebuild() {
        column.removeAllViews()
        title("Nube")
        note("Muy pronto: conecta Dropbox, Google Drive, OneDrive o WebDAV para ver tus videos directo, sin descargarlos, y dejarlos sin conexión.", 14.dp)
    }
}
