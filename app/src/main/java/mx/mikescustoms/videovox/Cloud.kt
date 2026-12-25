package mx.mikescustoms.videovox

// Videos en la nube: Dropbox, Google Drive, OneDrive y WebDAV (Nextcloud, discos en red…)
//
// Igual que en iPhone: VideoVox guarda solo la lista de tus videos en la nube. Al tocar uno se ve
// directo, sin descargarlo. Si lo dejas «sin conexión», se baja completo al equipo.

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class CloudKind(val title: String) {
    DROPBOX("Dropbox"), GDRIVE("Google Drive"), ONEDRIVE("OneDrive"), WEBDAV("WebDAV");
    val usesOAuth get() = this != WEBDAV
}

class CloudAccount(
    val id: String, val kind: CloudKind, var label: String, var rootId: String = "", var rootName: String = "",
    val serverUrl: String? = null, val user: String? = null, var lastSync: Long = 0, var count: Int = 0
) {
    fun json() = JSONObject().apply {
        put("id", id); put("kind", kind.name); put("label", label); put("rootId", rootId); put("rootName", rootName)
        serverUrl?.let { put("serverUrl", it) }; user?.let { put("user", it) }; put("lastSync", lastSync); put("count", count)
    }
    companion object {
        fun from(o: JSONObject) = CloudAccount(o.getString("id"), CloudKind.valueOf(o.getString("kind")), o.optString("label"), o.optString("rootId"),
            o.optString("rootName"), o.optStr("serverUrl"), o.optStr("user"), o.optLong("lastSync"), o.optInt("count"))
    }
}

/** Un video en la nube. */
data class CloudFile(val account: String, val fileId: String, val path: String, val name: String, val size: Long, val modified: Long) {
    val videoId get() = "c:$account:$fileId"
    val ext get() = name.substringAfterLast('.', "").lowercase()
    fun json() = JSONObject().put("account", account).put("fileId", fileId).put("path", path).put("name", name).put("size", size).put("modified", modified)
    companion object {
        fun from(o: JSONObject) = CloudFile(o.getString("account"), o.getString("fileId"), o.optString("path"), o.optString("name"), o.optLong("size"), o.optLong("modified"))
    }
}

/** Dirección para ver un video directo de la nube, con los encabezados que pida el servicio. */
class StreamSource(val url: String, val headers: Map<String, String> = emptyMap())

class CloudEntry(val id: String, val name: String, val isFolder: Boolean, val size: Long, val modified: Long, val path: String)

class CloudSecret(var access: String? = null, var refresh: String? = null, var expiry: Long = 0, var password: String? = null) {
    fun json() = JSONObject().apply { access?.let { put("access", it) }; refresh?.let { put("refresh", it) }; put("expiry", expiry); password?.let { put("password", it) } }
    companion object { fun from(o: JSONObject) = CloudSecret(o.optStr("access"), o.optStr("refresh"), o.optLong("expiry"), o.optStr("password")) }
}

class CloudError(message: String, val isAuth: Boolean = false, val code: Int = 0) : Exception(message) {
    companion object {
        fun auth() = CloudError("Hay que volver a iniciar sesión.", isAuth = true)
        fun http(c: Int) = CloudError(if (c == 401 || c == 403) "El servicio rechazó el acceso ($c)." else "El servidor respondió $c.", code = c)
        fun parse() = CloudError("Respuesta inesperada del servicio.")
    }
}

// MARK: Claves de cada servicio

object CloudKeys {
    // Claves públicas de la app (no son contraseñas). Con ellas puestas, el usuario solo inicia sesión con su cuenta.
    // Vacías = todavía no se registra la app en ese servicio y se pide la clave en la pantalla de la nube.
    private const val BUILTIN_DROPBOX = ""
    private const val BUILTIN_GOOGLE = ""
    private const val BUILTIN_GOOGLE_SECRET = ""
    private const val BUILTIN_MICROSOFT = ""

    private val p get() = CloudStore.prefs
    private fun get(k: String) = p.getString(k, "") ?: ""
    private fun put(k: String, v: String) = p.edit().putString(k, v.trim()).apply()
    var dropbox: String get() = get("cloudKeyDropbox"); set(v) = put("cloudKeyDropbox", v)
    var google: String get() = get("cloudKeyGoogle"); set(v) = put("cloudKeyGoogle", v)
    var microsoft: String get() = get("cloudKeyMicrosoft"); set(v) = put("cloudKeyMicrosoft", v)
    /** Google pide el «secreto» a los clientes de escritorio (en Android se usa ese tipo de cliente). */
    var googleSecret: String get() = get("cloudKeyGoogleSecret").ifEmpty { if (google.isEmpty()) BUILTIN_GOOGLE_SECRET else "" }; set(v) = put("cloudKeyGoogleSecret", v)

    fun custom(k: CloudKind) = when (k) { CloudKind.DROPBOX -> dropbox; CloudKind.GDRIVE -> google; CloudKind.ONEDRIVE -> microsoft; CloudKind.WEBDAV -> "" }
    fun isCustom(k: CloudKind) = custom(k).isNotEmpty()
    fun key(k: CloudKind) = custom(k).ifEmpty { when (k) { CloudKind.DROPBOX -> BUILTIN_DROPBOX; CloudKind.GDRIVE -> BUILTIN_GOOGLE; CloudKind.ONEDRIVE -> BUILTIN_MICROSOFT; CloudKind.WEBDAV -> "" } }
    fun ready(k: CloudKind) = key(k).isNotEmpty() && (k != CloudKind.GDRIVE || googleSecret.isNotEmpty())
}

// MARK: Red

object Net {
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", "VideoVox/1.1 (Android)").build()) }.build()

    fun form(params: Map<String, String>) = FormBody.Builder().apply { params.forEach { (k, v) -> add(k, v) } }.build()

    fun bytes(r: Request): ByteArray = client.newCall(r).execute().use { resp ->
        if (!resp.isSuccessful && resp.code != 207) throw CloudError.http(resp.code)
        resp.body?.bytes() ?: ByteArray(0)
    }

    fun json(r: Request): JSONObject = try { JSONObject(String(bytes(r))) } catch (e: CloudError) { throw e } catch (_: Exception) { throw CloudError.parse() }
}

/** Texto o null si falta, viene vacío o es null. */
fun JSONObject.optStr(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }

private fun parseIso(s: String?): Long = try { if (s.isNullOrEmpty()) 0 else Instant.parse(s).toEpochMilli() } catch (_: Exception) { 0 }
private fun parseRfc1123(s: String?): Long = try { if (s.isNullOrEmpty()) 0 else ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() } catch (_: Exception) { 0 }
private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
private fun JSONObject.list(k: String) = optJSONArray(k)?.let { a -> List(a.length()) { a.optJSONObject(it) }.filterNotNull() } ?: emptyList()

// MARK: Inicio de sesión (OAuth con PKCE, sin secretos dentro de la app)

object CloudAuth {
    private class Pending(val kind: CloudKind, val verifier: String, val redirect: String, val cb: (CloudSecret?, String?) -> Unit)
    private var pending: Pending? = null
    private val work = Executors.newCachedThreadPool()

    private fun random(n: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val r = SecureRandom()
        return String(CharArray(n) { chars[r.nextInt(chars.length)] })
    }
    private fun challenge(v: String) = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(v.toByteArray()), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    fun tokenUrl(k: CloudKind) = when (k) {
        CloudKind.DROPBOX -> "https://api.dropboxapi.com/oauth2/token"
        CloudKind.GDRIVE -> "https://oauth2.googleapis.com/token"
        else -> "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
    }

    /** Abre la página del servicio para que el usuario dé permiso. `cb` recibe los permisos o un mensaje de error (null = cancelado). */
    fun signIn(act: MainActivity, k: CloudKind, cb: (CloudSecret?, String?) -> Unit) {
        val verifier = random(64)
        if (k == CloudKind.GDRIVE) {
            // Google ya no deja a las apps de Android usar direcciones propias: recibimos la respuesta en el propio teléfono.
            val server = try { ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) } catch (e: Exception) { cb(null, "No se pudo preparar el inicio de sesión."); return }
            val redirect = "http://127.0.0.1:${server.localPort}"
            pending = Pending(k, verifier, redirect, cb)
            work.execute { listenLoopback(server) }
            open(act, k, redirect, verifier)
        } else {
            val redirect = if (k == CloudKind.DROPBOX) "videovox://dropbox" else "videovox://onedrive"
            pending = Pending(k, verifier, redirect, cb)
            open(act, k, redirect, verifier)
        }
    }

    private fun open(act: MainActivity, k: CloudKind, redirect: String, verifier: String) {
        val q = linkedMapOf("client_id" to CloudKeys.key(k), "response_type" to "code", "redirect_uri" to redirect,
            "code_challenge" to challenge(verifier), "code_challenge_method" to "S256")
        val base = when (k) {
            CloudKind.DROPBOX -> { q["token_access_type"] = "offline"; "https://www.dropbox.com/oauth2/authorize" }
            CloudKind.GDRIVE -> { q["scope"] = "https://www.googleapis.com/auth/drive.readonly"; q["access_type"] = "offline"; q["prompt"] = "consent"; "https://accounts.google.com/o/oauth2/v2/auth" }
            else -> { q["scope"] = "Files.Read User.Read offline_access"; "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize" }
        }
        val url = base + "?" + q.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
        try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { pending = null; act.toast("No hay navegador para iniciar sesión.") }
    }

    /** Respuesta de Dropbox u OneDrive (videovox://…). Devuelve true si era para nosotros. */
    fun handleRedirect(uri: Uri): Boolean {
        val p = pending ?: return false
        if (uri.scheme != "videovox" || p.kind == CloudKind.GDRIVE) return false
        val code = uri.getQueryParameter("code")
        if (code == null) {
            pending = null
            val msg = uri.getQueryParameter("error_description") ?: uri.getQueryParameter("error")
            p.cb(null, msg)
            return true
        }
        work.execute { exchange(p, code) }
        return true
    }

    private fun listenLoopback(server: ServerSocket) {
        try {
            server.soTimeout = 5 * 60_000
            server.accept().use { s ->
                val line = s.getInputStream().bufferedReader().readLine() ?: ""
                val query = line.substringAfter("?", "").substringBefore(" ")
                val params = query.split("&").mapNotNull { kv -> kv.split("=", limit = 2).takeIf { it.size == 2 }?.let { URLDecoder.decode(it[0], "UTF-8") to URLDecoder.decode(it[1], "UTF-8") } }.toMap()
                val html = "<html><head><meta name='viewport' content='width=device-width'><meta charset='utf-8'></head><body style='font-family:sans-serif;background:#0B0B0D;color:#fff;text-align:center;padding:40px'>" +
                    "<h2>Listo</h2><p>Ya puedes volver a VideoVox.</p><p><a style='color:#FF7A59;font-size:20px' href='videovox://google'>Volver a VideoVox</a></p></body></html>"
                val body = html.toByteArray()
                s.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                }
                val p = pending ?: return
                val code = params["code"]
                if (code == null) { pending = null; onMain { p.cb(null, params["error_description"] ?: params["error"]) }; return }
                exchange(p, code)
            }
        } catch (_: Exception) {
            pending?.let { p -> if (p.kind == CloudKind.GDRIVE) { pending = null; onMain { p.cb(null, null) } } }
        } finally { try { server.close() } catch (_: Exception) {} }
    }

    private fun exchange(p: Pending, code: String) {
        pending = null
        val params = mutableMapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to p.redirect,
            "client_id" to CloudKeys.key(p.kind), "code_verifier" to p.verifier)
        if (p.kind == CloudKind.ONEDRIVE) params["scope"] = "Files.Read User.Read offline_access"
        if (p.kind == CloudKind.GDRIVE && CloudKeys.googleSecret.isNotEmpty()) params["client_secret"] = CloudKeys.googleSecret
        try {
            val o = Net.json(Request.Builder().url(tokenUrl(p.kind)).post(Net.form(params)).build())
            val access = o.optStr("access_token") ?: throw CloudError.parse()
            val exp = o.optLong("expires_in", 3600)
            val s = CloudSecret(access, o.optStr("refresh_token"), System.currentTimeMillis() + (exp - 60) * 1000)
            onMain { p.cb(s, null) }
        } catch (e: Exception) { onMain { p.cb(null, e.message ?: "Error") } }
    }
}

// MARK: Cliente de cada servicio (llamadas bloqueantes: usar fuera del hilo principal)

class CloudClient(val account: CloudAccount) {
    private var secret = CloudStore.secret(account.id) ?: CloudSecret()

    /** Permiso de acceso vigente (lo renueva si venció). */
    @Synchronized fun token(): String {
        if (account.kind == CloudKind.WEBDAV) return ""
        val s = secret
        s.access?.let { if (s.expiry > System.currentTimeMillis()) return it }
        val refresh = s.refresh ?: throw CloudError.auth()
        val params = mutableMapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to CloudKeys.key(account.kind))
        if (account.kind == CloudKind.ONEDRIVE) params["scope"] = "Files.Read User.Read offline_access"
        if (account.kind == CloudKind.GDRIVE && CloudKeys.googleSecret.isNotEmpty()) params["client_secret"] = CloudKeys.googleSecret
        val o = try { Net.json(Request.Builder().url(CloudAuth.tokenUrl(account.kind)).post(Net.form(params)).build()) }
                catch (e: CloudError) { if (e.code == 400 || e.code == 401) throw CloudError.auth() else throw e }
        val access = o.optStr("access_token") ?: throw CloudError.auth()
        s.access = access
        s.expiry = System.currentTimeMillis() + (o.optLong("expires_in", 3600) - 60) * 1000
        o.optStr("refresh_token")?.let { s.refresh = it }
        CloudStore.saveSecret(s, account.id)
        return access
    }

    private fun authorized(b: Request.Builder): Request {
        if (account.kind == CloudKind.WEBDAV) {
            val raw = "${account.user ?: ""}:${secret.password ?: ""}"
            b.header("Authorization", "Basic " + Base64.encodeToString(raw.toByteArray(), Base64.NO_WRAP))
        } else b.header("Authorization", "Bearer " + token())
        return b.build()
    }

    private fun json(b: Request.Builder) = Net.json(authorized(b))
    private fun jsonBody(o: JSONObject) = o.toString().toRequestBody("application/json".toMediaType())

    /** Nombre de la cuenta (correo) para mostrarlo. */
    fun whoAmI(): String? = try {
        when (account.kind) {
            CloudKind.DROPBOX -> json(Request.Builder().url("https://api.dropboxapi.com/2/users/get_current_account").post("null".toRequestBody("application/json".toMediaType()))).optStr("email")
            CloudKind.GDRIVE -> json(Request.Builder().url("https://www.googleapis.com/drive/v3/about?fields=user")).optJSONObject("user")?.optStr("emailAddress")
            CloudKind.ONEDRIVE -> json(Request.Builder().url("https://graph.microsoft.com/v1.0/me")).let { it.optStr("userPrincipalName") ?: it.optStr("mail") }
            CloudKind.WEBDAV -> account.user
        }
    } catch (_: Exception) { null }

    /** Contenido de una carpeta. `folder` vacío = raíz. */
    fun list(folder: String, parentPath: String = ""): List<CloudEntry> = when (account.kind) {
        CloudKind.DROPBOX -> dropboxList(folder, false)
        CloudKind.GDRIVE -> driveList(folder.ifEmpty { "root" }, parentPath)
        CloudKind.ONEDRIVE -> {
            val base = if (folder.isEmpty()) "https://graph.microsoft.com/v1.0/me/drive/root/children" else "https://graph.microsoft.com/v1.0/me/drive/items/$folder/children"
            oneDriveList("$base?\$top=500&\$select=id,name,size,file,folder,lastModifiedDateTime", parentPath)
        }
        CloudKind.WEBDAV -> webdavList(folder)
    }

    // Dropbox
    fun dropboxList(path: String, recursive: Boolean): List<CloudEntry> {
        val out = mutableListOf<CloudEntry>()
        var o = json(Request.Builder().url("https://api.dropboxapi.com/2/files/list_folder")
            .post(jsonBody(JSONObject().put("path", path).put("recursive", recursive).put("limit", 2000))))
        while (true) {
            for (e in o.list("entries")) {
                val tag = e.optString(".tag")
                if (tag != "file" && tag != "folder") continue
                val name = e.optStr("name") ?: continue
                val display = e.optStr("path_display") ?: name
                var rel = display
                if (path.isNotEmpty() && display.lowercase().startsWith(path.lowercase())) rel = display.substring(path.length)
                rel = rel.removePrefix("/")
                out.add(CloudEntry(if (tag == "folder") display else (e.optStr("id") ?: display), name, tag == "folder", e.optLong("size"), parseIso(e.optStr("server_modified")), rel))
            }
            if (!o.optBoolean("has_more")) break
            val cursor = o.optStr("cursor") ?: break
            o = json(Request.Builder().url("https://api.dropboxapi.com/2/files/list_folder/continue").post(jsonBody(JSONObject().put("cursor", cursor))))
        }
        return out
    }

    // Google Drive
    private fun driveList(id: String, parentPath: String): List<CloudEntry> {
        val out = mutableListOf<CloudEntry>()
        var page: String? = null
        do {
            var url = "https://www.googleapis.com/drive/v3/files?q=" + enc("'$id' in parents and trashed=false") +
                "&fields=" + enc("nextPageToken,files(id,name,mimeType,size,modifiedTime)") + "&pageSize=1000"
            page?.let { url += "&pageToken=" + enc(it) }
            val o = json(Request.Builder().url(url))
            for (f in o.list("files")) {
                val fid = f.optStr("id") ?: continue; val name = f.optStr("name") ?: continue
                out.add(CloudEntry(fid, name, f.optString("mimeType") == "application/vnd.google-apps.folder", f.optString("size").toLongOrNull() ?: 0,
                    parseIso(f.optStr("modifiedTime")), if (parentPath.isEmpty()) name else "$parentPath/$name"))
            }
            page = o.optStr("nextPageToken")
        } while (page != null)
        return out
    }

    // OneDrive
    private fun oneDriveList(start: String, parentPath: String): List<CloudEntry> {
        val out = mutableListOf<CloudEntry>()
        var url: String? = start
        while (url != null) {
            val o = json(Request.Builder().url(url))
            for (f in o.list("value")) {
                val fid = f.optStr("id") ?: continue; val name = f.optStr("name") ?: continue
                out.add(CloudEntry(fid, name, f.has("folder"), f.optLong("size"), parseIso(f.optStr("lastModifiedDateTime")), if (parentPath.isEmpty()) name else "$parentPath/$name"))
            }
            url = o.optStr("@odata.nextLink")
        }
        return out
    }

    // WebDAV
    private val webdavBase get() = account.serverUrl?.let { Uri.parse(it) }
    private fun webdavUrl(path: String): String? {
        val base = account.serverUrl ?: return null
        if (path.startsWith("http")) return path
        if (path.startsWith("/")) { val b = Uri.parse(base); return "${b.scheme}://${b.encodedAuthority}$path" }
        return base
    }

    private fun webdavList(folder: String): List<CloudEntry> {
        val url = webdavUrl(folder) ?: throw CloudError("Dirección inválida.")
        val body = "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"
        val req = authorized(Request.Builder().url(url).method("PROPFIND", body.toRequestBody("application/xml".toMediaType())).header("Depth", "1"))
        val items = WebDAVParser.parse(Net.bytes(req))
        val selfPath = Uri.decode(Uri.parse(url).path ?: "").trim('/')
        val base = Uri.decode(webdavBase?.path ?: "")
        return items.mapNotNull { i ->
            val p = if (i.href.startsWith("http")) (Uri.parse(i.href).encodedPath ?: i.href) else i.href
            val decoded = Uri.decode(p)
            if (decoded.trim('/') == selfPath) return@mapNotNull null
            val name = decoded.trimEnd('/').substringAfterLast('/')
            var rel = decoded
            if (base.isNotEmpty() && rel.startsWith(base)) rel = rel.substring(base.length)
            CloudEntry(p, name, i.collection, i.size, i.modified, rel.trim('/'))
        }
    }

    /** Dirección para ver el video sin descargarlo (llamada bloqueante). */
    fun streamSource(f: CloudFile): StreamSource = when (account.kind) {
        CloudKind.DROPBOX -> StreamSource(json(Request.Builder().url("https://api.dropboxapi.com/2/files/get_temporary_link")
            .post(jsonBody(JSONObject().put("path", f.fileId)))).optStr("link") ?: throw CloudError.parse())
        CloudKind.GDRIVE -> StreamSource("https://www.googleapis.com/drive/v3/files/${f.fileId}?alt=media", mapOf("Authorization" to "Bearer " + token()))
        CloudKind.ONEDRIVE -> StreamSource(json(Request.Builder().url("https://graph.microsoft.com/v1.0/me/drive/items/${f.fileId}?select=id,@microsoft.graph.downloadUrl"))
            .optStr("@microsoft.graph.downloadUrl") ?: throw CloudError.parse())
        CloudKind.WEBDAV -> StreamSource(webdavUrl(f.fileId) ?: throw CloudError("Dirección inválida."),
            mapOf("Authorization" to "Basic " + Base64.encodeToString("${account.user ?: ""}:${secret.password ?: ""}".toByteArray(), Base64.NO_WRAP)))
    }

    /** Baja el video completo a `dest`. `progress` recibe 0…1; si devuelve false se cancela. */
    fun download(f: CloudFile, dest: File, progress: (Double) -> Boolean): Boolean = try {
        val src = streamSource(f)
        val req = Request.Builder().url(src.url).apply { src.headers.forEach { (k, v) -> header(k, v) } }.build()
        Net.client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build().newCall(req).execute().use { resp ->
            val body = resp.body
            if (!resp.isSuccessful || body == null) false
            else {
                val total = body.contentLength().takeIf { it > 0 } ?: f.size
                var done = 0L; var go = true
                body.byteStream().use { i -> dest.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16)
                    while (go) {
                        val n = i.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        go = progress(if (total > 0) (done.toDouble() / total).coerceAtMost(1.0) else 0.0)
                    }
                } }
                if (!go) dest.delete()
                go
            }
        }
    } catch (_: Exception) { dest.delete(); false }
}

/** Lectura mínima de la respuesta PROPFIND de WebDAV. */
object WebDAVParser {
    class Item { var href = ""; var collection = false; var size = 0L; var modified = 0L }

    fun parse(d: ByteArray): List<Item> {
        val out = mutableListOf<Item>()
        val f = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val p = f.newPullParser()
        p.setInput(d.inputStream(), null)
        var cur: Item? = null
        var text = StringBuilder()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> { text = StringBuilder(); when (p.name) { "response" -> cur = Item(); "collection" -> cur?.collection = true } }
                XmlPullParser.TEXT -> text.append(p.text)
                XmlPullParser.END_TAG -> {
                    val t = text.toString().trim()
                    when (p.name) {
                        "href" -> cur?.href = t
                        "getcontentlength" -> cur?.size = t.toLongOrNull() ?: 0
                        "getlastmodified" -> cur?.modified = parseRfc1123(t)
                        "response" -> { cur?.let { out.add(it) }; cur = null }
                    }
                    text = StringBuilder()
                }
            }
            ev = p.next()
        }
        return out
    }
}

// MARK: Almacén: cuentas, lista de videos y descargas sin conexión

/** Cifra las contraseñas y permisos de la nube con una llave que vive en el chip seguro del equipo (Android Keystore). */
private object Vault {
    private const val ALIAS = "videovox.cloud"
    private const val MARK = "v1:"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun isSealed(s: String) = s.startsWith(MARK)

    @Synchronized fun seal(text: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
        return MARK + b64(c.iv) + ":" + b64(c.doFinal(text.toByteArray()))
    }

    @Synchronized fun open(s: String): String {
        val (iv, data) = s.removePrefix(MARK).split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        return String(c.doFinal(data))
    }
}

object CloudStore {
    val videoExtensions = setOf("mp4", "m4v", "mov", "3gp", "mkv", "webm")

    lateinit var prefs: android.content.SharedPreferences
    private lateinit var secrets: android.content.SharedPreferences
    private lateinit var dir: File
    private lateinit var offlineDir: File

    var accounts: List<CloudAccount> = emptyList(); private set
    private val index = HashMap<String, List<CloudFile>>()
    private val lock = Any()
    private val net = Executors.newFixedThreadPool(3)
    private val statusById = HashMap<String, String>()
    private val syncingIds = HashSet<String>()
    /** Descargas en curso: id del video → avance 0…1. */
    private val downloading = HashMap<String, Double>()
    private val cancelled = HashSet<String>()
    private var lastPost = 0L

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("cloud", Context.MODE_PRIVATE)
        secrets = ctx.getSharedPreferences("cloud_secrets", Context.MODE_PRIVATE)
        dir = File(ctx.filesDir, "Cloud").also { it.mkdirs() }
        offlineDir = File(ctx.filesDir, "CloudOffline").also { it.mkdirs() }
        // Lo que quedó a medias de una descarga anterior no sirve.
        offlineDir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        try { val a = JSONArray(File(dir, "accounts.json").readText()); accounts = List(a.length()) { CloudAccount.from(a.getJSONObject(it)) } } catch (_: Exception) {}
        for (a in accounts) try {
            val arr = JSONArray(indexFile(a.id).readText())
            index[a.id] = List(arr.length()) { CloudFile.from(arr.getJSONObject(it)) }
        } catch (_: Exception) {}
    }

    private fun post() = Events.post(Events.CLOUD)
    private fun indexFile(id: String) = File(dir, "index-$id.json")

    // Cuentas
    fun secret(id: String): CloudSecret? {
        val raw = secrets.getString("acc.$id", null) ?: return null
        // Si la llave ya no existe (copia restaurada en otro teléfono) se pide iniciar sesión de nuevo.
        return try { CloudSecret.from(JSONObject(Vault.open(raw))) } catch (_: Exception) { null }
    }
    fun saveSecret(s: CloudSecret?, id: String) {
        val v = try { s?.let { Vault.seal(it.json().toString()) } } catch (_: Exception) { return }
        secrets.edit().apply { if (v == null) remove("acc.$id") else putString("acc.$id", v) }.apply()
    }

    private fun saveAccounts() {
        val arr = JSONArray(); synchronized(lock) { accounts.forEach { arr.put(it.json()) } }
        try { File(dir, "accounts.json").writeText(arr.toString()) } catch (_: Exception) {}
        post()
    }

    fun add(a: CloudAccount, s: CloudSecret) { saveSecret(s, a.id); synchronized(lock) { accounts = accounts + a }; saveAccounts() }
    fun update(a: CloudAccount) { synchronized(lock) { accounts = accounts.map { if (it.id == a.id) a else it } }; saveAccounts() }
    fun account(id: String) = synchronized(lock) { accounts.firstOrNull { it.id == id } }

    fun remove(id: String) {
        val files = synchronized(lock) { accounts = accounts.filter { it.id != id }; index.remove(id) ?: emptyList() }
        files.forEach { removeOffline(it) }
        indexFile(id).delete()
        saveSecret(null, id)
        saveAccounts()
        VideoLibrary.reload()
    }

    fun allFiles(): List<CloudFile> = synchronized(lock) { index.values.flatten() }
    fun status(id: String) = synchronized(lock) { statusById[id] }
    fun isSyncing(id: String) = synchronized(lock) { id in syncingIds }

    // Sin conexión
    private fun fileName(f: CloudFile): String {
        val safe = f.videoId.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("")
        return safe.takeLast(120) + "." + f.ext.ifEmpty { "mp4" }
    }
    fun localFile(f: CloudFile): File? = File(offlineDir, fileName(f)).takeIf { it.exists() }
    fun progress(f: CloudFile): Double? = synchronized(lock) { downloading[f.videoId] }
    fun downloadCount() = synchronized(lock) { downloading.size }
    fun cancelDownload(f: CloudFile) { synchronized(lock) { if (f.videoId in downloading) cancelled.add(f.videoId) } }
    fun removeOffline(f: CloudFile) { cancelDownload(f); File(offlineDir, fileName(f)).delete(); post() }
    fun removeAllOffline() { allFiles().forEach { cancelDownload(it) }; offlineDir.listFiles()?.filter { !it.name.endsWith(".part") }?.forEach { it.delete() }; post() }
    fun offlineUsage(): Pair<Long, Int> { val l = offlineDir.listFiles()?.filter { !it.name.endsWith(".part") } ?: emptyList(); return l.sumOf { it.length() } to l.size }

    /** Baja el video completo para verlo sin internet. `cb` llega en el hilo principal (false si falló o se canceló). */
    fun download(f: CloudFile, cb: (Boolean) -> Unit = {}) {
        if (localFile(f) != null) { cb(true); return }
        val acc = account(f.account) ?: run { cb(false); return }
        val key = f.videoId
        synchronized(lock) { if (key in downloading) return; downloading[key] = 0.0; cancelled.remove(key) }
        post()
        net.execute {
            val tmp = File(offlineDir, fileName(f) + ".part")
            val ok = CloudClient(acc).download(f, tmp) { p ->
                val stop = synchronized(lock) { downloading[key] = p; key in cancelled }
                val now = System.currentTimeMillis()
                if (now - lastPost > 700) { lastPost = now; post() }
                !stop
            } && tmp.renameTo(File(offlineDir, fileName(f)))
            if (!ok) tmp.delete()
            synchronized(lock) { downloading.remove(key); cancelled.remove(key) }
            post()
            onMain { cb(ok) }
        }
    }

    // Sincronización
    private fun setStatus(id: String, s: String?) { synchronized(lock) { if (s == null) statusById.remove(id) else statusById[id] = s }; post() }

    fun autoSync() { for (a in accounts) if (System.currentTimeMillis() - a.lastSync > 12 * 3600_000L && a.rootName.isNotEmpty()) sync(a.id) }

    fun sync(id: String) {
        val acc = account(id) ?: return
        synchronized(lock) { if (!syncingIds.add(id)) return }
        setStatus(id, "Leyendo carpetas…")
        net.execute {
            val res = try { Result.success(collect(CloudClient(acc), acc)) } catch (e: Exception) { Result.failure(e) }
            synchronized(lock) { syncingIds.remove(id) }
            val entries = res.getOrElse { setStatus(id, "No se pudo sincronizar: " + (it.message ?: "error")); return@execute }
            val a = account(id) ?: return@execute   // la quitaron mientras se leía
            val list = entries.filter { !it.isFolder && it.name.substringAfterLast('.', "").lowercase() in videoExtensions }
                .map { CloudFile(id, it.id, it.path, it.name, it.size, it.modified) }
            synchronized(lock) { index[id] = list }
            val arr = JSONArray(); list.forEach { arr.put(it.json()) }
            try { indexFile(id).writeText(arr.toString()) } catch (_: Exception) {}
            a.lastSync = System.currentTimeMillis(); a.count = list.size; update(a)
            setStatus(id, null)
            onMain { VideoLibrary.reload() }
        }
    }

    private fun collect(client: CloudClient, acc: CloudAccount): List<CloudEntry> {
        // Dropbox entrega todo el árbol en una sola consulta.
        if (acc.kind == CloudKind.DROPBOX) return client.dropboxList(acc.rootId, true)
        val all = mutableListOf<CloudEntry>()
        val pending = mutableListOf(acc.rootId to "")
        var folders = 0
        while (pending.isNotEmpty()) {
            val (folder, path) = pending.removeAt(0)
            for (i in client.list(folder, path)) if (i.isFolder) pending.add(i.id to i.path) else all.add(i)
            folders++
            setStatus(acc.id, "Leyendo carpetas… $folders · ${all.size} archivos")
        }
        return all
    }
}
