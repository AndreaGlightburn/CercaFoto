package eu.iz2oii.cercafoto

import android.content.ComponentCallbacks2
import android.content.Context

/**
 * Gestore della memoria del telefono. L'app tiene in memoria l'elenco di tutte le foto per cercare all'istante;
 * con molte foto la memoria concessa da Android (di solito 256–512 MB) non basta.
 *  - Automatico: sceglie da solo tra completo e leggero in base alla memoria libera e ai problemi già avuti;
 *  - Leggero: del testo letto nelle foto resta in memoria solo l'inizio, il resto si cerca nel database;
 *  - Completo: tutto in memoria (ricerca più veloce, serve più memoria).
 * Quando Android chiede memoria (app in secondo piano o telefono sotto sforzo) libera cache e miniature.
 */
object GestoreMemoria {
    const val AUTO = "auto"; const val LEGGERO = "leggero"; const val COMPLETO = "completo"
    private fun p(ctx: Context) = ctx.getSharedPreferences("memoria", Context.MODE_PRIVATE)

    fun modo(ctx: Context): String = p(ctx).getString("modo", AUTO) ?: AUTO
    fun setModo(ctx: Context, m: String) = p(ctx).edit().putString("modo", m).apply()

    /** l'ultimo esaurimento di memoria caricando l'elenco (0 = mai) */
    fun ultimoProblema(ctx: Context) = p(ctx).getLong("oom", 0L)
    fun segnaProblema(ctx: Context) = p(ctx).edit().putLong("oom", System.currentTimeMillis()).apply()
    fun azzeraProblemi(ctx: Context) = p(ctx).edit().remove("oom").apply()

    data class Stato(val usataMb: Long, val massimaMb: Long) { val quota get() = if (massimaMb > 0) usataMb.toFloat() / massimaMb else 0f }
    fun stato(): Stato {
        val r = Runtime.getRuntime()
        return Stato((r.totalMemory() - r.freeMemory()) shr 20, r.maxMemory() shr 20)
    }

    /** byte stimati per foto con l'elenco completo / leggero (misurati su raccolte reali, con margine) */
    private const val PER_FOTO_COMPLETO = 3_000L
    private const val PER_FOTO_LEGGERO = 1_400L

    /** Va usato il caricamento leggero per [nFoto] foto? */
    fun leggero(ctx: Context, nFoto: Int): Boolean = when (modo(ctx)) {
        LEGGERO -> true
        COMPLETO -> false
        else -> {
            val r = Runtime.getRuntime()
            val libera = r.maxMemory() - (r.totalMemory() - r.freeMemory())
            // un esaurimento negli ultimi 30 giorni: resta leggero; altrimenti completo solo se ci sta con metà memoria di scorta
            System.currentTimeMillis() - ultimoProblema(ctx) < 30L * 86_400_000L || nFoto * PER_FOTO_COMPLETO > libera / 2
        }
    }

    fun stimaMb(nFoto: Int, leggero: Boolean) = nFoto * (if (leggero) PER_FOTO_LEGGERO else PER_FOTO_COMPLETO) shr 20

    /** livelli di [ComponentCallbacks2.onTrimMemory] per cui liberare le cache */
    fun daLiberare(livello: Int) = livello >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
}
