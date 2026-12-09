package eu.iz2oii.cercafoto

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Età dei volti resa coerente (file identico nelle due app).
 *
 * Il modello stima l'età foto per foto e sbaglia anche di molto; qui si combinano:
 * 1. fascia inserita a mano per quel volto (vince su tutto);
 * 2. data di nascita della persona + data di scatto (EXIF) → età esatta;
 * 3. senza data di nascita: anno di nascita stimato dalla mediana di tutte le foto datate della persona → fascia stretta;
 * 4. altrimenti la stima del modello, mostrata come fascia larga e limitata da quanto sopra se possibile.
 */
object Eta {
    const val MODELLO = 0
    const val COERENZA = 1
    const val NASCITA = 2
    const val MANUALE = 3

    private const val ANNO = 365.2425 * 86_400_000.0

    /** "1975", "04/1975", "12/04/1975", "1975-04-12" → istante (metà anno/mese se manca il giorno); null se non valida */
    fun nascitaMs(s: String?): Long? {
        val t = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val n = t.split('/', '-', '.', ' ').filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: return null }
        val (a, m, g) = when {
            n.size == 1 -> Triple(n[0], 7, 1)
            n.size == 2 && n[0] > 31 -> Triple(n[0], n[1], 15)
            n.size == 2 -> Triple(n[1], n[0], 15)
            n.size == 3 && n[0] > 31 -> Triple(n[0], n[1], n[2])
            n.size == 3 -> Triple(n[2], n[1], n[0])
            else -> return null
        }
        if (a !in 1850..2100 || m !in 1..12 || g !in 1..31) return null
        val c = java.util.Calendar.getInstance(); c.clear(); c.set(a, m - 1, g, 12, 0, 0)
        return c.timeInMillis
    }

    fun anni(da: Long, a: Long): Float = ((a - da) / ANNO).toFloat()

    class Faccia(
        val persona: Long,
        val eta: Float?,          // stima del modello (null = non calcolata)
        val area: Float,
        val data: Long,           // data della foto usata dall'app (può essere quella del file)
        val dataCerta: Long,      // data di scatto letta dai metadati, 0 se assente
        val min: Float?, val max: Float?,   // fascia inserita a mano
        val maschio: Float = 0.5f,          // stima del modello (probabilità maschio)
        val sesso: Float? = null,           // sesso indicato a mano per questo volto (1 uomo, 0 donna)
    ) { val affidabile get() = area >= 0.003f }

    class Esito(val eta: Float, val min: Float, val max: Float, val fonte: Int, val maschio: Float = 0.5f)

    /**
     * Sesso coerente per persona: a mano sul volto > a mano sulla persona > media dei volti della persona (il sesso non cambia
     * da una foto all'altra, quindi gli errori isolati spariscono) > stima del singolo volto.
     */
    fun sessi(facce: List<Faccia>, aMano: Map<Long, Float>): FloatArray {
        val medie = HashMap<Long, Float>()
        for ((p, l) in facce.filter { it.persona > 0 }.groupBy { it.persona }) {
            if (p in aMano) continue
            val manuali = l.mapNotNull { it.sesso }
            if (manuali.isNotEmpty()) { medie[p] = manuali.average().toFloat(); continue }
            if (l.size < 2) continue
            var s = 0.0; var w = 0.0
            for (f in l) { val k = if (f.affidabile) 1.0 else 0.3; s += f.maschio * k; w += k }
            val m = (s / w).toFloat()
            medie[p] = if (m > 0.6f) 0.95f else if (m < 0.4f) 0.05f else m
        }
        return FloatArray(facce.size) { i ->
            val f = facce[i]
            f.sesso ?: (if (f.persona > 0) aMano[f.persona] ?: medie[f.persona] else null) ?: f.maschio
        }
    }

    private fun mediana(l: List<Double>): Double { val s = l.sorted(); return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }

    /** Anno (istante) di nascita stimato per ogni persona: dalle fasce a mano se ci sono, altrimenti dal modello */
    fun nascitaStimata(facce: List<Faccia>): Map<Long, Long> {
        val per = facce.filter { it.persona > 0 && it.dataCerta > 0 }.groupBy { it.persona }
        val out = HashMap<Long, Long>()
        for ((p, l) in per) {
            val manuali = l.filter { it.min != null && it.max != null }.map { it.dataCerta - ((it.min!! + it.max!!) / 2.0) * ANNO }
            if (manuali.isNotEmpty()) { out[p] = mediana(manuali).toLong(); continue }
            val b = l.filter { it.affidabile && it.eta != null }.map { it.dataCerta - it.eta!! * ANNO }
            if (b.size < 3) continue
            val m = mediana(b)
            val dispersione = mediana(b.map { abs(it - m) }) / ANNO
            if (dispersione <= 8.0) out[p] = m.toLong()     // gruppo incoerente (persone diverse unite?) → niente correzione
        }
        return out
    }

    fun calcola(facce: List<Faccia>, nascite: Map<Long, Long>, sessiAMano: Map<Long, Float> = emptyMap()): List<Esito?> {
        val sx = sessi(facce, sessiAMano)
        return calcolaEta(facce, nascite).mapIndexed { i, e -> e?.let { Esito(it.eta, it.min, it.max, it.fonte, sx[i]) } }
    }

    private fun calcolaEta(facce: List<Faccia>, nascite: Map<Long, Long>): List<Esito?> {
        val stimate = nascitaStimata(facce)
        return facce.map { f ->
            if (f.min != null && f.max != null) return@map Esito((f.min + f.max) / 2f, f.min, f.max, MANUALE)
            val nota = if (f.persona > 0) nascite[f.persona] else null
            val stimata = if (f.persona > 0 && nota == null) stimate[f.persona] else null
            if (nota != null && f.dataCerta > 0) {
                val e = anni(nota, f.dataCerta)
                if (e >= -0.5f && e < 120f) return@map e.coerceAtLeast(0f).let { Esito(it, it, it, NASCITA) }
            }
            if (stimata != null && f.dataCerta > 0) {
                val e = anni(stimata, f.dataCerta).coerceAtLeast(0f)
                val mezza = if (e < 6f) 1.5f else if (e < 18f) 2.5f else 4f
                return@map Esito(e, (e - mezza).coerceAtLeast(0f), e + mezza, COERENZA)
            }
            val e0 = f.eta ?: return@map null
            val mezza = if (f.affidabile) 6f else 10f
            var min = (floor((e0 - mezza) / 5f) * 5f).coerceAtLeast(0f)
            var max = ceil((e0 + mezza) / 5f) * 5f
            var e = e0
            // la data del file non è mai precedente allo scatto: con una nascita nota l'età non può superare quella alla data del file
            val b = nota ?: stimata
            if (b != null && f.data > 0) {
                val limite = anni(b, f.data)
                if (limite >= 0f) {
                    max = minOf(max, ceil(limite))
                    if (min > max) min = (max - 2 * mezza).coerceAtLeast(0f)
                    e = e.coerceIn(min, max)
                }
            }
            Esito(e, min, max, MODELLO)
        }
    }

    /** "34 anni", "30–40 anni" */
    fun fascia(min: Float, max: Float, fonte: Int): String {
        val a = min.roundToInt(); val b = max.roundToInt()
        val testo = if (fonte == NASCITA || a == b) (if (a == 0) "meno di 1 anno" else if (a == 1) "1 anno" else "$a anni") else "$a–$b anni"
        return testo + when (fonte) {
            NASCITA -> " (dalla data di nascita)"
            COERENZA -> " (stima coerente con le altre foto)"
            MANUALE -> " (inserita da te)"
            else -> " (stima)"
        }
    }

    /** Testo "30-40" → (30, 40); "34" → (34, 34) */
    fun leggiFascia(s: String): Pair<Float, Float>? {
        val n = Regex("\\d+(?:[.,]\\d+)?").findAll(s).map { it.value.replace(',', '.').toFloat() }.toList()
        val (a, b) = when (n.size) { 1 -> n[0] to n[0]; 2 -> minOf(n[0], n[1]) to maxOf(n[0], n[1]); else -> return null }
        return if (a >= 0f && b <= 120f) a to b else null
    }
}
