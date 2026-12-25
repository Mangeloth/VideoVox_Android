package mx.mikescustoms.videovox

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.Build
import android.view.*
import android.widget.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.VideoSize
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

// MARK: - Barra de avance con marcas de capítulo y avance fino tipo iPod

class ScrubberView(ctx: Context) : View(ctx) {
    var duration = 0.0; set(v) { field = v; invalidate() }
    var value = 0.0; set(v) { field = v; if (!isScrubbing) invalidate() }
    var chapterStarts: List<Double> = emptyList(); set(v) { field = v; invalidate() }
    var isScrubbing = false; private set
    var scrubValue = 0.0; private set
    var speedName = ""; private set
    var rate = 1.0; private set
    var onScrub: ((Double) -> Unit)? = null
    var onScrubEnd: ((Double) -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastX = 0f

    override fun onDraw(c: Canvas) {
        val h = (if (isScrubbing) 6 else 4).dp.toFloat()
        val y = height / 2f - h / 2
        val w = width.toFloat()
        p.color = white(0.3f)
        c.drawRoundRect(0f, y, w, y + h, h / 2, h / 2, p)
        val v = if (isScrubbing) scrubValue else value
        val x = if (duration > 0) w * (v / duration).coerceIn(0.0, 1.0).toFloat() else 0f
        p.color = Theme.accent
        c.drawRoundRect(0f, y, x, y + h, h / 2, h / 2, p)
        if (duration > 0) {
            p.color = black(0.7f)
            for (s in chapterStarts.drop(1)) { val tx = (w * s / duration).toFloat(); c.drawRect(tx - 1.dp, y, tx + 1.dp, y + h, p) }
        }
        val k = (if (isScrubbing) 18 else 12).dp.toFloat()
        p.color = Color.WHITE
        p.setShadowLayer(3.dp.toFloat(), 0f, 0f, black(0.4f))
        c.drawCircle(x, height / 2f, k / 2, p)
        p.clearShadowLayer()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (duration <= 0) return false
                parent.requestDisallowInterceptTouchEvent(true)
                isScrubbing = true
                lastX = e.x
                // Tocar directo en la barra salta a ese punto.
                scrubValue = duration * (lastX / width).coerceIn(0f, 1f)
                updateSpeed(0f)
                onScrub?.invoke(scrubValue); invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isScrubbing) return false
                val below = maxOf(0f, abs(e.y - height / 2f) - 20.dp)
                updateSpeed(below)
                val dx = e.x - lastX
                lastX = e.x
                scrubValue = (scrubValue + dx / width * duration * rate).coerceIn(0.0, duration)
                onScrub?.invoke(scrubValue); invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isScrubbing) return false
                isScrubbing = false
                value = scrubValue
                onScrubEnd?.invoke(scrubValue); invalidate()
            }
        }
        return true
    }

    /** Como el iPod: entre más alejas el dedo de la barra, más fino avanza. */
    private fun updateSpeed(distance: Float) {
        val d = distance / 1f.dp
        when {
            d < 40 -> { speedName = "Velocidad alta"; rate = 1.0 }
            d < 90 -> { speedName = "Velocidad media"; rate = 0.5 }
            d < 140 -> { speedName = "Un cuarto de velocidad"; rate = 0.25 }
            else -> { speedName = "Avance fino"; rate = 0.08 }
        }
    }
}

// MARK: - Reproductor

class PlayerScreen(act: MainActivity, private val startVideo: Video, private val from: Double?) : Overlay(act), Rotatable {
    private val pb = Playback
    private val ctx = act
    private lateinit var box: FrameLayout
    private val texture = TextureView(ctx)
    private val leftGlow = View(ctx); private val rightGlow = View(ctx)
    private val controls = FrameLayout(ctx)
    private val topShade = View(ctx); private val bottomShade = View(ctx)
    private val done = TextView(ctx)
    private val scrubber = ScrubberView(ctx)
    private val elapsed = ctx.semibold(12f); private val remaining = ctx.semibold(12f)
    private val fitButton = ctx.roundButton(Icons.fill(), 40, dark = true)
    private val chapterLabel = ctx.label(12f)
    private val ambientLabel = ctx.semibold(11f)
    private val hud = FrameLayout(ctx)
    private val chaptersB = IconButton(ctx, Icons.chapters(), 44)
    private val subsB = IconButton(ctx, Icons.subtitles(), 44)
    private val backB = IconButton(ctx, Icons.skip(false), 48, 30)
    private val playB = IconButton(ctx, Icons.pause(), 56, 30)
    private val fwdB = IconButton(ctx, Icons.skip(true), 48, 30)
    private val volume = SeekBar(ctx)
    private val shareB = IconButton(ctx, Icons.share(), 40)
    private val speedLabel = ctx.semibold(13f)
    private val filmstrip = LinearLayout(ctx)
    private val frames = List(9) { ImageView(ctx) }
    private val spinner = ProgressBar(ctx)
    private var chapterOverlay: ChapterOverlay? = null
    private var fill = false
    private var videoW = 16; private var videoH = 9
    private val hideRun = Runnable { if (pb.player.isPlaying && !scrubber.isScrubbing && chapterOverlay == null) setControls(false) }
    private val ambientRun = object : Runnable { override fun run() { sampleAmbient(); mainHandler.postDelayed(this, if (Settings.lite) 1200 else 500) } }
    private var videoRect = RectF()
    private var shownError = false

    override fun build(): View {
        box = object : FrameLayout(ctx) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); layoutAll() }
        }
        box.setBackgroundColor(Color.BLACK)
        box.isClickable = true
        box.addView(leftGlow); box.addView(rightGlow)
        box.addView(texture)
        pb.player.setVideoTextureView(texture)

        buildControls()
        box.addView(controls, FrameLayout.LayoutParams(MATCH, MATCH))
        spinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        box.addView(spinner, FrameLayout.LayoutParams(48.dp, 48.dp))

        val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (chapterOverlay == null) setControls(controls.alpha < 0.5f); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val left = e.x < box.width / 2f
                pb.skip(if (left) -15.0 else 15.0)
                box.toast(if (left) "−15 s" else "+15 s", act.insetBottom + 80.dp)
                return true
            }
        })
        box.setOnTouchListener { _, e -> gd.onTouchEvent(e); true }

        box.listen(Events.PLAYBACK) { stateChanged() }
        box.listen(Events.TICK) { tick() }
        pb.player.addListener(videoSizeListener)
        return box
    }

    private val videoSizeListener = object : androidx.media3.common.Player.Listener {
        override fun onVideoSizeChanged(s: VideoSize) {
            if (s.width > 0 && s.height > 0) {
                videoW = (s.width * s.pixelWidthHeightRatio).toInt(); videoH = s.height
                box.requestLayout()
            }
        }
    }

    override fun onShow() {
        pb.open(ctx, startVideo, from)
        immersive(true)
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // El video se ve en la posición del equipo (vertical u horizontal); se respeta el bloqueo de giro del sistema.
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        mainHandler.post(ambientRun)
        scheduleHide()
        stateChanged()
    }

    override fun onClose() {
        pb.player.removeListener(videoSizeListener)
        pb.player.clearVideoTextureView(texture)
        pb.stop()
        mainHandler.removeCallbacks(ambientRun); mainHandler.removeCallbacks(hideRun)
        retriever?.let { r -> background { try { r.release() } catch (_: Throwable) {} } }; retriever = null
        immersive(false)
        act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    override fun back(): Boolean {
        chapterOverlay?.let { closeChapters(); return true }
        return false
    }

    /** Imagen en imagen: en la ventanita solo se ve el video. */
    fun pip(on: Boolean) {
        if (on) { closeChapters(); mainHandler.removeCallbacks(hideRun) }
        controls.visibility = if (on) View.GONE else View.VISIBLE
        if (!on) { immersive(true); setControls(true) }
        box.requestLayout()
    }
    val aspect get() = videoW to videoH

    override fun rotated() { box.post { box.requestLayout() } }

    private fun immersive(on: Boolean) {
        val c = WindowInsetsControllerCompat(act.window, act.window.decorView)
        if (on) { c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(WindowInsetsCompat.Type.systemBars()) }
        else c.show(WindowInsetsCompat.Type.systemBars())
    }

    // MARK: Armado

    private fun buildControls() {
        topShade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(black(0.65f), 0))
        bottomShade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, black(0.65f)))
        controls.addView(topShade); controls.addView(bottomShade)
        done.text = "Listo"; done.textSize = 15f; done.setTextColor(Color.WHITE)
        done.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        done.gravity = Gravity.CENTER
        done.background = roundRect(black(0.4f), 18f.dp)
        done.setOnClickListener { close() }
        for (l in listOf(elapsed, remaining)) l.setTextColor(Color.WHITE)
        elapsed.gravity = Gravity.END or Gravity.CENTER_VERTICAL; remaining.gravity = Gravity.CENTER_VERTICAL
        chapterLabel.setTextColor(white(0.8f))
        ambientLabel.text = "  Modo ambiente  "; ambientLabel.setTextColor(white(0.8f))
        ambientLabel.background = roundRect(black(0.4f), 8f.dp); ambientLabel.gravity = Gravity.CENTER
        ambientLabel.visibility = View.GONE
        fitButton.onTap { toggleFill() }
        scrubber.onScrub = { scrubbing(it) }
        scrubber.onScrubEnd = { scrubEnded(it) }
        for (v in listOf(done, elapsed, scrubber, remaining, fitButton, chapterLabel, ambientLabel)) controls.addView(v)

        speedLabel.setTextColor(Color.WHITE); speedLabel.gravity = Gravity.CENTER
        speedLabel.background = roundRect(black(0.55f), 14f.dp)
        speedLabel.visibility = View.GONE
        filmstrip.orientation = LinearLayout.HORIZONTAL
        filmstrip.background = roundRect(black(0.6f), 8f.dp)
        filmstrip.setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        filmstrip.visibility = View.GONE
        frames.forEachIndexed { i, iv ->
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.background = roundRect(white(0.1f), 4f.dp); iv.clipToOutline = true
            val lp = LinearLayout.LayoutParams(0, MATCH, 1f); if (i > 0) lp.marginStart = 3.dp
            filmstrip.addView(iv, lp)
        }
        controls.addView(filmstrip); controls.addView(speedLabel)

        hud.background = roundRect(if (Settings.lite) hex(0x151518, 0.95f) else hex(0x151518, 0.82f), 22f.dp, white(0.2f), 1)
        for (b in listOf(chaptersB, subsB, backB, playB, fwdB, shareB)) b.tint = Color.WHITE
        chaptersB.onTap { showChapters() }
        subsB.onTap { showTracks() }
        backB.onTap { pb.skip(-15.0); scheduleHide() }
        fwdB.onTap { pb.skip(15.0); scheduleHide() }
        playB.onTap { pb.togglePlay(); scheduleHide() }
        shareB.onTap { pb.video?.let { VideoActions.share(act, it) } }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        volume.max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volume.progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        volume.progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        volume.thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        volume.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(white(0.4f))
        volume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) am.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0); scheduleHide() }
            override fun onStartTrackingTouch(s: SeekBar) { mainHandler.removeCallbacks(hideRun) }
            override fun onStopTrackingTouch(s: SeekBar) { scheduleHide() }
        })
        for (v in listOf(chaptersB, subsB, backB, playB, fwdB, volume, shareB)) hud.addView(v, FrameLayout.LayoutParams(WRAP, WRAP))
        controls.addView(hud)
    }

    private fun place(v: View, x: Int, y: Int, w: Int, h: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(maxOf(w, 0), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(maxOf(h, 0), View.MeasureSpec.EXACTLY))
        v.layout(x, y, x + maxOf(w, 0), y + maxOf(h, 0))
    }

    /** Todo se acomoda a mano, igual que en iPhone (mismas medidas). */
    private fun layoutAll() {
        val W = box.width; val H = box.height
        if (W == 0) return
        val cut = act.window.decorView.rootWindowInsets
        val safeL = if (Build.VERSION.SDK_INT >= 28) cut?.displayCutout?.safeInsetLeft ?: 0 else 0
        val safeR = if (Build.VERSION.SDK_INT >= 28) cut?.displayCutout?.safeInsetRight ?: 0 else 0
        val safeT = if (Build.VERSION.SDK_INT >= 28) cut?.displayCutout?.safeInsetTop ?: 0 else 0
        val safeB = if (Build.VERSION.SDK_INT >= 28) cut?.displayCutout?.safeInsetBottom ?: 0 else 0
        // Video: ajustado (con franjas) o llenando la pantalla.
        val k = if (fill) maxOf(W.toFloat() / videoW, H.toFloat() / videoH) else minOf(W.toFloat() / videoW, H.toFloat() / videoH)
        val vw = (videoW * k).toInt(); val vh = (videoH * k).toInt()
        val vx = (W - vw) / 2; val vy = (H - vh) / 2
        place(texture, vx, vy, vw, vh)
        videoRect = RectF(maxOf(vx, 0).toFloat(), maxOf(vy, 0).toFloat(), minOf(vx + vw, W).toFloat(), minOf(vy + vh, H).toFloat())
        place(controls, 0, 0, W, H)
        place(spinner, W / 2 - 24.dp, H / 2 - 24.dp, 48.dp, 48.dp)
        place(topShade, 0, 0, W, 120.dp)
        place(bottomShade, 0, H - 150.dp, W, 150.dp)
        val left = maxOf(safeL, 16.dp); val right = maxOf(safeR, 16.dp); val top = maxOf(safeT, 14.dp)
        place(done, left, top, 70.dp, 36.dp)
        place(fitButton, W - right - 40.dp, top - 2.dp, 40.dp, 40.dp)
        val portrait = H > W
        val hh = 64.dp
        val hudTop = H - maxOf(safeB, 12.dp) - hh - 4.dp
        // En vertical la barra de tiempo baja arriba de los controles (arriba no cabe junto a Listo).
        val sx = if (portrait) left + 58.dp else left + 70.dp + 12.dp + 58.dp
        val sw = if (portrait) W - left - right - 116.dp else (W - right - 40.dp) - 12.dp - 58.dp - sx
        val sy = if (portrait) hudTop - 44.dp else top
        place(elapsed, sx - 58.dp, sy, 52.dp, 36.dp)
        place(scrubber, sx, sy, maxOf(sw, 40.dp), 36.dp)
        place(remaining, sx + maxOf(sw, 40.dp) + 6.dp, sy, 58.dp, 36.dp)
        if (portrait) place(chapterLabel, sx, sy - 20.dp, maxOf(sw, 40.dp), 18.dp) else place(chapterLabel, sx, top + 36.dp, maxOf(sw, 40.dp), 18.dp)
        ambientLabel.measure(0, 0)
        val aw = ambientLabel.measuredWidth
        place(ambientLabel, W - right - aw, top + 44.dp, aw, 20.dp)
        place(speedLabel, W / 2 - 110.dp, top + 62.dp, 220.dp, 28.dp)
        val fw = minOf(W - left - right, 640.dp)
        place(filmstrip, W / 2 - fw / 2, top + 62.dp + 28.dp + 8.dp, fw, fw / 9 * 9 / 16 + 6.dp)

        val hw = minOf(W - left - right, 600.dp)
        place(hud, W / 2 - hw / 2, hudTop, hw, hh)
        val cy = hh / 2
        place(chaptersB, 12.dp, cy - 22.dp, 44.dp, 44.dp)
        place(subsB, 58.dp, cy - 22.dp, 44.dp, 44.dp)
        val mid = (hw * 0.42f).toInt()
        place(playB, mid - 28.dp, cy - 28.dp, 56.dp, 56.dp)
        place(backB, mid - 28.dp - 56.dp, cy - 24.dp, 48.dp, 48.dp)
        place(fwdB, mid + 28.dp + 8.dp, cy - 24.dp, 48.dp, 48.dp)
        place(shareB, hw - 12.dp - 40.dp, cy - 20.dp, 40.dp, 40.dp)
        val vx2 = mid + 28.dp + 8.dp + 48.dp + 12.dp
        val volW = hw - 12.dp - 40.dp - 8.dp - vx2
        place(volume, vx2, cy - 16.dp, volW, 32.dp)
        val narrow = mid - 84.dp < 104.dp || volW < 50.dp
        volume.visibility = if (narrow) View.INVISIBLE else View.VISIBLE
        if (narrow) {
            // Teléfono en vertical: sin volumen (están los botones del equipo), los tres controles se reparten el hueco.
            val lo = 104.dp; val slot = (hw - 12.dp - 40.dp - lo) / 3; val bw = minOf(48.dp, slot); val pw = minOf(56.dp, slot)
            place(backB, lo + (slot - bw) / 2, cy - 24.dp, bw, 48.dp)
            place(playB, lo + slot + (slot - pw) / 2, cy - 28.dp, pw, 56.dp)
            place(fwdB, lo + 2 * slot + (slot - bw) / 2, cy - 24.dp, bw, 48.dp)
        }
        chapterOverlay?.let { place(it, 0, 0, W, H) }
        layoutGlows()
    }

    /** true cuando las franjas negras quedan arriba y abajo en lugar de a los lados. */
    private val barsAreVertical get() = videoRect.width() > 0 && videoRect.top > 24.dp && videoRect.left < 24.dp

    private fun layoutGlows() {
        val W = box.width; val H = box.height; val r = videoRect
        if (barsAreVertical) {
            place(leftGlow, 0, 0, W, maxOf(r.top.toInt() + 30.dp, 0))
            place(rightGlow, 0, minOf(r.bottom.toInt() - 30.dp, H), W, maxOf(H - r.bottom.toInt() + 30.dp, 0))
        } else {
            place(leftGlow, 0, 0, maxOf(r.left.toInt() + 30.dp, 0), H)
            place(rightGlow, minOf(r.right.toInt() - 30.dp, W), 0, maxOf(W - r.right.toInt() + 30.dp, 0), H)
        }
    }

    // MARK: Estado

    private fun stateChanged() {
        pb.error?.let { msg ->
            if (shownError) return
            shownError = true
            spinner.visibility = View.GONE
            act.alert("No se puede reproducir", msg, "Cerrar") { close() }
            return
        }
        playB.iconDrawable = if (pb.player.playWhenReady) Icons.pause() else Icons.play()
        scrubber.duration = pb.duration
        scrubber.chapterStarts = pb.chapters.map { it.start }
        act.refreshPip()
        tick()
    }

    private fun tick() {
        val t = pb.currentTime
        if (!scrubber.isScrubbing) {
            scrubber.value = t
            elapsed.text = formatTime(t)
            remaining.text = "−" + formatTime(maxOf(pb.duration - t, 0.0))
        }
        if (pb.chapters.isNotEmpty()) {
            val i = Chapters.index(if (scrubber.isScrubbing) scrubber.scrubValue else t, pb.chapters)
            chapterLabel.text = if (pb.realChapters) "Capítulo ${i + 1} · ${pb.chapters[i].title}" else pb.chapters[i].title
        }
        spinner.visibility = if (pb.isBuffering && pb.error == null) View.VISIBLE else View.GONE
    }

    // MARK: Controles

    private fun setControls(show: Boolean) {
        controls.animate().alpha(if (show) 1f else 0f).setDuration(250).start()
        if (show) scheduleHide()
    }

    private fun scheduleHide() {
        mainHandler.removeCallbacks(hideRun)
        mainHandler.postDelayed(hideRun, 4000)
    }

    private fun toggleFill() {
        fill = !fill
        fitButton.iconDrawable = if (fill) Icons.fit() else Icons.fill()
        box.requestLayout()
        mainHandler.postDelayed({ sampleAmbient() }, 300)
        scheduleHide()
    }

    // Avance fino con tira de cuadros
    private var filmCenter = -1000.0
    private var filmToken = 0
    private var retriever: MediaMetadataRetriever? = null

    private fun scrubbing(v: Double) {
        mainHandler.removeCallbacks(hideRun)
        speedLabel.visibility = View.VISIBLE
        speedLabel.text = scrubber.speedName + " · " + formatTime(v)
        elapsed.text = formatTime(v)
        remaining.text = "−" + formatTime(maxOf(pb.duration - v, 0.0))
        pb.seek(v)
        filmstrip.visibility = View.VISIBLE
        val spacing = maxOf(1.0, 20 * scrubber.rate)
        if (abs(v - filmCenter) > spacing * 2) loadFilmstrip(v, spacing)
        tick()
    }

    private fun scrubEnded(v: Double) {
        pb.seek(v, precise = true)
        speedLabel.visibility = View.GONE
        filmstrip.visibility = View.GONE
        filmCenter = -1000.0
        filmToken++
        scheduleHide()
    }

    private fun loadFilmstrip(t: Double, spacing: Double) {
        val v = pb.video ?: return
        if (v.isRemote) { filmstrip.visibility = View.GONE; return }
        filmCenter = t
        val token = ++filmToken
        frames.forEachIndexed { i, iv -> iv.foreground = if (i == 4) roundRect(0, 4f.dp, Theme.accent, 2.dp) else null }
        val dur = pb.duration
        background {
            synchronized(this) {
                val r = retriever ?: MediaMetadataRetriever().also { it.setDataSource(ctx, v.uri); retriever = it }
                // Del centro hacia afuera, para que lo más importante salga primero.
                for (i in listOf(4, 3, 5, 2, 6, 1, 7, 0, 8)) {
                    if (token != filmToken) return@background
                    val at = (t + (i - 4) * spacing).coerceIn(0.0, maxOf(dur - 1, 0.0))
                    val b = try {
                        if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime((at * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 200, 112)
                        else r.getFrameAtTime((at * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } catch (_: Throwable) { null }
                    onMain { if (token == filmToken) frames[i].setImageBitmap(b) }
                }
            }
        }
    }

    // MARK: Capítulos y pistas

    fun showChapters() {
        mainHandler.removeCallbacks(hideRun)
        val o = ChapterOverlay(ctx, this)
        chapterOverlay = o
        o.alpha = 0f
        box.addView(o)
        box.requestLayout()
        o.animate().alpha(1f).setDuration(200).start()
        o.reload()
    }

    fun closeChapters() {
        val o = chapterOverlay ?: return
        chapterOverlay = null
        o.animate().alpha(0f).setDuration(200).withEndAction { box.removeView(o) }.start()
        scheduleHide()
    }

    private fun showTracks() {
        mainHandler.removeCallbacks(hideRun)
        val opts = mutableListOf<Pair<String, () -> Unit>>()
        val subs = pb.options(C.TRACK_TYPE_TEXT)
        if (subs.isNotEmpty()) {
            opts.add((if (pb.subtitlesOff) "✓ " else "") + "Sin subtítulos" to { pb.select(null, C.TRACK_TYPE_TEXT) })
            for (o in subs) opts.add((if (o.selected && !pb.subtitlesOff) "✓ " else "") + "Subtítulos: " + o.name to { pb.select(o, C.TRACK_TYPE_TEXT) })
        }
        val audio = pb.options(C.TRACK_TYPE_AUDIO)
        if (audio.size > 1) for (o in audio) opts.add((if (o.selected) "✓ " else "") + "Audio: " + o.name to { pb.select(o, C.TRACK_TYPE_AUDIO) })
        if (opts.isEmpty()) { box.toast("Este video no trae subtítulos ni otros idiomas.", 100.dp); return }
        act.actionSheet("Subtítulos y audio", opts, "Cerrar")
    }

    // MARK: Modo ambiente: las franjas negras brillan con los colores del video

    private fun sampleAmbient() {
        val r = videoRect
        val vertical = barsAreVertical
        val bars = !fill && r.width() > 0 && (r.left > 24.dp || vertical)
        ambientLabel.visibility = if (bars && Settings.ambient) View.VISIBLE else View.GONE
        if (!bars || !Settings.ambient || !texture.isAvailable) { setAmbient(null, null); return }
        val bmp = try { texture.getBitmap(48, 27) } catch (_: Throwable) { null } ?: return
        if (vertical) {
            val h = bmp.height / 6
            setAmbient(average(bmp, 0, 0, bmp.width, h), average(bmp, 0, bmp.height - h, bmp.width, h))
        } else {
            val w = bmp.width / 6
            setAmbient(average(bmp, 0, 0, w, bmp.height), average(bmp, bmp.width - w, 0, w, bmp.height))
        }
        bmp.recycle()
    }

    private fun average(b: Bitmap, x: Int, y: Int, w: Int, h: Int): Int {
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, x, y, w, h)
        for (p in px) { r += Color.red(p); g += Color.green(p); bl += Color.blue(p); n++ }
        if (n == 0) return Color.BLACK
        // Se aviva un poco el color para que el brillo se note.
        val hsv = FloatArray(3)
        Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (bl / n).toInt(), hsv)
        hsv[1] = minOf(hsv[1] * 1.4f, 1f); hsv[2] = minOf(hsv[2] * 1.3f + 0.05f, 1f)
        return Color.HSVToColor(hsv)
    }

    private var ambientShown = false
    private fun setAmbient(l: Int?, r: Int?) {
        val dur = if (Settings.lite) 1000L else 600L
        if (l == null || r == null) {
            if (ambientShown) { ambientShown = false; leftGlow.animate().alpha(0f).setDuration(dur).start(); rightGlow.animate().alpha(0f).setDuration(dur).start() }
            return
        }
        val v = barsAreVertical
        fun grad(c: Int, toward: GradientDrawable.Orientation) = GradientDrawable(toward, intArrayOf(withAlpha(c, 0.85f), withAlpha(c, 0.25f), 0))
        val nl = grad(l, if (v) GradientDrawable.Orientation.BOTTOM_TOP else GradientDrawable.Orientation.RIGHT_LEFT)
        val nr = grad(r, if (v) GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.LEFT_RIGHT)
        // Fundido suave entre el color anterior y el nuevo.
        for ((view, d) in listOf(leftGlow to nl, rightGlow to nr)) {
            val old = view.background
            if (old == null || Settings.lite) view.background = d
            else view.background = android.graphics.drawable.TransitionDrawable(arrayOf(old.current, d)).apply { isCrossFadeEnabled = true; startTransition(dur.toInt()) }
        }
        if (!ambientShown) { ambientShown = true; leftGlow.alpha = 0f; rightGlow.alpha = 0f; leftGlow.animate().alpha(1f).setDuration(dur).start(); rightGlow.animate().alpha(1f).setDuration(dur).start() }
    }
}

// MARK: - Capítulos encima del video

class ChapterOverlay(private val ctx: MainActivity, private val player: PlayerScreen) : FrameLayout(ctx) {
    private val pb = Playback
    private val title = ctx.label(22f, bold = true).apply { setTextColor(Color.WHITE) }
    private val closeB = ctx.roundButton(Icons.close(), 40, dark = true)
    private val grid = RecyclerView(ctx)
    private val side = ctx.vstack(6.dp)
    private val thumbs = HashMap<Int, Bitmap>()
    private var cols = 3

    init {
        setBackgroundColor(hex(0x0B0B0D, if (Settings.lite) 0.95f else 0.86f))
        isClickable = true
        addView(title); addView(closeB); addView(grid); addView(side)
        closeB.onTap { player.closeChapters() }
        grid.layoutManager = GridLayoutManager(ctx, 3)
        grid.clipToPadding = false
        grid.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = pb.chapters.size
            override fun onCreateViewHolder(p: ViewGroup, t: Int) = object : RecyclerView.ViewHolder(ChapterCell(ctx)) {}
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                val c = h.itemView as ChapterCell
                val ch = pb.chapters[i]
                c.image.setImageBitmap(thumbs[i])
                c.title.text = "${i + 1}. ${ch.title}"
                c.time.text = formatTime(ch.start)
                c.image.foreground = if (i == pb.chapterIndex) roundRect(0, 8f.dp, Theme.accent, 2.dp) else null
                c.setOnClickListener { pb.goToChapter(i); player.closeChapters() }
            }
        }
        grid.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(out: Rect, v: View, parent: RecyclerView, s: RecyclerView.State) {
                val pos = parent.getChildAdapterPosition(v); val col = pos % cols; val gap = 12.dp
                out.left = col * gap / cols; out.right = gap - (col + 1) * gap / cols; out.bottom = 14.dp
            }
        })
    }

    fun reload() {
        title.text = if (pb.realChapters) "Capítulos" else "Partes"
        grid.adapter?.notifyDataSetChanged()
        grid.post { (grid.layoutManager as GridLayoutManager).scrollToPositionWithOffset(pb.chapterIndex, grid.height / 3) }
        buildSide()
        loadThumbs()
    }

    private fun buildSide() {
        side.removeAllViews()
        fun header(s: String) = side.add(ctx.semibold(12f).apply { text = s; setTextColor(white(0.6f)) }, top = 6.dp)
        fun option(s: String, on: Boolean, act: () -> Unit) = side.add(PillButton(ctx, s, 34).apply { isOn = on; onTap { act(); mainHandler.postDelayed({ buildSide() }, 150) } }, MATCH, 34.dp)
        val audio = pb.options(C.TRACK_TYPE_AUDIO)
        if (audio.size > 1) { header("AUDIO"); for (o in audio) option(o.name, o.selected) { pb.select(o, C.TRACK_TYPE_AUDIO) } }
        val subs = pb.options(C.TRACK_TYPE_TEXT)
        if (subs.isNotEmpty()) {
            header("SUBTÍTULOS")
            option("Sin subtítulos", pb.subtitlesOff) { pb.select(null, C.TRACK_TYPE_TEXT) }
            for (o in subs) option(o.name, o.selected && !pb.subtitlesOff) { pb.select(o, C.TRACK_TYPE_TEXT) }
        }
        side.visibility = if (side.childCount == 0) View.GONE else View.VISIBLE
        requestLayout()
    }

    private fun loadThumbs() {
        val v = pb.video ?: return
        if (v.isRemote) return
        val list = pb.chapters
        background {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, v.uri)
                list.forEachIndexed { i, c ->
                    if (!isAttachedToWindow && i > 0) return@forEachIndexed
                    val us = ((c.start + 3) * 1_000_000).toLong()
                    val b = try { if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180) else r.getFrameAtTime(us) } catch (_: Throwable) { null }
                    if (b != null) onMain { thumbs[i] = b; grid.adapter?.notifyItemChanged(i) }
                }
            } catch (_: Throwable) {} finally { try { r.release() } catch (_: Throwable) {} }
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val W = r - l; val H = b - t
        val ins = rootWindowInsets
        val cut = if (Build.VERSION.SDK_INT >= 28) ins?.displayCutout else null
        val sl = maxOf(cut?.safeInsetLeft ?: 0, 20.dp); val sr = maxOf(cut?.safeInsetRight ?: 0, 20.dp); val st = maxOf(cut?.safeInsetTop ?: 0, 16.dp)
        fun place(v: View, x: Int, y: Int, w: Int, h: Int) {
            v.measure(MeasureSpec.makeMeasureSpec(maxOf(w, 0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxOf(h, 0), MeasureSpec.EXACTLY)); v.layout(x, y, x + w, y + h)
        }
        place(title, sl, st, 300.dp, 40.dp)
        place(closeB, W - sr - 40.dp, st, 40.dp, 40.dp)
        val sideW = if (side.visibility == View.GONE) 0 else 200.dp
        side.measure(MeasureSpec.makeMeasureSpec(sideW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        place(side, W - sr - sideW, st + 56.dp, sideW, minOf(side.measuredHeight, H - st - 56.dp))
        val gw = W - sl - sr - if (sideW > 0) sideW + 20.dp else 0
        val newCols = if (gw > 700.dp) 4 else 3
        if (newCols != cols) { cols = newCols; (grid.layoutManager as GridLayoutManager).spanCount = cols }
        grid.setPadding(0, 0, 0, 16.dp)
        place(grid, sl, st + 52.dp, gw, H - st - 52.dp)
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
}

class ChapterCell(ctx: Context) : LinearLayout(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = roundRect(white(0.1f), 8f.dp); clipToOutline = true }
    val title = ctx.semibold(13f).apply { setTextColor(Color.WHITE) }
    val time = ctx.label(11f).apply { setTextColor(white(0.6f)) }
    init {
        orientation = VERTICAL
        addView(object : FrameLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) { val x = MeasureSpec.getSize(w); super.onMeasure(w, MeasureSpec.makeMeasureSpec(x * 9 / 16, MeasureSpec.EXACTLY)) }
        }.also { it.addView(image, FrameLayout.LayoutParams(MATCH, MATCH)) }, LayoutParams(MATCH, WRAP))
        add(title, top = 4.dp); add(time, top = 2.dp)
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        isClickable = true
    }
}
