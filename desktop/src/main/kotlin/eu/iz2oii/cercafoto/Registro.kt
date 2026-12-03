package eu.iz2oii.cercafoto

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

/** Registro locale degli errori (mai inviato): %LOCALAPPDATA%\\CercaFoto\\errori.txt */
object Registro {
    val file get() = File(Percorsi.base, "errori.txt")

    fun scrivi(cosa: String, t: Throwable? = null) = runCatching {
        if (file.length() > 512 * 1024) file.writeText("")
        val ora = SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(Date())
        file.appendText("[$ora] $cosa${t?.let { "\n" + it.stackTraceToString().lines().take(25).joinToString("\n") } ?: ""}\n\n")
    }

    fun installa() {
        val prima = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e -> scrivi("Errore non gestito (${th.name})", e); prima?.uncaughtException(th, e) }
    }
}
