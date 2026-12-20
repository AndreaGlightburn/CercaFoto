package eu.iz2oii.cercafoto

import java.util.Calendar

/**
 * Stima del tempo che manca alla fine di una fase (file identico nelle due app).
 * Usa la velocità degli ultimi minuti, così si adatta a foto più pesanti, disco lento o telefono in risparmio.
 */
class Stimatore(private val finestraMs: Long = 10 * 60_000L) {
    private var fase = ""
    private val campioni = ArrayDeque<Pair<Long, Int>>()

    /** Millisecondi che mancano, o null finché non ci sono abbastanza dati */
    fun aggiorna(fase: String, fatte: Int, totale: Int, ora: Long = System.currentTimeMillis()): Long? {
        if (fase != this.fase || (campioni.isNotEmpty() && fatte < campioni.last().second)) { this.fase = fase; campioni.clear() }
        if (totale <= 0) return null
        if (campioni.isEmpty() || campioni.last().second != fatte) campioni.addLast(ora to fatte)
        while (campioni.size > 2 && ora - campioni.first().first > finestraMs) campioni.removeFirst()
        val (t0, f0) = campioni.first()
        val dt = ora - t0; val df = fatte - f0
        if (dt < 20_000L || df < 3) return null
        val restanti = (totale - fatte).coerceAtLeast(0)
        return (restanti.toDouble() * dt / df).toLong()
    }

    companion object {
        /** "circa 2 h 15 min (fine verso le 21:40)" */
        fun testo(ms: Long, ora: Long = System.currentTimeMillis()): String {
            val min = (ms / 60_000L).toInt()
            val durata = when {
                min < 1 -> "meno di un minuto"
                min < 60 -> "circa $min min"
                min < 48 * 60 -> "circa ${min / 60} h" + (if (min % 60 >= 5) " ${(min % 60) / 5 * 5} min" else "")
                else -> "circa ${(min + 720) / 1440} giorni"
            }
            if (min < 2) return durata
            val fine = Calendar.getInstance().apply { timeInMillis = ora + ms }
            val oggi = Calendar.getInstance().apply { timeInMillis = ora }
            val ore = String.format("%02d:%02d", fine.get(Calendar.HOUR_OF_DAY), fine.get(Calendar.MINUTE))
            val giorni = ((fine.timeInMillis / 86_400_000L) - (oggi.timeInMillis / 86_400_000L)).toInt()
            val quando = when {
                fine.get(Calendar.DAY_OF_YEAR) == oggi.get(Calendar.DAY_OF_YEAR) && fine.get(Calendar.YEAR) == oggi.get(Calendar.YEAR) -> "verso le $ore"
                giorni <= 1 -> "domani verso le $ore"
                else -> String.format("il %02d/%02d verso le %s", fine.get(Calendar.DAY_OF_MONTH), fine.get(Calendar.MONTH) + 1, ore)
            }
            return "$durata (fine $quando)"
        }
    }
}
