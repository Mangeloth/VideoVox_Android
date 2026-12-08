package mx.mikescustoms.videovox

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Process
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

/** Si la app se cierra por un error, lo guarda y lo muestra la siguiente vez que se abre. */
object CrashCatcher {
    private fun file(ctx: Context) = File(ctx.filesDir, "ultimo_error.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                val info = "VideoVox Android · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                    "Hilo: ${thread.name}\n\n$sw"
                file(app).writeText(info)
            } catch (_: Throwable) {}
            if (previous != null) previous.uncaughtException(thread, e) else { Process.killProcess(Process.myPid()); exitProcess(10) }
        }
    }

    fun pending(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()

    fun show(act: Activity, text: String) {
        val d = act.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); setPadding(px(20), px(48), px(20), px(24)) }
        col.addView(TextView(act).apply { this.text = "VideoVox se cerró por un error"; textSize = 22f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD })
        col.addView(TextView(act).apply { this.text = "Toca «Copiar error» y pégamelo en el chat. Luego toca «Abrir VideoVox»."; textSize = 15f; setTextColor(0xFFBBBBBB.toInt()); setPadding(0, px(8), 0, px(12)) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START }
        row.addView(Button(act).apply { this.text = "Copiar error"; setOnClickListener {
            (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Error de VideoVox", text))
            this.text = "Copiado ✓"
        } })
        row.addView(Button(act).apply { this.text = "Abrir VideoVox"; setOnClickListener {
            file(act).delete()
            act.finish()
            act.startActivity(Intent(act, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            Process.killProcess(Process.myPid())
        } })
        col.addView(row)
        val sv = ScrollView(act)
        sv.addView(TextView(act).apply { this.text = text; textSize = 11f; setTextColor(0xFFFF9A6B.toInt()); typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(0, px(12), 0, 0) })
        col.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        act.setContentView(col)
    }
}
