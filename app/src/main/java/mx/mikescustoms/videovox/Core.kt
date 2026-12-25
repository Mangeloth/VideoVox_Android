package mx.mikescustoms.videovox

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View

/** Avisos de toda la app (equivalente a NotificationCenter de iOS). */
object Events {
    const val SETTINGS = "settings"
    const val LIBRARY = "library"
    const val PROGRESS = "progress"
    const val PLAYBACK = "playback"
    const val TICK = "tick"
    const val CLOUD = "cloud"

    private val listeners = HashMap<String, MutableList<() -> Unit>>()
    private val main = Handler(Looper.getMainLooper())

    fun on(name: String, cb: () -> Unit): () -> Unit {
        listeners.getOrPut(name) { mutableListOf() }.add(cb)
        return { listeners[name]?.remove(cb) }
    }

    /** Cuántas veces se ha avisado cada evento (para saber si una vista se perdió alguno mientras no estaba en pantalla). */
    private val counts = HashMap<String, Int>()
    fun count(name: String) = counts[name] ?: 0

    fun post(name: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { post(name) }; return }
        counts[name] = count(name) + 1
        listeners[name]?.toList()?.forEach { it() }
    }
}

/** Escucha un aviso solo mientras la vista está en pantalla. */
fun View.listen(name: String, cb: () -> Unit) {
    var off: (() -> Unit)? = null
    var seen = if (isAttachedToWindow) Events.count(name) else -1
    val wrapped = { seen = Events.count(name); cb() }
    if (isAttachedToWindow) off = Events.on(name, wrapped)
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            if (off == null) off = Events.on(name, wrapped)
            // Si hubo avisos mientras no estaba en pantalla, se actualiza después del dibujo en curso (nunca a la mitad de un layout).
            if (Events.count(name) != seen) v.post { if (v.isAttachedToWindow && Events.count(name) != seen) wrapped() }
        }
        override fun onViewDetachedFromWindow(v: View) { off?.invoke(); off = null }
    })
}

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density + 0.5f).toInt()
val Float.dp: Float get() = this * Resources.getSystem().displayMetrics.density

fun hex(rgb: Int, alpha: Float = 1f): Int = Color.argb((alpha * 255).toInt().coerceIn(0, 255), (rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF)
fun withAlpha(c: Int, alpha: Float): Int = Color.argb((alpha * 255).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
fun white(alpha: Float) = Color.argb((alpha * 255).toInt(), 255, 255, 255)
fun black(alpha: Float) = Color.argb((alpha * 255).toInt(), 0, 0, 0)

/** Mismo selector de fondo que MusicVox. */
enum class BackgroundMode(val key: String, val title: String, val detail: String) {
    NONE("none", "Nada", "Solo el color del tema. Gasta menos batería."),
    ANIMATION("animation", "Animación", "Luces en movimiento con la paleta y animación elegidas."),
    COVER("cover", "Portada", "La imagen del último video que viste, desenfocada y en movimiento lento.")
}

/** Ajustes guardados en el teléfono (mismos nombres y valores iniciales que en iPhone). */
object Settings {
    private lateinit var d: SharedPreferences
    var isLowEndDevice = false; private set

    fun init(ctx: Context) {
        d = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        // Equipos con 2 GB de RAM o menos arrancan en modo ligero.
        isLowEndDevice = am.isLowRamDevice || mi.totalMem <= 2_200_000_000L
    }

    private fun bool(k: String, def: Boolean) = d.getBoolean(k, def)
    private fun set(k: String, v: Boolean) { d.edit().putBoolean(k, v).apply(); Events.post(Events.SETTINGS) }

    var dark: Boolean get() = bool("dark", true); set(v) = set("dark", v)
    var backgroundMode: BackgroundMode
        get() = BackgroundMode.values().firstOrNull { it.key == d.getString("bgMode", null) }
            ?: if (bool("bgOn", true)) BackgroundMode.ANIMATION else BackgroundMode.NONE
        set(v) { d.edit().putString("bgMode", v.key).apply(); Events.post(Events.SETTINGS) }
    var ambient: Boolean get() = bool("ambient", true); set(v) = set("ambient", v)
    /** Tocar un video lo reproduce al instante (la ficha queda en el menú «…»). */
    var tapPlays: Boolean get() = bool("tapPlays", true); set(v) = set("tapPlays", v)
    var lite: Boolean get() = bool("lite", isLowEndDevice); set(v) = set("lite", v)
    var palette: STGPalette
        get() = STGPalette.values().firstOrNull { it.key == d.getString("palette", "FIRE") } ?: STGPalette.FIRE
        set(v) { d.edit().putString("palette", v.key).apply(); Events.post(Events.SETTINGS) }
    var animation: STGAnimation
        get() = STGAnimation.values().firstOrNull { it.key == d.getString("animation", "ORBITAS") } ?: STGAnimation.ORBITAS
        set(v) { d.edit().putString("animation", v.key).apply(); Events.post(Events.SETTINGS) }
}

/** Colores de la interfaz según el tema claro u oscuro. El acento no cambia entre temas. */
class Theme(val dark: Boolean) {
    companion object {
        val current get() = Theme(Settings.dark)
        val accent = hex(0xFF7A59)
        val onAccent = hex(0x0B0B0D)
        val seenBlue = hex(0x3D8BFF)
    }
    val accentText get() = if (dark) accent else hex(0xB8451F)
    val base get() = if (dark) hex(0x0B0B0D) else hex(0xEEEEF2)
    val fg get() = if (dark) hex(0xF4F4F5) else hex(0x111114)
    val fg2 get() = if (dark) hex(0xB9B9C2) else hex(0x45454F)
    val fg3 get() = if (dark) hex(0x8E8E98) else hex(0x5F5F69)
    val glassSolid get() = if (dark) hex(0x1A1A1F, 0.86f) else hex(0xFFFFFF, 0.82f)
    val glass2 get() = if (dark) white(0.12f) else white(0.75f)
    val line get() = if (dark) white(0.14f) else black(0.10f)
    val track get() = if (dark) white(0.18f) else black(0.14f)
    /** Superficie de cristal: sin desenfoque real en Android antiguo, un relleno translúcido un poco más denso. */
    val glass get() = if (Settings.lite) glassSolid else if (dark) hex(0x1C1C22, 0.62f) else hex(0xFFFFFF, 0.62f)
}

/** Igual que en iPhone: «–:––» cuando no se sabe. */
fun formatTime(s: Double): String {
    if (s.isNaN() || s.isInfinite() || s < 0) return "–:––"
    val x = s.toInt()
    val h = x / 3600; val m = (x % 3600) / 60; val sec = x % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

val mainHandler = Handler(Looper.getMainLooper())
fun onMain(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block) }
fun background(block: () -> Unit) = Thread { try { block() } catch (_: Throwable) {} }.apply { priority = Thread.NORM_PRIORITY - 1 }.start()
