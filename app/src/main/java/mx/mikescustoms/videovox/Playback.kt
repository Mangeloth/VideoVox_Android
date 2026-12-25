package mx.mikescustoms.videovox

import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters

/** Una pista de audio o de subtítulos que se puede elegir. */
data class TrackOption(val name: String, val group: Tracks.Group?, val index: Int, val selected: Boolean)

/** Reproducción compartida por el reproductor en pantalla (y luego el control de la tele). */
object Playback {
    lateinit var player: ExoPlayer; private set
    var video: Video? = null; private set
    var chapters: List<Chapter> = emptyList(); private set
    var realChapters = false; private set
    var duration = 0.0; private set
    var error: String? = null; private set
    private var lastSave = 0L

    val isPlaying get() = player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
    val currentTime get() = player.currentPosition.coerceAtLeast(0) / 1000.0
    val isBuffering get() = player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE && video != null
    val chapterIndex get() = Chapters.index(currentTime, chapters)

    fun init(ctx: Context) {
        player = ExoPlayer.Builder(ctx)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(15_000).setSeekForwardIncrementMs(15_000)
            .build()
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && p.playbackState == Player.STATE_READY) {
                    val d = p.duration / 1000.0
                    val v = video
                    if (v != null && d > 0 && Math.abs(d - duration) > 1) {
                        duration = d
                        VideoLibrary.rememberDuration(v.id, d)
                        if (!realChapters) chapters = Chapters.automatic(d)
                    }
                }
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && p.playbackState == Player.STATE_ENDED) {
                    video?.let { WatchProgress.markSeen(it.id, true) }
                }
                Events.post(Events.PLAYBACK)
            }
            override fun onPlayerError(e: PlaybackException) {
                error = when (e.errorCode) {
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "Este equipo no puede decodificar el formato de este video."
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "El archivo ya no está en el equipo."
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Revisa tu conexión a internet."
                    else -> "El video no se puede abrir (${e.errorCodeName})."
                }
                Events.post(Events.PLAYBACK)
            }
        })
        // Cada medio segundo: aviso para la barra y guardar el avance cada 5 s.
        mainHandler.post(object : Runnable {
            override fun run() {
                if (video != null) {
                    val now = System.currentTimeMillis()
                    if (now - lastSave > 5000 && player.isPlaying) { lastSave = now; saveProgress() }
                    Events.post(Events.TICK)
                }
                mainHandler.postDelayed(this, 500)
            }
        })
    }

    /** Abre un video. `from` null = donde te quedaste. */
    fun open(ctx: Context, v: Video, from: Double? = null) {
        saveProgress()
        error = null
        video = v
        duration = v.duration
        chapters = Chapters.automatic(v.duration)
        realChapters = false
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(null).build()
        player.playWhenReady = true
        val start = ((from ?: WatchProgress.position(v.id)) * 1000).toLong().let { if (it > 1000) it else 0L }
        if (!v.isRemote) { player.setMediaItem(MediaItem.fromUri(v.uri), start); player.prepare() }
        else {
            player.stop(); player.clearMediaItems()
            val f = v.cloudFile!!
            background {
                val src = try { CloudStore.account(f.account)?.let { CloudClient(it).streamSource(f) } } catch (_: Exception) { null }
                onMain {
                    if (video !== v) return@onMain   // ya se eligió otro o se cerró
                    if (src == null) { error = "No se pudo abrir desde la nube. Revisa tu conexión o vuelve a conectar la cuenta."; Events.post(Events.PLAYBACK); return@onMain }
                    val http = DefaultHttpDataSource.Factory().setUserAgent("VideoVox/1.1 (Android)").setConnectTimeoutMs(30_000).setReadTimeoutMs(30_000).setDefaultRequestProperties(src.headers)
                    player.setMediaSource(DefaultMediaSourceFactory(http).createMediaSource(MediaItem.fromUri(src.url)), start)
                    player.prepare()
                }
            }
        }
        Chapters.load(ctx, v, v.duration) { list, real ->
            if (video?.id != v.id) return@load
            if (real) { chapters = list; realChapters = true }
            else if (duration > 0) chapters = Chapters.automatic(duration)
            Events.post(Events.PLAYBACK)
        }
        Events.post(Events.PLAYBACK)
    }

    fun togglePlay() { if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); player.play() } }

    fun seek(t: Double, precise: Boolean = false) {
        val x = t.coerceIn(0.0, maxOf(duration - 0.5, 0.0))
        player.setSeekParameters(if (precise) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        player.seekTo((x * 1000).toLong())
    }

    fun skip(s: Double) = seek(currentTime + s, precise = true)

    fun goToChapter(i: Int) {
        if (chapters.isEmpty()) return
        seek(chapters[i.coerceIn(0, chapters.size - 1)].start, precise = true)
    }
    fun nextChapter() = goToChapter(chapterIndex + 1)
    /** Como en el iPod: si ya avanzaste un poco, regresa al inicio del capítulo; si no, al anterior. */
    fun previousChapter() {
        val i = chapterIndex
        if (i < chapters.size && currentTime - chapters[i].start > 3) goToChapter(i) else goToChapter(i - 1)
    }

    fun stop() {
        saveProgress()
        player.stop()
        player.clearMediaItems()
        video = null
        chapters = emptyList()
        Events.post(Events.PLAYBACK)
    }

    fun saveProgress() {
        val v = video ?: return
        if (duration <= 0) return
        WatchProgress.save(v.id, currentTime, duration)
    }

    // Pistas de audio y subtítulos
    fun options(type: Int): List<TrackOption> {
        val out = mutableListOf<TrackOption>()
        for (g in player.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                val name = f.label ?: TechInfo.language(f.language).let { if (it == "Pista") "Pista ${out.size + 1}" else it }
                out.add(TrackOption(name, g, i, g.isTrackSelected(i)))
            }
        }
        return out
    }

    val subtitlesOff get() = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || options(C.TRACK_TYPE_TEXT).none { it.selected }

    fun select(o: TrackOption?, type: Int) {
        val b = player.trackSelectionParameters.buildUpon()
        if (o?.group == null) b.setTrackTypeDisabled(type, true)
        else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(o.group.mediaTrackGroup, o.index))
        player.trackSelectionParameters = b.build()
    }
}
