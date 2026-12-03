package eu.iz2oii.cercafoto

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro locale degli errori (file nella memoria privata dell'app, mai inviato) e
 * interruttore anti-ciclo: se l'app si chiude due volte sullo stesso elemento, quello viene saltato.
 */
object Registro {
    private fun file(ctx: Context) = File(ctx.filesDir, "errori.txt")
    private fun pref(ctx: Context) = ctx.getSharedPreferences("salvaguardia", Context.MODE_PRIVATE)
    @Volatile private var installato = false

    fun scrivi(ctx: Context, cosa: String, t: Throwable? = null) { runCatching {
        val f = file(ctx)
        if (f.length() > 256 * 1024) f.writeText("")
        val ora = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ITALY).format(Date())
        f.appendText("[$ora] $cosa${t?.let { "\n" + it.stackTraceToString().lines().take(20).joinToString("\n") } ?: ""}\n\n")
    } }

    fun leggi(ctx: Context): String = runCatching { file(ctx).takeIf { it.exists() }?.readText() ?: "" }.getOrDefault("")
    fun cancella(ctx: Context) { runCatching { file(ctx).delete() }; pref(ctx).edit().clear().commit() }

    fun installa(ctx: Context) {
        if (installato) return
        installato = true
        val app = ctx.applicationContext
        val prima = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            val inCorso = pref(app).getString("in_corso", null)
            // se l'errore non viene dall'analisi (es. memoria finita nell'interfaccia) l'elemento in corso non ha colpa
            val dallAnalisi = e.stackTraceToString().contains("Indicizzatore")
            if (!dallAnalisi && inCorso != null) pref(app).edit().remove("in_corso").commit()
            scrivi(app, "Chiusura per errore (${th.name})" + (inCorso?.let { if (dallAnalisi) " durante $it" else " (non dall'analisi)" } ?: ""), e)
            prima?.uncaughtException(th, e)
        }
    }

    /** Segna l'elemento in lavorazione (scrittura sincrona: resta anche se il processo muore) */
    fun inizio(ctx: Context, chiave: String) { pref(ctx).edit().putString("in_corso", chiave).commit() }
    fun fine(ctx: Context) { pref(ctx).edit().remove("in_corso").apply() }

    /** All'avvio del lavoro: se è rimasto un elemento "in corso" l'app si è chiusa lì. Due volte = da saltare. */
    fun controllaAvvio(ctx: Context) {
        val p = pref(ctx)
        val k = p.getString("in_corso", null) ?: return
        val n = p.getInt("tentativi|$k", 0) + 1
        val e = p.edit().remove("in_corso").putInt("tentativi|$k", n)
        scrivi(ctx, "L'analisi si era interrotta durante $k (volta $n)")
        if (n >= 2) e.putStringSet("saltare", (p.getStringSet("saltare", emptySet())!! + k).toSet())
        e.commit()
    }

    fun salta(ctx: Context, chiave: String) = chiave in pref(ctx).getStringSet("saltare", emptySet())!!
    fun saltati(ctx: Context) = pref(ctx).getStringSet("saltare", emptySet())!!.size
}
