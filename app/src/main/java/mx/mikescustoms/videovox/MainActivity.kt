package mx.mikescustoms.videovox

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.*
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class VideoVoxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashCatcher.install(this)
        // Si hay un error pendiente de mostrar, arrancar con cuidado para no volver a caer antes de enseñarlo.
        if (CrashCatcher.pending(this) != null) { try { startAll() } catch (_: Throwable) {}; return }
        startAll()
    }

    private fun startAll() {
        Settings.init(this); WatchProgress.init(this); CloudStore.init(this); VideoLibrary.init(this); Playback.init(this)
    }
}

/** Una pantalla dentro de la navegación (equivalente a un UIViewController dentro de un UINavigationController). */
abstract class Screen(val act: MainActivity) {
    lateinit var nav: NavStack
    var root: View? = null
    abstract fun build(): View
    open fun onShow() {}
    fun view(): View = root ?: build().also { root = it }
    val ctx get() = act
    fun push(s: Screen) = nav.push(s)
    fun pop() = nav.pop()
    val padTop get() = act.insetTop
    val padLeft get() = if (act.tablet) 0 else act.insetLeft
    val padRight get() = act.insetRight
    val padBottom get() = act.bottomChrome
}

/** Pila de pantallas con animación de deslizamiento como en iOS. */
class NavStack(val act: MainActivity, rootScreen: Screen) {
    val host = FrameLayout(act)
    val screens = mutableListOf<Screen>()
    init { push(rootScreen, false) }

    fun push(s: Screen, animated: Boolean = true) {
        s.nav = this
        val v = s.view()
        (v.parent as? ViewGroup)?.removeView(v)
        host.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        val prev = screens.lastOrNull()?.root
        screens.add(s)
        s.onShow()
        if (animated && prev != null) {
            v.translationX = host.width.toFloat()
            v.animate().translationX(0f).setDuration(280).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            prev.animate().translationX(-host.width * 0.3f).alpha(0f).setDuration(280).withEndAction { prev.visibility = View.GONE; prev.translationX = 0f; prev.alpha = 1f }.start()
        } else prev?.visibility = View.GONE
    }

    fun pop(): Boolean {
        if (screens.size <= 1) return false
        val top = screens.removeAt(screens.size - 1)
        val v = top.root!!
        val prev = screens.last()
        prev.root?.let { p -> p.visibility = View.VISIBLE; p.translationX = -host.width * 0.3f; p.animate().translationX(0f).setDuration(260).start() }
        prev.onShow()
        v.animate().translationX(host.width.toFloat()).setDuration(260).withEndAction { host.removeView(v) }.start()
        act.syncSoon()
        return true
    }

    fun popToRoot() {
        while (screens.size > 1) { val s = screens.removeAt(screens.size - 1); host.removeView(s.root) }
        screens[0].root?.visibility = View.VISIBLE; screens[0].onShow()
        act.syncSoon()
    }
}

/** Pantalla a pantalla completa encima de todo (reproductor, carrusel). Entra con un fundido. */
abstract class Overlay(val act: MainActivity) {
    var root: View? = null
    abstract fun build(): View
    fun view(): View = root ?: build().also { root = it }
    open fun onShow() {}
    open fun onClose() {}
    /** Se vuelve a ver porque se cerró lo que tenía encima. */
    open fun onReturn() {}
    /** Devuelve true si manejó «atrás» por sí misma. */
    open fun back(): Boolean = false
    fun close() = act.dismiss(this)
}

class MainActivity : Activity() {
    lateinit var rootLayout: FrameLayout
    private lateinit var content: FrameLayout
    lateinit var tabBar: TabBar
    private var sidebar: Sidebar? = null
    val stacks = mutableListOf<NavStack>()
    var selected = 0; private set
    val overlays = mutableListOf<Overlay>()
    var insetTop = 0; private set
    var insetBottom = 0; private set
    var insetLeft = 0; private set
    var insetRight = 0; private set
    private val insetListeners = mutableListOf<() -> Unit>()
    /** Tablet (ancho mínimo de 600 dp): barra lateral + contenido, como en iPad. */
    var tablet = false; private set
    lateinit var library: LibraryScreen; private set
    val sidebarWidth get() = sidebar?.let { (if (resources.configuration.screenWidthDp > 900) 260 else 220).dp + insetLeft } ?: 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashCatcher.pending(this)?.let { CrashCatcher.show(this, it); return }
        // Pantalla completa, incluida la zona del notch.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) { window.isNavigationBarContrastEnforced = false; window.isStatusBarContrastEnforced = false }

        rootLayout = FrameLayout(this)
        rootLayout.addView(STGBackgroundView(this), FrameLayout.LayoutParams(MATCH, MATCH))
        content = FrameLayout(this)
        rootLayout.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        tabBar = TabBar(this) { select(it) }
        rootLayout.addView(tabBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        setContentView(rootLayout)
        tablet = resources.configuration.smallestScreenWidthDp >= 600
        library = LibraryScreen(this)

        if (tablet) {
            tabBar.visibility = View.GONE
            val stack = NavStack(this, library)
            stacks.add(stack)
            content.addView(stack.host, FrameLayout.LayoutParams(MATCH, MATCH))
            sidebar = Sidebar(this).also { rootLayout.addView(it, 2, FrameLayout.LayoutParams(WRAP, MATCH)) }
        } else {
            stacks.add(NavStack(this, library))
            stacks.add(NavStack(this, CloudScreen(this)))
            stacks.add(NavStack(this, SettingsScreen(this)))
            for (s in stacks) { content.addView(s.host, FrameLayout.LayoutParams(MATCH, MATCH)); s.host.visibility = View.GONE }
            select(0)
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, ins ->
            val bars = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insetTop = bars.top; insetBottom = bars.bottom; insetLeft = bars.left; insetRight = bars.right
            tabBar.setPadding(insetLeft, 0, insetRight, insetBottom)
            layoutContent()
            insetListeners.forEach { it() }
            ins
        }

        rootLayout.listen(Events.SETTINGS) { applyTheme() }
        applyTheme()
        rootLayout.listen(Events.LIBRARY) { syncSoon() }
        requestLibrary()
        if (intent?.data?.let { CloudAuth.handleRedirect(it) } != true) handleShared(intent)
        mainHandler.postDelayed({ CloudStore.autoSync() }, 4000)
        registerPip()
        intent?.getStringExtra("demo")?.let { d -> mainHandler.postDelayed({ demo(d) }, 2500) }
    }

    private fun layoutContent() {
        val lp = content.layoutParams as FrameLayout.LayoutParams
        lp.leftMargin = sidebarWidth
        content.layoutParams = lp
        sidebar?.relayout()
    }

    fun currentStack() = stacks[selected]
    fun onInsets(cb: () -> Unit) { insetListeners.add(cb); cb() }

    /** Espacio que ocupa abajo la barra de pestañas. */
    val bottomChrome get() = if (tablet) insetBottom else tabBar.barHeight + insetBottom

    fun select(i: Int) {
        if (tablet) return
        if (i == selected && stacks[i].host.visibility == View.VISIBLE) { stacks[i].popToRoot(); return }
        stacks.forEachIndexed { k, s -> s.host.visibility = if (k == i) View.VISIBLE else View.GONE }
        selected = i
        tabBar.setSelected(i)
        stacks[i].screens.lastOrNull()?.onShow()
        syncSoon()
    }

    /** iPad/tablet: la barra lateral cambia lo que se ve a la derecha. */
    fun showRoot(s: Screen) {
        val st = stacks[0]
        st.screens.forEach { it.root?.let { v -> st.host.removeView(v) } }
        st.screens.clear()
        st.push(s, false)
    }

    private fun applyTheme() {
        val dark = Settings.dark
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    // MARK: Pantallas encima de todo

    fun present(o: Overlay, fade: Boolean = true) {
        overlays.add(o)
        val v = o.view()
        rootLayout.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        if (fade) { v.alpha = 0f; v.animate().alpha(1f).setDuration(220).start() }
        o.onShow()
    }

    fun dismiss(o: Overlay, then: (() -> Unit)? = null) {
        if (!overlays.remove(o)) return
        val v = o.root ?: return
        o.onClose()
        // En vertical el carrusel de abajo se va a cerrar: no hace falta despertarlo.
        overlays.lastOrNull()?.let { if (tablet || landscape || it !is FlowScreen) it.onReturn() }
        syncSoon()
        v.animate().alpha(0f).setDuration(200).withEndAction { rootLayout.removeView(v); then?.invoke() }.start()
    }

    fun toast(text: String) = rootLayout.toast(text, if (overlays.isEmpty()) bottomChrome else insetBottom)

    /** Tocar un video: se reproduce directo; si «Tocar un video lo reproduce» está apagado, abre su ficha. */
    fun open(v: Video) { if (Settings.tapPlays) play(v) else currentStack().push(DetailScreen(this, v)) }

    fun play(v: Video, from: Double? = null) {
        overlays.lastOrNull { it is PlayerScreen }?.let { dismiss(it) }
        present(PlayerScreen(this, v, from))
    }

    fun openFlow(videos: List<Video>) {
        if (videos.isEmpty() || overlays.any { it is FlowScreen }) return
        present(FlowScreen(this, videos))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        overlays.lastOrNull()?.let { if (!it.back()) dismiss(it); return }
        if (stacks[selected].pop()) return
        if (!tablet && selected != 0) { select(0); return }
        moveTaskToBack(true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        layoutContent()
        overlays.forEach { (it as? Rotatable)?.rotated() }
        syncOrientation()
    }

    // MARK: Carrusel según la posición del teléfono
    // Horizontal = carrusel; vertical = pantallas normales. Se revisa al girar, al cerrar lo que estaba encima
    // (por ejemplo el reproductor), al cambiar de pestaña y al volver a la app.

    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val inPip get() = Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode
    private val syncRun = Runnable { syncOrientation() }
    fun syncSoon() { mainHandler.removeCallbacks(syncRun); mainHandler.post(syncRun) }

    private fun syncOrientation() {
        if (tablet || !::library.isInitialized || stacks.isEmpty() || inPip || isDestroyed) return
        val top = overlays.lastOrNull()
        if (landscape) {
            if (top == null && selected == 0 && stacks[0].screens.size == 1 && VideoLibrary.videos.isNotEmpty()) openFlow(library.flowVideos())
        } else if (top is FlowScreen) dismiss(top)
    }

    // MARK: Imagen en imagen (el video sigue en una ventanita al salir de la app)

    private val pipAction = "mx.mikescustoms.videovox.PIP_TOGGLE"
    private val pipReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { Playback.togglePlay() } }
    private var pipRegistered = false
    private val canPip get() = Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun registerPip() {
        if (!canPip) return
        ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(pipAction), ContextCompat.RECEIVER_NOT_EXPORTED)
        pipRegistered = true
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(syncRun)
        if (pipRegistered) unregisterReceiver(pipReceiver)
    }

    private fun pipParams(p: PlayerScreen): PictureInPictureParams {
        val (w, h) = p.aspect
        // Android solo acepta proporciones entre 1:2.39 y 2.39:1.
        val k = (w.toFloat() / maxOf(h, 1)).coerceIn(0.42f, 2.38f)
        val playing = Playback.player.playWhenReady
        val pi = PendingIntent.getBroadcast(this, 1, Intent(pipAction).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val label = if (playing) "Pausa" else "Reproducir"
        val icon = Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        return PictureInPictureParams.Builder().setAspectRatio(Rational((k * 1000).toInt(), 1000)).setActions(listOf(RemoteAction(icon, label, label, pi))).build()
    }

    fun refreshPip() { if (inPip) (overlays.lastOrNull() as? PlayerScreen)?.let { try { setPictureInPictureParams(pipParams(it)) } catch (_: Exception) {} } }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val p = overlays.lastOrNull() as? PlayerScreen ?: return
        if (canPip && Playback.player.playWhenReady) try { enterPictureInPictureMode(pipParams(p)) } catch (_: Exception) {}
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        (overlays.lastOrNull() as? PlayerScreen)?.pip(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) syncSoon()
    }

    // MARK: Permiso para ver los videos del equipo

    val videoPermission get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun requestLibrary() {
        VideoLibrary.reload()
        if (checkSelfPermission(videoPermission) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(videoPermission), 7)
    }

    fun askVideoPermission() {
        if (checkSelfPermission(videoPermission) == PackageManager.PERMISSION_GRANTED) { VideoLibrary.reload(); return }
        if (shouldShowRequestPermissionRationale(videoPermission) || !asked) { asked = true; requestPermissions(arrayOf(videoPermission), 7) }
        else openAppSettings()
    }
    private var asked = false

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        VideoLibrary.reload()
        Events.post(Events.SETTINGS)
    }

    fun openAppSettings() {
        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun onResume() {
        super.onResume()
        // Lo que se grabó o borró mientras VideoVox estaba en segundo plano.
        if (::tabBar.isInitialized) { VideoLibrary.reload(); syncSoon() }
    }

    override fun onStart() { super.onStart(); overlays.forEach { (it as? FlowScreen)?.active(true) } }

    override fun onStop() {
        super.onStop()
        if (!::tabBar.isInitialized) return
        Playback.saveProgress()
        // Fuera de la pantalla (y sin ventanita) el video se pausa; antes seguía el audio sin forma de pararlo.
        Playback.player.pause()
        overlays.forEach { (it as? FlowScreen)?.active(false) }
    }

    // MARK: Videos que llegan de otras apps («Compartir» o «Abrir con»)

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.data?.let { CloudAuth.handleRedirect(it) } != true) handleShared(intent)
        intent?.getStringExtra("demo")?.let { demo(it) }
    }

    private fun handleShared(i: Intent?) {
        if (i == null) return
        val uris = mutableListOf<Uri>()
        when (i.action) {
            Intent.ACTION_SEND -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM))?.let { uris.addAll(it) }
            Intent.ACTION_VIEW -> i.data?.let { if (it.scheme == "content" || it.scheme == "file") uris.add(it) }
        }
        if (uris.isNotEmpty()) importAll(uris)
        i.action = null
    }

    private fun importAll(uris: List<Uri>) {
        toast(if (uris.size == 1) "Guardando el video en «Mis videos»…" else "Guardando ${uris.size} videos en «Mis videos»…")
        background {
            val ok = uris.count { VideoLibrary.importUri(it) != null }
            onMain {
                VideoLibrary.reload()
                toast(if (ok == uris.size) (if (ok == 1) "Listo: está en «Mis videos»." else "Listo: $ok videos en «Mis videos».") else "No se pudieron guardar ${uris.size - ok} videos.")
            }
        }
    }

    /** Elegir videos de la app Archivos (Drive, USB, descargas…). */
    fun importFromFiles() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }
        try { startActivityForResult(i, 42) } catch (_: Exception) { toast("No hay una app de archivos disponible") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 42 || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) } ?: data.data?.let { uris.add(it) }
        if (uris.isNotEmpty()) importAll(uris)
    }

    /** Solo en compilaciones de prueba: abre una pantalla concreta para las capturas automáticas. */
    fun demo(what: String) {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0 || !::tabBar.isInitialized) return
        while (overlays.isNotEmpty()) { val o = overlays.removeAt(overlays.size - 1); o.onClose(); o.root?.let { rootLayout.removeView(it) } }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val v = VideoLibrary.videos.firstOrNull { it.kind != VideoKind.GALLERY } ?: VideoLibrary.videos.firstOrNull()
        when {
            what.startsWith("tab") -> { stacks.forEach { it.popToRoot() }; if (tablet) showRoot(library) else select(what.removePrefix("tab").toInt()) }
            what == "seed" -> { VideoLibrary.videos.filter { it.kind != VideoKind.GALLERY && it.duration > 60 }.take(2).forEachIndexed { i, x -> WatchProgress.save(x.id, x.duration * (0.3 + 0.3 * i), x.duration) } }
            what == "ficha" -> v?.let { if (!tablet) select(0); stacks[0].popToRoot(); stacks[0].push(DetailScreen(this, it)) }
            what == "player" -> v?.let { play(it) }
            what == "capitulos" -> v?.let { val p = PlayerScreen(this, it, null); present(p); mainHandler.postDelayed({ p.showChapters() }, 1500) }
            what == "carrusel" -> openFlow(library.flowVideos())
            what == "ajustes" -> if (tablet) showRoot(SettingsScreen(this)) else select(2)
        }
    }
}

/** Las pantallas encima de todo que se reacomodan al girar. */
interface Rotatable { fun rotated() }

/** Barra de pestañas de teléfono: Videos · Nube · Ajustes. */
class TabBar(ctx: MainActivity, val onSelect: (Int) -> Unit) : LinearLayout(ctx) {
    private val items = mutableListOf<Pair<IconDrawable, TextView>>()
    val barHeight = 56.dp
    private var sel = 0
    init {
        orientation = HORIZONTAL
        val titles = listOf("Videos" to Icons.video(), "Nube" to Icons.cloud(), "Ajustes" to Icons.settings())
        titles.forEachIndexed { i, (t, ic) ->
            val col = ctx.vstack().apply { gravity = Gravity.CENTER; isClickable = true; setOnClickListener { onSelect(i) } }
            col.add(ImageView(ctx).apply { setImageDrawable(ic) }, 24.dp, 24.dp, gravity = Gravity.CENTER_HORIZONTAL)
            val l = ctx.semibold(10f).apply { text = t; gravity = Gravity.CENTER }
            col.add(l, top = 3.dp)
            addView(col, LayoutParams(0, barHeight, 1f))
            items.add(ic to l)
        }
        listen(Events.SETTINGS) { refresh() }
        refresh()
    }
    fun setSelected(i: Int) { sel = i; refresh() }
    private fun refresh() {
        val t = Theme.current
        // Casi opaca: Android no difumina lo que pasa por debajo como iOS.
        setBackgroundColor(if (t.dark) hex(0x0E0E12, 0.96f) else hex(0xF4F4F7, 0.96f))
        items.forEachIndexed { i, (ic, l) -> val c = if (i == sel) t.accentText else t.fg3; ic.color = c; l.setTextColor(c) }
    }
}

/** Tablet: barra lateral con BIBLIOTECA (Todo, categorías, Carrusel) y MÁS (Nube, Ajustes). */
class Sidebar(private val act: MainActivity) : FrameLayout(act) {
    private val logo = act.label(26f, bold = true).apply { text = "VideoVox" }
    private val list = act.vstack(4.dp)
    private val scroll = ScrollView(act)
    private var selected = 0
    private val buttons = mutableListOf<Pair<Int, SidebarButton>>()

    init {
        val col = act.vstack()
        col.add(logo, top = 20.dp, start = 12.dp, bottom = 10.dp)
        scroll.addView(list)
        col.add(scroll, MATCH, 0, 1f)
        addView(col, LayoutParams(MATCH, MATCH))
        listen(Events.LIBRARY) { rebuild() }
        listen(Events.SETTINGS) { paint() }
        rebuild(); paint()
    }

    fun relayout() {
        val lp = layoutParams ?: return
        lp.width = act.sidebarWidth
        layoutParams = lp
        setPadding(act.insetLeft + 10.dp, act.insetTop, 10.dp, act.insetBottom)
    }

    private fun paint() {
        val t = Theme.current
        background = roundRect(t.glass, 0f)
        logo.setTextColor(t.fg)
        buttons.forEach { it.second.refresh() }
        for (i in 0 until list.childCount) (list.getChildAt(i) as? TextView)?.takeIf { it !is SidebarButton }?.setTextColor(t.fg3)
    }

    private fun rebuild() {
        list.removeAllViews(); buttons.clear()
        fun header(s: String) = list.add(act.semibold(12f).apply { text = s; setTextColor(Theme.current.fg3); setPadding(12.dp, 14.dp, 0, 4.dp) })
        fun add(title: String, icon: IconDrawable, tag: Int, action: () -> Unit) {
            val b = SidebarButton(act, title, icon)
            b.isOn = tag == selected
            b.setOnClickListener { selected = tag; buttons.forEach { it.second.isOn = it.first == tag }; action() }
            buttons.add(tag to b)
            list.add(b, MATCH, 44.dp)
        }
        header("BIBLIOTECA")
        add("Todo", Icons.video(), 0) { pick(null) }
        val kinds = VideoKind.values().filter { k -> VideoLibrary.videos.any { it.kind == k } }
        kinds.forEachIndexed { i, k -> add(k.title, Icons.chapters(), 10 + i) { pick(k) } }
        add("Carrusel", Icons.carousel(), 5) { pick(act.library.category); act.openFlow(act.library.flowVideos()) }
        header("MÁS")
        add("Nube", Icons.cloud(), 6) { act.showRoot(CloudScreen(act)) }
        add("Ajustes", Icons.settings(), 7) { act.showRoot(SettingsScreen(act)) }
    }

    private fun pick(k: VideoKind?) {
        if (act.stacks[0].screens.firstOrNull() !== act.library) act.showRoot(act.library) else act.stacks[0].popToRoot()
        act.library.category = k
    }
}

class SidebarButton(ctx: MainActivity, title: String, private val icon: IconDrawable) : TextView(ctx) {
    var isOn = false; set(v) { field = v; refresh() }
    init {
        text = title
        textSize = 16f
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
        icon.setBounds(0, 0, 24.dp, 24.dp)
        setCompoundDrawables(icon, null, null, null)
        compoundDrawablePadding = 12.dp
        setPadding(12.dp, 0, 12.dp, 0)
        isClickable = true
        maxLines = 1
        refresh()
    }
    fun refresh() {
        val t = Theme.current
        background = if (isOn) roundRect(Theme.accent, 12f.dp) else null
        val c = if (isOn) Theme.onAccent else t.fg
        setTextColor(c); icon.color = c
    }
}
