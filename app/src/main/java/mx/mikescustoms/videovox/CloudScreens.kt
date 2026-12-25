package mx.mikescustoms.videovox

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Nube: cuentas, espacio y carpetas. */
class CloudScreen(act: MainActivity) : ColumnScreen(act) {
    private val openKeys = HashSet<CloudKind>()
    private var editing = false

    override fun build(): View = super.build().also { v -> v.listen(Events.CLOUD) { if (!editing) rebuild() } }

    private fun txt(s: String, size: Float, color: Int, semibold: Boolean = false, lines: Int = 0): TextView =
        (if (semibold) ctx.semibold(size, lines) else ctx.label(size, lines = lines)).apply { text = s; setTextColor(color) }

    private fun box(content: View) = column.add(GlassLayout(ctx).apply { content.setPadding(14.dp, 12.dp, 14.dp, 12.dp); addView(content) }, top = 14.dp)

    override fun rebuild() {
        val th = Theme.current
        column.removeAllViews()
        title("Nube")
        column.add(txt("Conecta una carpeta con videos. Aparecen en tu biblioteca y se ven directo, sin descargarlos. Si quieres verlos sin internet, márcalos «Dejar sin conexión».", 13f, th.fg2), top = 14.dp)

        if (CloudStore.accounts.isNotEmpty()) {
            section("Cuentas conectadas")
            CloudStore.accounts.forEach { box(accountCard(it)) }
        }

        section("Agregar cuenta")
        pillGrid(CloudKind.values().map { k -> PillButton(ctx, k.title, 40).apply { onTap { connect(k) } } }, 2)
        note("WebDAV sirve para Nextcloud, ownCloud, discos en red (Synology, QNAP…), Box y otros: solo pide dirección, usuario y contraseña.")

        // Solo aparece si el servicio elegido todavía no trae su clave.
        val keys = CloudKind.values().filter { it.usesOAuth && (it in openKeys || CloudKeys.isCustom(it)) }
        if (keys.isNotEmpty()) {
            section("Clave del servicio")
            keys.forEach { box(keySteps(it)) }
        }

        section("Espacio en el equipo")
        box(spaceCard())
    }

    private fun keySteps(k: CloudKind): View = when (k) {
        CloudKind.DROPBOX -> keyCard(k, listOf(
            "Entra a dropbox.com/developers/apps › «Create app».",
            "Elige «Scoped access» y «Full Dropbox»; ponle cualquier nombre.",
            "Pestaña «Permissions»: marca files.metadata.read y files.content.read › «Submit».",
            "Pestaña «Settings», en «Redirect URIs» agrega:  videovox://dropbox",
            "Copia la «App key» y pégala aquí."
        ), "https://www.dropbox.com/developers/apps", "App key")
        CloudKind.GDRIVE -> keyCard(k, listOf(
            "Entra a console.cloud.google.com y crea un proyecto (o usa el del iPhone).",
            "Busca «Google Drive API» y dale «Habilitar».",
            "En «Google Auth Platform»: tipo «Externo», tu nombre y correo; en «Público» agrégate como usuario de prueba.",
            "En «Clientes» › «Crear cliente» › tipo «App de escritorio» (en Android, Google pide este tipo).",
            "Copia el «ID de cliente» y el «Secreto del cliente» y pégalos aquí.",
            "Importante: en «Público» toca «Publicar app». Si se queda «en prueba», Google te pide volver a entrar cada 7 días. Al iniciar sesión saldrá «app no verificada»: toca «Avanzado › Ir a VideoVox»; es normal para apps personales."
        ), "https://console.cloud.google.com/apis/library/drive.googleapis.com", "Client ID (…apps.googleusercontent.com)")
        CloudKind.ONEDRIVE -> keyCard(k, listOf(
            "Entra a portal.azure.com › «Registros de aplicaciones» › «Nuevo registro».",
            "Tipo de cuenta: «Solo cuentas personales de Microsoft».",
            "URI de redirección: plataforma «Cliente público/nativo (móvil y escritorio)» con  videovox://onedrive",
            "«Registrar» y copia el «Id. de aplicación (cliente)»; pégalo aquí."
        ), "https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade", "Application (client) ID")
        CloudKind.WEBDAV -> View(ctx)
    }

    private fun accountCard(a: CloudAccount): View {
        val th = Theme.current
        val v = ctx.vstack(3.dp)
        v.add(txt(a.kind.title, 16f, th.fg, true, 1))
        v.add(txt(a.label, 12f, th.fg2, lines = 1))
        v.add(txt(if (a.rootName.isEmpty()) "Carpeta: aún no eliges (toca «Carpeta»)" else "Carpeta: ${a.rootName}", 13f, th.fg))
        var info = "${a.count} videos"
        if (a.lastSync > 0) info += " · revisada " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale("es", "MX")).format(Date(a.lastSync))
        v.add(txt(info, 12f, th.fg3))
        CloudStore.status(a.id)?.let { v.add(txt(it, 12f, th.accentText, true)) }
        val sync = PillButton(ctx, if (CloudStore.isSyncing(a.id)) "Revisando…" else "Sincronizar", 34).apply {
            isOn = true
            onTap { if (a.rootName.isEmpty()) pickFolder(a) else CloudStore.sync(a.id) }
        }
        val row = ctx.hstack(8.dp)
        row.add(sync, 0, 34.dp, 1f)
        row.add(PillButton(ctx, "Carpeta", 34).apply { onTap { pickFolder(a) } }, 0, 34.dp, 1f)
        row.add(PillButton(ctx, "Quitar", 34).apply { onTap {
            ctx.confirm("Quitar ${a.kind.title}", "Sus videos salen de tu biblioteca y se borran las descargas. En tu nube no se toca nada.", "Quitar") { CloudStore.remove(a.id) }
        } }, 0, 34.dp, 1f)
        v.add(row, top = 8.dp)
        return v
    }

    private fun spaceCard(): View {
        val th = Theme.current
        val (bytes, count) = CloudStore.offlineUsage()
        val v = ctx.vstack(4.dp)
        v.add(txt("Sin conexión: $count videos · ${Formatter.formatShortFileSize(ctx, bytes)}", 15f, th.fg, true))
        v.add(txt("Lo que ves directo de la nube no ocupa espacio. Las descargas avanzan mientras VideoVox está abierto.", 12f, th.fg2))
        val n = CloudStore.downloadCount()
        if (n > 0) v.add(txt("Descargando $n video${if (n == 1) "" else "s"}…", 12f, th.accentText, true))
        if (count > 0) v.add(PillButton(ctx, "Borrar todo lo sin conexión", 36).apply { onTap {
            ctx.confirm("¿Borrar las descargas?", "Los videos siguen en tu nube; solo se libera espacio en el equipo.", "Borrar") { CloudStore.removeAllOffline(); act.toast("Espacio liberado.") }
        } }, MATCH, 36.dp, top = 8.dp)
        return v
    }

    private fun field(value: String, hint: String, save: (String) -> Unit): EditText {
        val th = Theme.current
        return EditText(act).apply {
            setText(value); this.hint = hint; setSingleLine(); textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(th.fg); setHintTextColor(th.fg3); background = roundRect(th.glass2, 9f.dp, th.line, 1); setPadding(10.dp, 0, 10.dp, 0)
            setOnFocusChangeListener { _, f -> editing = f }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { save(s.toString()) }
            })
        }
    }

    private fun keyCard(k: CloudKind, steps: List<String>, link: String, hint: String): View {
        val th = Theme.current
        val has = CloudKeys.ready(k)
        val v = act.vstack(8.dp)
        val head = act.hstack()
        head.add(txt("${k.title}  ${if (has) "✓ clave lista" else "· falta clave"}", 15f, th.fg, true, 1), 0, WRAP, 1f)
        head.add(txt(if (k in openKeys) "▾" else "▸", 15f, th.fg3, lines = 1), WRAP, WRAP)
        head.setPadding(0, 4.dp, 0, 4.dp)
        head.setOnClickListener { if (!openKeys.remove(k)) openKeys.add(k); editing = false; rebuild() }
        v.add(head)
        if (k in openKeys || !has) {
            steps.forEachIndexed { i, s -> v.add(txt("${i + 1}. $s", 12f, th.fg2)) }
            v.add(field(CloudKeys.custom(k), hint) { t -> when (k) { CloudKind.DROPBOX -> CloudKeys.dropbox = t; CloudKind.GDRIVE -> CloudKeys.google = t; CloudKind.ONEDRIVE -> CloudKeys.microsoft = t; else -> {} } }, MATCH, 38.dp)
            if (k == CloudKind.GDRIVE) v.add(field(CloudKeys.googleSecret, "Secreto del cliente") { CloudKeys.googleSecret = it }, MATCH, 38.dp)
            v.add(txt("Abrir la página ›", 13f, th.accentText, true, 1).apply {
                setPadding(0, 4.dp, 0, 4.dp)
                setOnClickListener { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
            })
        }
        return v
    }

    // MARK: Conectar

    private fun connect(k: CloudKind) {
        if (k == CloudKind.WEBDAV) { connectWebDAV(); return }
        if (!CloudKeys.ready(k)) {
            openKeys.add(k); editing = false; rebuild()
            act.toast("${k.title} pide registrar la app una vez. Los pasos están abajo.")
            return
        }
        CloudAuth.signIn(act, k) { secret, error ->
            if (secret == null) { if (error != null) act.toast("No se pudo conectar: $error"); return@signIn }
            val acc = CloudAccount(UUID.randomUUID().toString(), k, k.title)
            CloudStore.add(acc, secret)
            background { CloudClient(acc).whoAmI()?.let { name -> onMain { CloudStore.account(acc.id)?.let { it.label = name; CloudStore.update(it) } } } }
            pickFolder(acc)
        }
    }

    private fun connectWebDAV() {
        val th = Theme.current
        val box = act.vstack(8.dp).apply { setPadding(20.dp, 8.dp, 20.dp, 0) }
        fun f(hint: String, type: Int) = EditText(act).apply { this.hint = hint; setSingleLine(); inputType = type; textSize = 15f }
        val url = f("https://servidor/remote.php/dav/files/usuario/", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val user = f("Usuario", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val pass = f("Contraseña", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        box.add(url); box.add(user); box.add(pass)
        android.app.AlertDialog.Builder(act, if (th.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle("WebDAV")
            .setMessage("Dirección del servidor (en Nextcloud: Ajustes de Archivos › WebDAV), tu usuario y contraseña. En Nextcloud usa una «contraseña de aplicación».")
            .setView(box)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Conectar") { _, _ ->
                var u = url.text.toString().trim()
                if (u.isNotEmpty() && !u.startsWith("http")) u = "https://$u"
                if (!u.endsWith("/")) u += "/"
                val host = Uri.parse(u).host
                if (u.length < 10 || host == null) { act.toast("Esa dirección no es válida."); return@setPositiveButton }
                if (u.startsWith("http://")) act.toast("Esta dirección no va cifrada: úsala solo en tu red de casa.")
                val name = user.text.toString()
                val acc = CloudAccount(UUID.randomUUID().toString(), CloudKind.WEBDAV, "$name · $host", serverUrl = u, user = name)
                CloudStore.add(acc, CloudSecret(password = pass.text.toString()))
                background {
                    val err = try { CloudClient(acc).list(""); null } catch (e: Exception) { e.message ?: "error" }
                    onMain {
                        if (err == null) pickFolder(acc)
                        else { CloudStore.remove(acc.id); act.toast("No se pudo entrar: $err") }
                    }
                }
            }.show()
    }

    private fun pickFolder(a: CloudAccount) {
        push(CloudFolderScreen(act, a, "", "", a.kind.title) { id, name ->
            val acc = CloudStore.account(a.id) ?: return@CloudFolderScreen
            acc.rootId = id; acc.rootName = name
            CloudStore.update(acc)
            nav.popToRoot()
            CloudStore.sync(acc.id)
            act.toast("Leyendo la carpeta «$name». Los videos van apareciendo en tu biblioteca.")
        })
    }
}

/** Elegir la carpeta de videos de una cuenta. */
class CloudFolderScreen(act: MainActivity, private val account: CloudAccount, private val folderId: String, private val path: String,
                        private val name: String, private val onPick: (String, String) -> Unit) : ColumnScreen(act) {
    private var result: Result<List<CloudEntry>>? = null
    private var asked = false

    override fun rebuild() {
        val th = Theme.current
        column.removeAllViews()
        column.add(PillButton(ctx, "‹ Atrás", 36).apply { onTap { pop() } }, WRAP, 36.dp)
        column.add(ctx.label(26f, bold = true, lines = 2).apply { text = name; setTextColor(th.fg) }, top = 14.dp)
        note("Entra a la carpeta donde guardas tus videos y toca «Usar esta carpeta». También se leen las subcarpetas. Si se llaman Películas, Series, Conciertos o Podcasts, VideoVox los acomoda solo.")
        column.add(PillButton(ctx, "Usar esta carpeta", 42).apply { isOn = true; onTap { onPick(folderId, if (path.isEmpty()) "Toda la cuenta" else path) } }, MATCH, 42.dp, top = 14.dp)
        val r = result
        if (r == null) {
            note("Cargando…")
            if (!asked) { asked = true; background { val x = try { Result.success(CloudClient(account).list(folderId, path)) } catch (e: Exception) { Result.failure(e) }; onMain { result = x; rebuild() } } }
            return
        }
        val items = r.getOrElse { note("No se pudo abrir: " + (it.message ?: "error")); return }
        val folders = items.filter { it.isFolder }.sortedBy { it.name.lowercase() }
        val vids = items.count { !it.isFolder && it.name.substringAfterLast('.', "").lowercase() in CloudStore.videoExtensions }
        note("${folders.size} carpetas · $vids videos aquí mismo")
        if (folders.isNotEmpty()) card(ctx.vstack().apply {
            for (f in folders) add(menuRow(f.name, "Carpeta") {
                val child = if (account.kind == CloudKind.DROPBOX) f.id else if (path.isEmpty()) f.name else "$path/${f.name}"
                this@CloudFolderScreen.push(CloudFolderScreen(act, account, f.id, child, f.name, onPick))
            })
        })
    }
}
