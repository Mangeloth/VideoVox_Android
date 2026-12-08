package mx.mikescustoms.videovox

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import kotlin.math.max

/** Íconos dibujados a mano con los mismos trazos que en iPhone (cuadrícula de 24). */
open class IconDrawable(private val filled: Boolean, private val lineWidth: Float = 2f, private val build: (Path) -> Unit) : Drawable() {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    var color: Int = Color.WHITE; set(v) { field = v; invalidateSelf() }
    private val path = Path().also(build)
    var mirrored = false

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        c.save()
        c.translate(b.left + (b.width() - 24 * s) / 2, b.top + (b.height() - 24 * s) / 2)
        if (mirrored) { c.translate(24 * s, 0f); c.scale(-1f, 1f) }
        c.scale(s, s)
        paint.color = color
        paint.strokeWidth = lineWidth
        c.drawPath(path, paint)
        extra(c)
        c.restore()
    }
    /** Para íconos con texto (el «15» de adelantar/regresar). */
    open fun extra(c: Canvas) {}
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Flecha circular con el número 15 (adelantar o regresar 15 s). */
class SkipDrawable(private val forward: Boolean) : IconDrawable(false, 1.8f, { p ->
    p.addArc(RectF(3.5f, 4f, 20.5f, 21f), -63f, 311.4f)
    p.moveTo(8.2f, 1.5f); p.lineTo(11.6f, 4.2f); p.lineTo(8f, 6.6f)
}) {
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 7.5f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    init { mirrored = forward }
    override fun extra(c: Canvas) {
        text.color = color
        c.save()
        // El número nunca se ve al revés.
        if (mirrored) { c.translate(24f, 0f); c.scale(-1f, 1f) }
        c.drawText("15", 12f, 12.8f - (text.descent() + text.ascent()) / 2, text)
        c.restore()
    }
}

object Icons {
    private fun stroke(lw: Float = 2f, b: (Path) -> Unit) = IconDrawable(false, lw, b)
    private fun fill(b: (Path) -> Unit) = IconDrawable(true, 0f, b)
    private fun Path.line(vararg p: Float) { moveTo(p[0], p[1]); var i = 2; while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 } }
    private fun Path.tri(x: Float, w: Float, top: Float, bottom: Float) { val m = (top + bottom) / 2; moveTo(x, top); lineTo(x + w, m); lineTo(x, bottom); close() }
    private fun Path.round(l: Float, t: Float, r: Float, b: Float, rad: Float) = addRoundRect(l, t, r, b, rad, rad, Path.Direction.CW)

    fun play() = fill { it.moveTo(7f, 4.5f); it.lineTo(19.5f, 12f); it.lineTo(7f, 19.5f); it.close() }
    fun pause() = fill { it.round(6f, 4.5f, 10.2f, 19.5f, 1.2f); it.round(13.8f, 4.5f, 18f, 19.5f, 1.2f) }
    fun playPause() = fill { it.tri(2f, 10f, 6f, 18f); it.round(14f, 6f, 17f, 18f, 0.8f); it.round(19.5f, 6f, 22.5f, 18f, 0.8f) }
    fun nextChapter() = fill { it.tri(4f, 12f, 6f, 18f); it.round(17f, 6f, 19.6f, 18f, 1f) }
    fun previousChapter() = nextChapter().also { it.mirrored = true }
    fun skip(forward: Boolean) = SkipDrawable(forward)
    fun close() = stroke { it.line(6f, 6f, 18f, 18f); it.line(18f, 6f, 6f, 18f) }
    fun chevronLeft() = stroke { it.line(15f, 5f, 8f, 12f, 15f, 19f) }
    fun chevronDown() = stroke { it.line(6f, 9f, 12f, 15f, 18f, 9f) }
    fun share() = stroke {
        it.line(12f, 14f, 12f, 3f); it.line(8f, 7f, 12f, 3f, 16f, 7f)
        it.line(7f, 10f, 5f, 10f, 5f, 21f, 19f, 21f, 19f, 10f, 17f, 10f)
    }
    /** Mandar a la tele (Chromecast u otra pantalla). */
    fun cast() = stroke {
        it.line(6f, 17f, 4f, 17f, 4f, 5f, 20f, 5f, 20f, 17f, 18f, 17f)
        it.moveTo(12f, 15f); it.lineTo(17f, 21f); it.lineTo(7f, 21f); it.close()
    }
    fun chapters() = stroke {
        for (y in listOf(6f, 12f, 18f)) { it.line(9f, y, 20f, y); it.addOval(3.5f, y - 1.5f, 6.5f, y + 1.5f, Path.Direction.CW) }
    }
    fun subtitles() = stroke {
        it.round(3f, 5f, 21f, 19f, 3f)
        it.line(7f, 13f, 11f, 13f); it.line(13f, 13f, 17f, 13f); it.line(7f, 16f, 14f, 16f)
    }
    fun fit() = stroke { it.round(3f, 6f, 21f, 18f, 2f); it.line(8f, 10f, 8f, 14f); it.line(16f, 10f, 16f, 14f) }
    fun fill() = stroke {
        it.line(3f, 9f, 3f, 4f, 8f, 4f); it.line(16f, 4f, 21f, 4f, 21f, 9f)
        it.line(21f, 15f, 21f, 20f, 16f, 20f); it.line(8f, 20f, 3f, 20f, 3f, 15f)
    }
    fun cloud() = stroke {
        it.moveTo(7f, 18f)
        it.arcTo(RectF(3f, 10f, 11f, 18f), 90f, 180f)
        it.arcTo(RectF(7f, 5f, 17f, 15f), 180f, 171.4f)
        it.arcTo(RectF(13.5f, 10f, 21.5f, 18f), -90f, 180f)
        it.close()
    }
    fun download() = stroke { it.line(12f, 3f, 12f, 15f); it.line(7f, 10f, 12f, 15f, 17f, 10f); it.line(5f, 20f, 19f, 20f) }
    fun plus() = stroke { it.line(12f, 5f, 12f, 19f); it.line(5f, 12f, 19f, 12f) }
    fun carousel() = stroke {
        it.round(8f, 6f, 16f, 18f, 1.5f)
        it.line(3f, 8f, 6f, 9f, 6f, 15f, 3f, 16f); it.line(21f, 8f, 18f, 9f, 18f, 15f, 21f, 16f)
    }
    fun video() = stroke { it.round(3f, 6f, 16f, 18f, 2f); it.line(16f, 10f, 21f, 7f, 21f, 17f, 16f, 14f) }
    fun wheel() = stroke { it.addOval(3f, 3f, 21f, 21f, Path.Direction.CW); it.addOval(8.5f, 8.5f, 15.5f, 15.5f, Path.Direction.CW) }
    fun settings() = stroke {
        it.line(4f, 7f, 13f, 7f); it.line(19f, 7f, 20f, 7f); it.line(4f, 17f, 7f, 17f); it.line(13f, 17f, 20f, 17f)
        it.addOval(14f, 4f, 18f, 10f, Path.Direction.CW); it.addOval(8f, 14f, 12f, 20f, Path.Direction.CW)
    }
    fun more() = IconDrawable(true, 0f) { p -> for (x in listOf(5f, 12f, 19f)) p.addOval(x - 1.8f, 10.2f, x + 1.8f, 13.8f, Path.Direction.CW) }
}

// MARK: Ayudantes de vistas

fun Context.label(size: Float, bold: Boolean = false, lines: Int = 1): TextView = TextView(this).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    maxLines = if (lines > 0) lines else Int.MAX_VALUE
    if (lines > 0) ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
}

fun Context.semibold(size: Float, lines: Int = 1) = label(size, false, lines).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

fun roundRect(color: Int, radius: Float, stroke: Int = 0, strokeWidth: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (strokeWidth > 0) setStroke(strokeWidth, stroke)
}

/** Superficie de cristal: relleno translúcido + borde fino (en modo ligero, más opaco). */
open class GlassLayout(ctx: Context, var radius: Float = 18f.dp) : FrameLayout(ctx) {
    init { refreshGlass(); listen(Events.SETTINGS) { refreshGlass() } }
    fun refreshGlass() {
        val t = Theme.current
        background = roundRect(t.glass, radius, t.line, max(1, (0.5f.dp).toInt()))
        clipToOutline = true
    }
}

class IconButton(ctx: Context, icon: IconDrawable, sizeDp: Int = 44, iconDp: Int = 24) : FrameLayout(ctx) {
    private val img = ImageView(ctx)
    var tint: Int = Color.WHITE; set(v) { field = v; iconDrawable.color = v }
    var iconDrawable: IconDrawable = icon; set(v) { field = v; v.color = tint; img.setImageDrawable(v) }
    init {
        img.setImageDrawable(icon)
        addView(img, LayoutParams(iconDp.dp, iconDp.dp, Gravity.CENTER))
        layoutParams = ViewGroup.LayoutParams(sizeDp.dp, sizeDp.dp)
        isClickable = true
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
        foreground = ta.getDrawable(0); ta.recycle()
    }
    fun onTap(cb: () -> Unit) = setOnClickListener { cb() }
}

/** Botón redondo de cristal con un ícono (para encima del video o del fondo). */
fun Context.roundButton(icon: IconDrawable, sizeDp: Int = 44, dark: Boolean = false): IconButton {
    val b = IconButton(this, icon, sizeDp, (sizeDp * 0.5f).toInt())
    fun paint() {
        val t = Theme.current
        b.background = roundRect(if (dark) black(0.4f) else t.glass2, sizeDp.dp / 2f, if (dark) white(0.2f) else t.line, 1)
        b.tint = if (dark) Color.WHITE else t.fg
    }
    paint()
    if (!dark) b.listen(Events.SETTINGS) { paint() }
    return b
}

/** Botón tipo píldora (categorías, opciones). */
class PillButton(ctx: Context, title: String, heightDp: Int = 36) : TextView(ctx) {
    var isOn = false; set(v) { field = v; refresh() }
    init {
        text = title
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(12.dp, 0, 12.dp, 0)
        minHeight = heightDp.dp; height = heightDp.dp
        maxLines = 1
        isClickable = true
        listen(Events.SETTINGS) { refresh() }
        refresh()
    }
    fun refresh() {
        val t = Theme.current
        background = roundRect(if (isOn) Theme.accent else t.glass2, height / 2f)
        setTextColor(if (isOn) Theme.onAccent else t.fg)
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); refresh() }
    fun onTap(cb: () -> Unit) = setOnClickListener { cb() }
}

/** Botón grande de la ficha (Reproducir, Reanudar, Más opciones). */
fun Context.bigButton(title: String, primary: Boolean, icon: IconDrawable? = null, action: () -> Unit): View {
    val t = Theme.current
    val row = hstack(8)
    row.gravity = Gravity.CENTER
    row.background = roundRect(if (primary) Theme.accent else t.glass2, 25f.dp)
    val fg = if (primary) Theme.onAccent else t.fg
    if (icon != null) row.add(ImageView(this).apply { setImageDrawable(icon.also { it.color = fg }) }, 18.dp, 18.dp)
    row.add(semibold(16f).apply { text = title; setTextColor(fg) }, WRAP, WRAP)
    row.minimumHeight = 50.dp
    row.isClickable = true
    val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
    row.foreground = ta.getDrawable(0); ta.recycle()
    row.setOnClickListener { action() }
    return row
}

fun View.lp(w: Int, h: Int) = apply { layoutParams = ViewGroup.MarginLayoutParams(w, h) }
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun LinearLayout.add(v: View, w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0, gravity: Int = -1): View {
    val p = LinearLayout.LayoutParams(w, h, weight)
    p.topMargin = top; p.bottomMargin = bottom; p.marginStart = start; p.marginEnd = end
    if (gravity != -1) p.gravity = gravity
    addView(v, p)
    return v
}

fun Context.vstack(spacing: Int = 0) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; if (spacing > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = SpaceDrawable(spacing) } }
fun Context.hstack(spacing: Int = 0) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; if (spacing > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = SpaceDrawable(spacing) } }

class SpaceDrawable(private val s: Int) : Drawable() {
    override fun draw(c: Canvas) {}
    override fun getIntrinsicWidth() = s
    override fun getIntrinsicHeight() = s
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSPARENT
}

private fun dialogTheme() = if (Theme.current.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert

/** Menú de opciones (equivalente al action sheet de iOS). */
fun Context.actionSheet(title: String?, options: List<Pair<String, () -> Unit>>, cancel: String = "Cancelar") {
    val b = android.app.AlertDialog.Builder(this, dialogTheme())
    if (title != null) b.setTitle(title)
    b.setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }
    b.setNegativeButton(cancel, null)
    b.show()
}

fun Context.confirm(title: String, message: String?, ok: String, cb: () -> Unit) {
    android.app.AlertDialog.Builder(this, dialogTheme())
        .setTitle(title).setMessage(message).setPositiveButton(ok) { _, _ -> cb() }.setNegativeButton("Cancelar", null).show()
}

fun Context.alert(title: String, message: String, ok: String = "Entendido", cb: (() -> Unit)? = null) {
    android.app.AlertDialog.Builder(this, dialogTheme())
        .setTitle(title).setMessage(message).setPositiveButton(ok) { _, _ -> cb?.invoke() }.show()
}

/** Aviso breve en la parte baja (como el toast naranja de iPhone). */
fun FrameLayout.toast(text: String, bottomInset: Int = 0) {
    for (i in childCount - 1 downTo 0) if (getChildAt(i).tag == "toast") removeViewAt(i)
    val l = context.semibold(14f, 0).apply {
        this.text = text
        tag = "toast"
        setTextColor(Theme.onAccent)
        gravity = Gravity.CENTER
        background = roundRect(Theme.accent, 16f.dp)
        setPadding(14.dp, 7.dp, 14.dp, 7.dp)
        alpha = 0f
    }
    val p = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
    p.bottomMargin = bottomInset + 24.dp
    p.leftMargin = 24.dp; p.rightMargin = 24.dp
    addView(l, p)
    val wait = minOf(1600L + text.length * 30L, 4500L)
    l.animate().alpha(1f).setDuration(200).withEndAction {
        l.animate().alpha(0f).setStartDelay(wait).setDuration(300).withEndAction { removeView(l) }.start()
    }.start()
}
