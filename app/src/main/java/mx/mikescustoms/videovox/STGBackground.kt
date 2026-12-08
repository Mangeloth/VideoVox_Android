package mx.mikescustoms.videovox

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

enum class STGPalette(val key: String, val stops: Array<FloatArray>) {
    FIRE("FIRE", arrayOf(floatArrayOf(0f, 0f, 0f), floatArrayOf(120f, 0f, 0f), floatArrayOf(255f, 80f, 0f), floatArrayOf(255f, 220f, 70f))),
    ICE("ICE", arrayOf(floatArrayOf(0f, 0f, 28f), floatArrayOf(0f, 45f, 220f), floatArrayOf(0f, 210f, 255f), floatArrayOf(220f, 250f, 255f))),
    UV("UV", arrayOf(floatArrayOf(18f, 0f, 70f), floatArrayOf(40f, 0f, 220f), floatArrayOf(130f, 0f, 255f), floatArrayOf(255f, 70f, 220f))),
    OCEAN("OCEAN", arrayOf(floatArrayOf(0f, 8f, 35f), floatArrayOf(0f, 45f, 180f), floatArrayOf(0f, 180f, 230f), floatArrayOf(0f, 245f, 210f))),
    TOXIC("TOXIC", arrayOf(floatArrayOf(0f, 18f, 0f), floatArrayOf(0f, 150f, 35f), floatArrayOf(120f, 255f, 0f), floatArrayOf(255f, 235f, 0f))),
    SUNSET("SUNSET", arrayOf(floatArrayOf(100f, 0f, 0f), floatArrayOf(255f, 65f, 0f), floatArrayOf(255f, 0f, 155f), floatArrayOf(150f, 0f, 255f))),
    STAGE("STAGE", arrayOf(floatArrayOf(55f, 60f, 70f), floatArrayOf(170f, 180f, 195f), floatArrayOf(190f, 235f, 255f), floatArrayOf(255f, 255f, 255f)));

    fun color(value: Float, alpha: Float = 1f) = mix(stops, value, alpha)

    companion object {
        /** Color de la paleta para un valor entre 0 y 1. */
        fun mix(stops: Array<FloatArray>, value: Float, alpha: Float = 1f): Int {
            val x = value.coerceIn(0f, 1f) * 3
            val i = min(2, x.toInt()); val f = x - i
            val a = stops[i]; val b = stops[i + 1]
            fun m(k: Int) = (a[k] + (b[k] - a[k]) * f).roundToInt().coerceIn(0, 255)
            return Color.argb((alpha.coerceIn(0f, 1f) * 255).roundToInt(), m(0), m(1), m(2))
        }
    }
}

/** Las 8 animaciones de fondo: formas libres. */
enum class STGAnimation(val key: String, val title: String) {
    AURORA("AURORA", "Aurora"), NEBULA("NEBULA", "Nebulosa"), ONDAS("ONDAS", "Ondas"), CORTINA("CORTINA", "Cortina"),
    ORBITAS("ORBITAS", "Órbitas"), LAVA("LAVA", "Lava"), PRISMA("PRISMA", "Prisma"), NUCLEO("NUCLEO", "Núcleo")
}

private enum class Kind { GLOW, DOT, BAND, RING, PLANE, RAY }

private class Sprite(
    val kind: Kind, val cx: Float, val cy: Float, var w: Float, var h: Float, val tone: Float,
    val tone2: Float = 0f, val alpha: Float = 1f, var opacity: Float = 1f, val angle: Float = 0f,
    val skew: Float = 0f, val offset: Float = 0f, val border: Float = 0f
)

/**
 * Fondo animado a pantalla completa (incluida la zona del notch). Dibuja degradados radiales y lineales en Canvas,
 * igual que la versión de iPhone; en modo Portada muestra la carátula desenfocada.
 */
class STGBackgroundView(ctx: Context) : View(ctx) {
    private val start = SystemClock.uptimeMillis()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val veilPaint = Paint()
    private var running = false
    private var lastFrame = 0L
    /** Energía de la música (0…1) de otra fuente; si no hay, se simula un golpe. */
    var musicEnergy: (() -> Double)? = null

    init { listen(Events.SETTINGS) { settingsChanged() } }

    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            val fps = if (Settings.lite) 20 else 30
            val now = SystemClock.uptimeMillis()
            if (now - lastFrame >= 1000 / fps - 2) { lastFrame = now; invalidate() }
            postOnAnimation(this)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); settingsChanged() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); running = false; removeCallbacks(frame) }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) settingsChanged()
    }

    private fun settingsChanged() {
        val animate = Settings.backgroundOn && isAttachedToWindow && isShown
        if (animate && !running) { running = true; postOnAnimation(frame) }
        else if (!animate) { running = false; removeCallbacks(frame) }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val theme = Theme.current
        c.drawColor(theme.base)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        drawSprites(c, w, h, theme)
        // Velo para que se lean los textos.
        val b = theme.base
        val colors = intArrayOf(withAlpha(b, if (theme.dark) 0.35f else 0.5f), withAlpha(b, if (theme.dark) 0.10f else 0.2f), withAlpha(b, if (theme.dark) 0.5f else 0.6f))
        veilPaint.shader = LinearGradient(0f, 0f, 0f, h, colors, floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, veilPaint)
    }

    private fun drawSprites(c: Canvas, w: Float, h: Float, theme: Theme) {
        val s = Settings
        val on = s.backgroundOn
        val t = if (on) (SystemClock.uptimeMillis() - start).toDouble() else 4200.0
        val react = s.reactive && on
        var e = 0f
        if (react) {
            e = musicEnergy?.invoke()?.toFloat() ?: simulatedBeat(t).toFloat()
        }
        val sprites = sprites(s.animation, t, e, react, s.lite, w, h)
        // Agudos: los puntos crecen y aparecen destellos chicos que se apagan rápido (platillos).
        if (react) {
            val tr = simulatedBeat(t + 250).toFloat() * 0.8f
            for (sp in sprites) if (sp.kind == Kind.DOT) {
                sp.w *= 1 + 0.7f * tr; sp.h *= 1 + 0.7f * tr; sp.opacity *= 0.55f + 0.7f * tr
            }
            val slot = floor(t / 180)
            fun rnd(n: Double): Float { val x = sin(n * 91.345 + 7.13) * 43758.5453; return (x - floor(x)).toFloat() }
            for (k in 0 until if (s.lite) 4 else 9) {
                val seed = slot * 13 + k * 7.7
                val sz = (0.025f + 0.035f * rnd(seed + 3)) * min(w, h) * (0.6f + 0.8f * tr)
                sprites.add(Sprite(Kind.DOT, rnd(seed) * w, rnd(seed + 1) * h, sz, sz, 0.85f + 0.15f * rnd(seed + 2), alpha = 1f,
                    opacity = tr.toDouble().pow(1.6).toFloat() * (0.5f + 0.5f * rnd(seed + 5))))
            }
        }
        val stops = s.palette.stops
        val strength = s.level.toFloat() * if (theme.dark) 1f else 0.7f
        for (sp in sprites) drawSprite(c, sp, stops, strength)
    }

    private fun drawSprite(c: Canvas, sp: Sprite, stops: Array<FloatArray>, strength: Float) {
        val col = STGPalette.mix(stops, sp.tone, sp.alpha)
        val clear = STGPalette.mix(stops, sp.tone, 0f)
        val op = (sp.opacity * strength).coerceIn(0f, 1f)
        if (op <= 0.003f || sp.w <= 0f || sp.h <= 0f) return
        paint.reset(); paint.isAntiAlias = true
        paint.alpha = (op * 255).roundToInt()
        c.save()
        c.translate(sp.cx, sp.cy)
        if (sp.angle != 0f) c.rotate(Math.toDegrees(sp.angle.toDouble()).toFloat())
        if (sp.skew != 0f) c.skew(tan(sp.skew), 0f)
        val hw = sp.w / 2; val hh = sp.h / 2
        when (sp.kind) {
            Kind.GLOW, Kind.DOT -> {
                c.scale(hw, hh)
                paint.shader = RadialGradient(0f, 0f, 1f, intArrayOf(col, clear),
                    if (sp.kind == Kind.DOT) floatArrayOf(0f, 0.7f) else null, Shader.TileMode.CLAMP)
                paint.alpha = (op * 255).roundToInt()
                c.drawCircle(0f, 0f, 1f, paint)
            }
            Kind.BAND -> {
                c.translate(-hw, -hh)
                c.save()
                c.translate(sp.w * 0.5f, sp.h * 0.55f)
                c.scale(hw, hh)
                paint.shader = RadialGradient(0f, 0f, 1f, intArrayOf(STGPalette.mix(stops, 0.95f, 0.9f), col, clear),
                    floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
                paint.alpha = (op * 255).roundToInt()
                c.drawRect(-1f, -1.1f, 1f, 0.9f, paint)
                c.restore()
            }
            Kind.RING -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = sp.border.dp
                paint.color = col
                paint.alpha = (Color.alpha(col) * op).roundToInt()
                c.drawCircle(0f, 0f, hw - paint.strokeWidth / 2, paint)
            }
            Kind.PLANE -> {
                paint.shader = LinearGradient(-hw, -hh, hw, hh, clear, STGPalette.mix(stops, sp.tone2, sp.alpha), Shader.TileMode.CLAMP)
                paint.alpha = (op * 255).roundToInt()
                c.drawRoundRect(-hw, -hh, hw, hh, sp.w * 0.16f, sp.w * 0.16f, paint)
            }
            Kind.RAY -> {
                c.translate(0f, -sp.offset)
                paint.shader = LinearGradient(0f, -sp.h, 0f, 0f, STGPalette.mix(stops, 0.95f), STGPalette.mix(stops, 0.5f, 0.2f), Shader.TileMode.CLAMP)
                paint.alpha = (op * 255).roundToInt()
                c.drawRoundRect(-hw, -sp.h, hw, 0f, hw, hw, paint)
            }
        }
        c.restore()
    }

    companion object {
        /** Golpe simulado a 120 BPM (vista previa del modo reactivo). */
        fun simulatedBeat(t: Double) = exp(-((t % 500) / 500) * 5) * (0.7 + 0.3 * abs(sin(t / 2000)))

        private fun sprites(anim: STGAnimation, t: Double, e: Float, react: Boolean, lite: Boolean, width: Float, height: Float): MutableList<Sprite> {
            val W = width / 100; val H = height / 100
            fun S(x: Double) = sin(x).toFloat()
            fun C(x: Double) = cos(x).toFloat()
            fun fr(x: Double) = x - floor(x)
            fun rnd(n: Double) = fr(sin(n * 91.345 + 7.13) * 43758.5453)
            val out = mutableListOf<Sprite>()
            fun add(kind: Kind, x: Float, y: Float, w: Float, h: Float, tone: Float, tone2: Float = 0f, alpha: Float = 1f, opacity: Float = 1f,
                    angle: Float = 0f, skew: Float = 0f, offset: Float = 0f, border: Float = 0f) =
                out.add(Sprite(kind, x, y, w, h, tone, tone2, alpha, opacity, angle, skew, offset, border))
            fun sq(kind: Kind, px: Float, py: Float, s: Float, tone: Float, alpha: Float = 1f, opacity: Float = 1f, tone2: Float = 0f, angle: Float = 0f, border: Float = 0f) =
                add(kind, px * W, py * H, s * W, s * W, tone, tone2, alpha, opacity, angle, border = border)

            when (anim) {
                STGAnimation.AURORA -> for (k in 0 until 5) {
                    val d = k.toDouble()
                    val s = (95 + 25 * S(t / 3100 + d * 1.7)) * (1 + 0.3f * e)
                    sq(Kind.GLOW, 50 + 38 * S(t / (5200 + d * 900) + d * 1.3), 50 + 36 * S(t / (6100 + d * 700) + d * 2.1), s, 0.35f + 0.16f * k, alpha = 0.95f)
                }
                STGAnimation.NEBULA -> {
                    sq(Kind.GLOW, 30f, 35f, 120f, 0.35f, alpha = 0.6f)
                    sq(Kind.GLOW, 75f, 75f, 110f, 0.55f, alpha = 0.5f)
                    for (j in 0 until if (lite) 22 else 40) {
                        val d = j.toDouble()
                        val sp = 0.000035 + 0.00007 * rnd(d + 3)
                        val y = 112 - fr(rnd(d) + t * sp * (1 + 2.5 * e)).toFloat() * 124
                        val s = (1 + 2.6 * rnd(d + 7)).toFloat() * (1 + 0.8f * e)
                        sq(Kind.DOT, rnd(d + 11).toFloat() * 100 + 3 * S(t / 1700 + d), y, s, (0.75 + 0.25 * rnd(d + 5)).toFloat(),
                            opacity = 0.35f + 0.65f * abs(S(t / 650 + d * 1.9)))
                    }
                }
                STGAnimation.ONDAS -> {
                    sq(Kind.GLOW, 50f, 60f, 70 + 30 * e, 0.45f, alpha = 0.8f)
                    val period = if (react) 500.0 else 1400.0
                    for (k in 0 until 6) {
                        val age = fr(t / (period * 6) + k / 6.0).toFloat()
                        sq(Kind.RING, 50f, 60f, 8 + age * 200, 0.55f + 0.45f * (1 - age), opacity = (1 - age).toDouble().pow(1.4).toFloat(), border = 1.5f + 3 * (1 - age))
                    }
                }
                STGAnimation.CORTINA -> for (k in 0 until 5) {
                    val d = k.toDouble()
                    add(Kind.BAND, (10 + 20f * k + 12 * S(t / 2300 + d * 1.4)) * W, (48 + 6 * S(t / 2900 + d)) * H,
                        30 * W * (1 + 0.6f * e), 135 * H, 0.45f + 0.12f * k, alpha = 0.8f,
                        opacity = 0.55f + 0.35f * S(t / 1300 + d * 2), angle = 0.21f * S(t / 3100 + d), skew = 0.28f * S(t / 1900 + d * 0.7))
                }
                STGAnimation.ORBITAS -> {
                    sq(Kind.GLOW, 50f, 50f, 60 + 25 * e, 0.5f, alpha = 0.85f)
                    for (k in 0 until 6) {
                        val d = k.toDouble(); val dir = if (k % 2 == 1) 1.0 else -1.0
                        val rx = 16 + 7f * k; val ry = rx * 1.25f
                        for (g in 0 until if (lite) 3 else 5) {
                            val a = dir * t / (2000 + 450 * d) + d * 1.1 - dir * g * 0.11
                            val s = (5.5f - g * 0.9f) * (1 + 0.6f * e)
                            add(Kind.DOT, (50 + rx * C(a)) * W, 50 * H + ry * S(a) * W, s * W, s * W, 1f, opacity = 1 - g * 0.2f)
                        }
                    }
                }
                STGAnimation.LAVA -> {
                    add(Kind.GLOW, 50 * W, 108 * H, 150 * W, 80 * W, 0.6f, alpha = 0.9f)
                    for (k in 0 until 7) {
                        val d = k.toDouble()
                        val s = (32 + 16 * rnd(d)).toFloat() * (1 + 0.25f * e)
                        val y = 118 - fr(t / (16000 + d * 2300) + rnd(d + 9)).toFloat() * 136
                        add(Kind.GLOW, (12 + k * 12.5f + 9 * S(t / 2700 + d)) * W, y * H, s * W, s * W * (1 + 0.15f * S(t / 900 + d)), 0.45f + 0.08f * k, alpha = 0.95f)
                    }
                }
                STGAnimation.PRISMA -> for (k in 0 until 6) {
                    val d = k.toDouble(); val dir = if (k % 2 == 1) 1.0 else -1.0
                    val sc = (0.45f + 0.13f * k) * (1 + 0.15f * e)
                    sq(Kind.PLANE, 50f, 50f, 75 * sc, 0.35f + 0.1f * k, tone2 = 0.55f + 0.08f * k, alpha = 0.6f,
                        angle = ((dir * t / (60 + 18 * d) + d * 30) * PI / 180).toFloat())
                }
                STGAnimation.NUCLEO -> {
                    sq(Kind.GLOW, 50f, 50f, 130f, 0.35f, alpha = 0.5f)
                    sq(Kind.GLOW, 50f, 50f, 55 + 30 * e, 0.7f, alpha = 0.95f)
                    val rays = if (lite) 20 else 32
                    for (k in 0 until rays) {
                        val d = k.toDouble()
                        val sp = 0.5f + 0.5f * S(t / 170 + d * 0.9) * S(t / 530 + d * 0.4)
                        val L = 8 + 24 * (if (react) (sp * (0.4f + e)).coerceIn(0f, 1.2f) else sp)
                        add(Kind.RAY, 50 * W, 50 * H, 1.6f * W, L * W, 0.9f, angle = ((d * 360 / rays + t / 120) * PI / 180).toFloat(), offset = 15 * W)
                    }
                }
            }
            return out
        }
    }
}
