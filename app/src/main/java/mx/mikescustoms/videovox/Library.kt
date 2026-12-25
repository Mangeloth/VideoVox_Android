package mx.mikescustoms.videovox

import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.util.Size
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// MARK: - Videos: de dónde vienen y qué son

enum class VideoKind(val title: String) {
    GALLERY("Galería"), MOVIE("Películas"), TV("Series"), MUSIC("Música"), PODCAST("Podcasts"), HOME("Mis videos");

    companion object {
        /** Deduce el tipo por el nombre de la carpeta. */
        fun guess(path: String): VideoKind {
            val p = Normalizer.normalize(path.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
            if ("pelicula" in p || "movie" in p || "cine" in p) return MOVIE
            if ("serie" in p || "/tv" in p || p.startsWith("tv") || "temporada" in p || "season" in p) return TV
            if ("concierto" in p || "musica" in p || "music" in p || "videoclip" in p || "live" in p) return MUSIC
            if ("podcast" in p) return PODCAST
            return HOME
        }
    }
}

sealed class VideoSource {
    /** Video del equipo (MediaStore): cámara, descargas, WhatsApp, carpeta Movies… */
    data class Device(val uri: Uri) : VideoSource()
    /** Archivo propio de VideoVox (recibido o traído de Archivos). */
    data class Local(val file: File) : VideoSource()
    /** Video en una nube conectada; se ve directo o, si se descargó, desde el equipo. */
    data class Cloud(val file: CloudFile) : VideoSource()
}

data class Video(
    val id: String,
    var title: String,
    var subtitle: String,
    var kind: VideoKind,
    var duration: Double,
    val added: Long,
    val source: VideoSource
) {
    val uri: Uri get() = when (source) { is VideoSource.Device -> source.uri; is VideoSource.Local -> Uri.fromFile(source.file)
        is VideoSource.Cloud -> CloudStore.localFile(source.file)?.let { Uri.fromFile(it) } ?: Uri.EMPTY }
    val cloudFile: CloudFile? get() = (source as? VideoSource.Cloud)?.file
    /** true si está solo en la nube (no hay archivo en el equipo). */
    val isRemote: Boolean get() = cloudFile?.let { CloudStore.localFile(it) == null } ?: false
    /** Marca para las listas: avance de la descarga o «en la nube». */
    val cloudMark: String get() = cloudFile?.let { f -> CloudStore.progress(f)?.let { " · bajando ${(it * 100).toInt()} %" } ?: if (isRemote) " · en la nube" else "" } ?: ""
    val originName: String get() = when (source) {
        is VideoSource.Device -> if (kind == VideoKind.GALLERY) "Galería del equipo" else "En este equipo"
        is VideoSource.Local -> if (source.file.parentFile?.name == "Recibidos") "Recibido desde otra app" else "En VideoVox"
        is VideoSource.Cloud -> (CloudStore.account(source.file.account)?.kind?.title ?: "Nube") + if (isRemote) " · en la nube" else " · sin conexión"
    }
}

// MARK: - Avance de cada video (dónde te quedaste, visto o no)

object WatchProgress {
    sealed class State { object Unseen : State(); data class Started(val fraction: Double) : State(); object Seen : State() }
    private lateinit var d: SharedPreferences
    private var data = JSONObject()

    fun init(ctx: Context) {
        d = ctx.getSharedPreferences("progress", Context.MODE_PRIVATE)
        data = try { JSONObject(d.getString("watchProgress", "{}")!!) } catch (_: Throwable) { JSONObject() }
    }

    private fun entry(id: String) = data.optJSONObject(id)
    fun position(id: String) = entry(id)?.optDouble("pos", 0.0) ?: 0.0
    fun updated(id: String) = entry(id)?.optDouble("at", 0.0) ?: 0.0

    fun state(id: String, duration: Double): State {
        val e = entry(id) ?: return State.Unseen
        if (e.optDouble("seen", 0.0) > 0) return State.Seen
        val pos = e.optDouble("pos", 0.0); val dur = maxOf(duration, e.optDouble("dur", 0.0))
        if (pos > 5 && dur > 0) return State.Started(minOf(pos / dur, 1.0))
        return State.Unseen
    }

    fun save(id: String, position: Double, duration: Double) {
        val e = entry(id) ?: JSONObject()
        val nearEnd = duration > 0 && position > duration * 0.95
        e.put("pos", if (nearEnd) 0.0 else position)
        e.put("dur", duration)
        e.put("at", System.currentTimeMillis() / 1000.0)
        if (nearEnd) e.put("seen", 1)
        data.put(id, e); store()
    }

    fun markSeen(id: String, seen: Boolean) {
        val e = entry(id) ?: JSONObject()
        e.put("seen", if (seen) 1 else 0); e.put("pos", 0.0); e.put("at", System.currentTimeMillis() / 1000.0)
        data.put(id, e); store()
    }

    private fun store() { d.edit().putString("watchProgress", data.toString()).apply(); Events.post(Events.PROGRESS) }
}

val Video.progressState get() = WatchProgress.state(id, duration)
val Video.progressFraction: Double? get() = (progressState as? WatchProgress.State.Started)?.fraction
val Video.remainingText: String get() {
    if (duration <= 0) return ""
    val m = ((duration - WatchProgress.position(id)) / 60).toInt()
    return if (m >= 60) "Quedan ${m / 60} h ${m % 60} min" else "Quedan ${maxOf(m, 1)} min"
}

// MARK: - Capítulos

data class Chapter(val title: String, val start: Double)

object Chapters {
    /** Partes automáticas para poder saltar aunque el archivo no traiga capítulos. */
    fun automatic(duration: Double): List<Chapter> {
        if (duration <= 120) return listOf(Chapter("Inicio", 0.0))
        val n = maxOf(2, minOf(12, (duration / 600).toInt() + 1))
        val step = duration / n
        return (0 until n).map { Chapter("Parte ${it + 1}", it * step) }
    }

    fun index(time: Double, list: List<Chapter>): Int {
        var i = 0
        list.forEachIndexed { k, c -> if (c.start <= time + 0.5) i = k }
        return i
    }

    /** Capítulos que trae el archivo (lista «chpl» de MP4/M4V, la que usan iTunes y HandBrake). Si no trae, partes automáticas. */
    fun load(ctx: Context, v: Video, duration: Double, done: (List<Chapter>, Boolean) -> Unit) {
        background {
            val real = if (v.isRemote) emptyList() else try { Mp4Chapters.read(ctx, v.uri) } catch (_: Throwable) { emptyList() }
            onMain { if (real.size > 1) done(real, true) else done(automatic(duration), false) }
        }
    }
}

/** Lector mínimo de la lista de capítulos de Nero/QuickTime («chpl») dentro de moov/udta. */
object Mp4Chapters {
    fun read(ctx: Context, uri: Uri): List<Chapter> {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                val size = ch.size()
                val moov = find(ch, 0, size, "moov") ?: return emptyList()
                val udta = find(ch, moov.first, moov.second, "udta") ?: return emptyList()
                val chpl = find(ch, udta.first, udta.second, "chpl") ?: return emptyList()
                val len = (chpl.second - chpl.first).toInt().coerceAtMost(1 shl 20)
                val b = java.nio.ByteBuffer.allocate(len); ch.position(chpl.first); while (b.hasRemaining() && ch.read(b) > 0) {}
                b.flip()
                // Versión (1 byte) + banderas (3); la versión 1 trae 4 bytes más antes del número de capítulos.
                val version = b.get().toInt(); b.position(if (version == 1) 8 else 4)
                val count = b.get().toInt() and 0xFF
                val out = mutableListOf<Chapter>()
                repeat(count) {
                    if (b.remaining() < 9) return@repeat
                    val t = b.long / 10_000_000.0
                    val n = b.get().toInt() and 0xFF
                    if (b.remaining() < n) return@repeat
                    val bytes = ByteArray(n); b.get(bytes)
                    out.add(Chapter(String(bytes, Charsets.UTF_8).ifBlank { "Capítulo ${out.size + 1}" }, t))
                }
                return out
            }
        }
        return emptyList()
    }

    /** Busca una caja dentro del rango [start, end); devuelve el rango de su contenido. */
    private fun find(ch: java.nio.channels.FileChannel, start: Long, end: Long, type: String): Pair<Long, Long>? {
        var pos = start
        val h = java.nio.ByteBuffer.allocate(16)
        while (pos + 8 <= end) {
            h.clear(); h.limit(8); ch.position(pos); if (ch.read(h) < 8) return null
            h.flip()
            var len = h.int.toLong() and 0xFFFFFFFFL
            val t = String(ByteArray(4).also { h.get(it) }, Charsets.ISO_8859_1)
            var header = 8L
            if (len == 1L) { h.clear(); h.limit(8); if (ch.read(h) < 8) return null; h.flip(); len = h.long; header = 16 }
            else if (len == 0L) len = end - pos
            if (len < header) return null
            if (t == type) return Pair(pos + header, minOf(pos + len, end))
            pos += len
        }
        return null
    }
}

// MARK: - Biblioteca

object VideoLibrary {
    lateinit var ctx: Context
    var videos: List<Video> = emptyList(); private set
    private lateinit var metaPrefs: SharedPreferences
    private var meta = JSONObject()
    val folder: File get() = File(ctx.filesDir, "Videos").also { it.mkdirs() }
    val received: File get() = File(folder, "Recibidos").also { it.mkdirs() }
    private val extensions = setOf("mp4", "m4v", "mov", "3gp", "mkv", "webm")

    fun init(c: Context) {
        ctx = c
        metaPrefs = c.getSharedPreferences("videoMeta", Context.MODE_PRIVATE)
        meta = try { JSONObject(metaPrefs.getString("videoMeta", "{}")!!) } catch (_: Throwable) { JSONObject() }
    }

    fun video(id: String) = videos.firstOrNull { it.id == id }
    fun videos(kind: VideoKind?) = if (kind == null) videos else videos.filter { it.kind == kind }

    /** Empezados y sin terminar, el más reciente primero. */
    val continueWatching: List<Video> get() = videos.filter { it.progressState is WatchProgress.State.Started }
        .sortedByDescending { WatchProgress.updated(it.id) }

    val hasPermission: Boolean get() {
        val p = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_VIDEO else android.Manifest.permission.READ_EXTERNAL_STORAGE
        return ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private var loading = false
    private var again = false
    fun reload() {
        if (loading) { again = true; return }
        loading = true
        background {
            val list = try { (localVideos() + deviceVideos() + cloudVideos()).sortedByDescending { it.added } } catch (_: Throwable) { emptyList() }
            onMain {
                videos = list
                loading = false
                Events.post(Events.LIBRARY)
                if (again) { again = false; reload() } else fillDurations()
            }
        }
    }

    private fun metaFor(id: String) = meta.optJSONObject(id)

    // Videos del equipo
    private fun deviceVideos(): List<Video> {
        if (!hasPermission) return emptyList()
        val out = mutableListOf<Video>()
        val cols = mutableListOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DATE_TAKEN, MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
        if (Build.VERSION.SDK_INT >= 29) cols.add(MediaStore.Video.Media.RELATIVE_PATH) else cols.add(MediaStore.Video.Media.DATA)
        val df = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("es", "MX"))
        ctx.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols.toTypedArray(), null, null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
            val iId = c.getColumnIndexOrThrow(cols[0]); val iName = c.getColumnIndexOrThrow(cols[1]); val iDur = c.getColumnIndexOrThrow(cols[2])
            val iAdded = c.getColumnIndexOrThrow(cols[3]); val iTaken = c.getColumnIndexOrThrow(cols[4]); val iBucket = c.getColumnIndexOrThrow(cols[5])
            val iPath = c.getColumnIndexOrThrow(cols[6])
            while (c.moveToNext()) {
                val mid = c.getLong(iId)
                val name = c.getString(iName) ?: "video"
                val path = (c.getString(iPath) ?: "").lowercase()
                val bucket = c.getString(iBucket) ?: ""
                val taken = c.getLong(iTaken).takeIf { it > 0 } ?: (c.getLong(iAdded) * 1000)
                val id = "m:$mid"
                // Lo de la cámara, WhatsApp, capturas y descargas es «Galería»; lo que está en carpetas con nombre se acomoda solo.
                var kind = VideoKind.guess("$path/$name")
                val cameraLike = listOf("dcim", "camera", "whatsapp", "telegram", "screenrecord", "screenshots", "pictures", "download").any { it in path }
                if (cameraLike || kind == VideoKind.HOME) kind = VideoKind.GALLERY
                val m = metaFor(id)
                val title = m?.optString("title")?.takeIf { it.isNotEmpty() }
                    ?: if (kind == VideoKind.GALLERY) "Video del " + df.format(Date(taken)) else cleanName(name)
                val sub = if (kind == VideoKind.GALLERY) (bucket.ifEmpty { "Galería" }) else bucket
                out.add(Video(id, title, sub, kind, c.getLong(iDur) / 1000.0, taken,
                    VideoSource.Device(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mid))))
            }
        }
        return out
    }

    // Archivos propios (recibidos de otras apps o traídos de Archivos)
    private fun localVideos(): List<Video> {
        val root = folder
        val out = mutableListOf<Video>()
        root.walkTopDown().filter { it.isFile && it.extension.lowercase() in extensions }.forEach { f ->
            val rel = f.relativeTo(root).path
            val id = "f:$rel"
            val parent = File(rel).parent ?: ""
            val m = metaFor(id)
            out.add(Video(id, m?.optString("title")?.takeIf { it.isNotEmpty() } ?: cleanName(f.name),
                if (parent.isEmpty() || parent == "Recibidos") "Mis videos" else parent, VideoKind.guess(rel),
                m?.optDouble("dur", 0.0) ?: 0.0, f.lastModified(), VideoSource.Local(f)))
        }
        return out
    }

    private fun cloudVideos(): List<Video> = CloudStore.allFiles().map { f ->
        val m = metaFor(f.videoId)
        val parent = f.path.substringBeforeLast('/', "")
        Video(f.videoId, m?.optString("title")?.takeIf { it.isNotEmpty() } ?: cleanName(f.name),
            parent.ifEmpty { CloudStore.account(f.account)?.kind?.title ?: "Nube" }, VideoKind.guess(f.path),
            m?.optDouble("dur", 0.0) ?: 0.0, f.modified, VideoSource.Cloud(f))
    }

    fun cleanName(file: String): String = file.substringBeforeLast('.').replace('_', ' ').replace('.', ' ').trim()

    /** Lee la duración (y el título interno) de los archivos que aún no la tienen, sin bloquear la pantalla. */
    private var filling = false
    private fun fillDurations() {
        if (filling) return
        val pending = videos.filter { it.duration <= 0 && !it.isRemote }
        if (pending.isEmpty()) return
        filling = true
        background {
            for (v in pending) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, v.uri)
                    val m = metaFor(v.id) ?: JSONObject()
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { if (it > 0) m.put("dur", it / 1000.0) }
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { m.put("title", it) }
                    synchronized(meta) { meta.put(v.id, m) }
                } catch (_: Throwable) {} finally { try { r.release() } catch (_: Throwable) {} }
            }
            onMain {
                metaPrefs.edit().putString("videoMeta", meta.toString()).apply()
                filling = false
                // Solo se recarga si de verdad se aprendió algo (para no dar vueltas con archivos dañados).
                if (pending.any { (metaFor(it.id)?.optDouble("dur", 0.0) ?: 0.0) > 0 }) reload()
            }
        }
    }

    fun rememberDuration(id: String, d: Double) {
        if (d.isNaN() || d <= 0 || (metaFor(id)?.optDouble("dur", 0.0) ?: 0.0) > 0) return
        val m = metaFor(id) ?: JSONObject()
        m.put("dur", d); meta.put(id, m)
        metaPrefs.edit().putString("videoMeta", meta.toString()).apply()
        videos.firstOrNull { it.id == id }?.duration = d
    }

    /** Copia a «Mis videos» un video que llega de otra app (compartir, abrir con) o de Archivos. */
    fun importUri(uri: Uri): File? {
        return try {
            var name = "video.mp4"
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { name = it }
            }
            if (uri.scheme == "file") uri.lastPathSegment?.let { name = it }
            if ('.' !in name) name += ".mp4"
            name = name.replace(Regex("[/\\\\:?*\"<>|]"), " ")
            var dest = File(received, name)
            var n = 2
            while (dest.exists()) { dest = File(received, "${name.substringBeforeLast('.')} $n.${name.substringAfterLast('.')}"); n++ }
            ctx.contentResolver.openInputStream(uri)?.use { inp -> dest.outputStream().use { inp.copyTo(it, 1 shl 16) } } ?: return null
            dest
        } catch (_: Throwable) { null }
    }

    fun deleteLocal(v: Video) {
        val s = v.source as? VideoSource.Local ?: return
        s.file.delete()
        reload()
    }
}

// MARK: - Miniaturas

object Thumbnails {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    private val dir get() = File(VideoLibrary.ctx.cacheDir, "thumbs").also { it.mkdirs() }
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(2)

    private fun file(id: String): File {
        val safe = id.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").takeLast(120)
        return File(dir, "$safe.jpg")
    }

    fun cached(id: String): Bitmap? = cache.get(id)

    /** Imagen del video. */
    fun image(v: Video, done: (Bitmap?) -> Unit) {
        cache.get(v.id)?.let { done(it); return }
        pool.execute {
            var img: Bitmap? = null
            try {
                val f = file(v.id)
                if (f.exists()) img = BitmapFactory.decodeFile(f.path)
                if (img == null && !v.isRemote) {   // de lo que está solo en la nube no se baja nada
                    val src = v.source
                    if (src is VideoSource.Device && Build.VERSION.SDK_INT >= 29) {
                        img = try { VideoLibrary.ctx.contentResolver.loadThumbnail(src.uri, Size(480, 480), null) } catch (_: Throwable) { null }
                    }
                    if (img == null) img = frame(v.uri, if (v.duration > 0) v.duration * 0.12 else 10.0, 480)
                    img?.let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
                }
            } catch (_: Throwable) {}
            img?.let { cache.put(v.id, it) }
            onMain { done(img) }
        }
    }

    fun frame(uri: Uri, t: Double, width: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(VideoLibrary.ctx, uri)
            val us = (maxOf(0.0, t) * 1_000_000).toLong()
            val vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: width
            val vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: width
            val k = width.toFloat() / maxOf(vw, vh)
            if (Build.VERSION.SDK_INT >= 27 && k < 1)
                r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, (vw * k).toInt().coerceAtLeast(1), (vh * k).toInt().coerceAtLeast(1))
            else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) { null } finally { try { r.release() } catch (_: Throwable) {} }
    }

    /** Degradado propio de cada video (para los que aún no tienen imagen). */
    fun placeholderColors(id: String): IntArray {
        var h = 2166136261L
        for (b in id.toByteArray()) { h = ((h xor (b.toLong() and 0xFF)) * 16777619L) and 0xFFFFFFFFL }
        val pal = Settings.palette
        val a = (h % 100) / 100f; val b = ((h / 100) % 100) / 100f
        return intArrayOf(pal.color(0.35f + a * 0.6f), hex(0x0B0B0D), pal.color(b * 0.5f))
    }
}

// MARK: - Datos técnicos (audio, subtítulos, formato)

data class TechInfo(
    val codec: String = "—", val size: String = "", val isHEVC: Boolean = false,
    val audio: List<String> = emptyList(), val subtitles: List<String> = emptyList()
) {
    /** En equipos sin decodificador HEVC por hardware estos videos pueden ir lentos. */
    val hevcWarning get() = isHEVC && !hasHardwareHevc

    companion object {
        val hasHardwareHevc: Boolean by lazy {
            try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci ->
                    !ci.isEncoder && ci.supportedTypes.any { it.equals("video/hevc", true) } &&
                        (if (Build.VERSION.SDK_INT >= 29) ci.isHardwareAccelerated else !ci.name.lowercase().let { it.startsWith("omx.google") || it.startsWith("c2.android") })
                }
            } catch (_: Throwable) { true }
        }

        fun language(code: String?): String {
            if (code.isNullOrBlank() || code == "und") return "Pista"
            val l = Locale(code)
            return l.getDisplayLanguage(Locale("es")).replaceFirstChar { it.uppercase() }.ifBlank { code }
        }

        fun load(ctx: Context, v: Video, done: (TechInfo) -> Unit) {
            background {
                var t = TechInfo()
                if (v.isRemote) { onMain { done(t) }; return@background }
                val ex = MediaExtractor()
                try {
                    ex.setDataSource(ctx, v.uri, null)
                    val audio = mutableListOf<String>(); val subs = mutableListOf<String>()
                    for (i in 0 until ex.trackCount) {
                        val f = ex.getTrackFormat(i)
                        val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                        val lang = if (f.containsKey(MediaFormat.KEY_LANGUAGE)) f.getString(MediaFormat.KEY_LANGUAGE) else null
                        when {
                            mime.startsWith("video/") && t.codec == "—" -> {
                                val codec = when (mime) {
                                    MediaFormat.MIMETYPE_VIDEO_HEVC -> "HEVC (H.265)"
                                    MediaFormat.MIMETYPE_VIDEO_AVC -> "H.264"
                                    MediaFormat.MIMETYPE_VIDEO_MPEG4 -> "MPEG-4"
                                    MediaFormat.MIMETYPE_VIDEO_VP9 -> "VP9"
                                    "video/av01" -> "AV1"
                                    else -> "Otro"
                                }
                                var w = if (f.containsKey(MediaFormat.KEY_WIDTH)) f.getInteger(MediaFormat.KEY_WIDTH) else 0
                                var h = if (f.containsKey(MediaFormat.KEY_HEIGHT)) f.getInteger(MediaFormat.KEY_HEIGHT) else 0
                                val rot = if (Build.VERSION.SDK_INT >= 23 && f.containsKey(MediaFormat.KEY_ROTATION)) f.getInteger(MediaFormat.KEY_ROTATION) else 0
                                if (rot == 90 || rot == 270) { val x = w; w = h; h = x }
                                t = t.copy(codec = codec, size = if (w > 0) "$w×$h" else "", isHEVC = mime == MediaFormat.MIMETYPE_VIDEO_HEVC)
                            }
                            mime.startsWith("audio/") -> audio.add(language(lang))
                            mime.startsWith("text/") || mime == "application/x-subrip" || mime.contains("vtt") || mime.contains("tx3g") -> subs.add(language(lang))
                        }
                    }
                    t = t.copy(audio = if (audio.size > 1) audio else emptyList(), subtitles = subs)
                } catch (_: Throwable) {} finally { try { ex.release() } catch (_: Throwable) {} }
                onMain { done(t) }
            }
        }
    }
}
