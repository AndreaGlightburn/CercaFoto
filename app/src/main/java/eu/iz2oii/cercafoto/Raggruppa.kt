package eu.iz2oii.cercafoto

import android.content.ContentValues
import android.content.Context
import kotlin.math.sqrt

/**
 * Raggruppa i volti per persona confrontando i vettori FaceNet (similarità coseno).
 *
 * - Incrementale (dopo ogni indicizzazione): i gruppi esistenti, con o senza nome, restano com'erano;
 *   solo i volti nuovi (non ancora assegnati) vanno nel gruppo più simile o in uno nuovo. Veloce e con poca memoria.
 * - Completo ([completo] = true: «Riorganizza», sensibilità cambiata, rianalisi): i gruppi senza nome si ricalcolano da zero.
 *
 * Memoria: i vettori stanno tutti in un unico array e ogni gruppo tiene solo la somma dei vettori (il centro si ricava
 * dividendo per la norma), così anche con 100.000 volti non si esaurisce la memoria del telefono.
 */
object Raggruppa {

    /** volto: posizione del vettore nell'array comune [vettori] */
    private class Volto(val id: Long, val area: Float, val pos: Int, var gruppo: Int = -1, val nuovo: Boolean)

    private class Gruppo(val personaId: Long, dim: Int) {
        val somma = FloatArray(dim)
        var inv = 0f            // 1/|somma|: centro = somma * inv
        var n = 0
        fun aggiungi(v: FloatArray, off: Int) {
            for (i in somma.indices) somma[i] += v[off + i]
            n++; aggiorna()
        }
        fun aggiorna() {
            var s = 0f
            for (x in somma) s += x * x
            inv = if (s > 0f) 1f / sqrt(s) else 0f
        }
        fun sim(v: FloatArray, off: Int): Float {
            var s = 0f
            for (i in somma.indices) s += v[off + i] * somma[i]
            return s * inv
        }
    }

    @Synchronized
    fun esegui(ctx: Context, completo: Boolean = false) {
        val soglia = Impostazioni.soglia(ctx)
        val db = Db.get(ctx).writableDatabase

        val nominate = HashSet<Long>()
        db.rawQuery("SELECT id FROM persona WHERE nome IS NOT NULL AND nome <> ''", null).use { c ->
            while (c.moveToNext()) nominate += c.getLong(0)
        }
        val lista = if (nominate.isEmpty()) "-999" else nominate.joinToString(",")
        // volti che hai indicato come «non è questa persona»
        val rifiuti = HashSet<Long>()
        db.rawQuery("SELECT volto_id, persona_id FROM rifiuto", null).use { c -> while (c.moveToNext()) rifiuti += c.getLong(0) * 1_000_003L + c.getLong(1) }

        // gruppi fissi: le persone con nome sempre; in modalità incrementale anche i gruppi senza nome esistenti
        val gruppi = ArrayList<Gruppo>()
        val indicePersona = HashMap<Long, Int>()
        val volti = ArrayList<Volto>()
        var vettori = FloatArray(0); var dim = 0; var usati = 0
        db.rawQuery("SELECT id, area, emb, persona_id FROM volto WHERE emb IS NOT NULL AND persona_id >= 0", null).use { c ->
            while (c.moveToNext()) {
                val e = c.getBlob(2).toFloats()
                if (dim == 0) { dim = e.size; vettori = FloatArray(maxOf(1, c.count) * dim) }
                if (e.size != dim) continue
                System.arraycopy(e, 0, vettori, usati * dim, dim)
                val pos = usati * dim; usati++
                val p = c.getLong(3)
                val fisso = p > 0 && (p in nominate || !completo)
                if (fisso) {
                    val gi = indicePersona.getOrPut(p) { gruppi += Gruppo(p, dim); gruppi.size - 1 }
                    gruppi[gi].aggiungi(vettori, pos)
                } else volti += Volto(c.getLong(0), c.getFloat(1), pos, nuovo = true)
            }
        }
        if (dim == 0) return
        // le persone con nome usano anche i campioni importati dall'altro dispositivo
        for ((p, campioni) in Db.get(ctx).riferimenti()) {
            if (p !in nominate || campioni.isEmpty()) continue
            val gi = indicePersona.getOrPut(p) { gruppi += Gruppo(p, dim); gruppi.size - 1 }
            for (cmp in campioni) if (cmp.size == dim) gruppi[gi].aggiungi(cmp, 0)
        }
        if (volti.isEmpty()) return
        fun rifiutato(v: Volto, g: Gruppo) = g.personaId > 0 && (v.id * 1_000_003L + g.personaId) in rifiuti

        // 1° passaggio: dai volti più grandi (più affidabili)
        volti.sortByDescending { it.area }
        for (v in volti) {
            var best = -1; var bestSim = soglia
            for (i in gruppi.indices) {
                val g = gruppi[i]
                val s = g.sim(vettori, v.pos)
                if (s >= bestSim && !rifiutato(v, g)) { bestSim = s; best = i }
            }
            if (best < 0) { gruppi += Gruppo(0, dim); best = gruppi.size - 1 }
            v.gruppo = best; gruppi[best].aggiungi(vettori, v.pos)
        }
        // 2° passaggio: riassegna al centro migliore (affina i gruppi)
        for (v in volti) {
            var best = v.gruppo; var bestSim = gruppi[v.gruppo].sim(vettori, v.pos)
            for (i in gruppi.indices) {
                val g = gruppi[i]
                if (g.n < 2 || i == v.gruppo || rifiutato(v, g)) continue
                val s = g.sim(vettori, v.pos)
                if (s > bestSim + 0.02f && s >= soglia) { bestSim = s; best = i }
            }
            v.gruppo = best
        }

        // Scrittura in un'unica transazione: se Android chiude l'app a metà resta tutto com'era
        db.beginTransaction()
        try {
            if (completo) {
                db.execSQL("DELETE FROM persona WHERE id NOT IN ($lista)")
                db.execSQL("UPDATE volto SET persona_id = 0 WHERE persona_id > 0 AND persona_id NOT IN ($lista)")
            }
            val perGruppo = volti.groupBy { it.gruppo }
            val upd = db.compileStatement("UPDATE volto SET persona_id = ? WHERE id = ?")
            for ((gi, vs) in perGruppo) {
                val g = gruppi[gi]
                val pid = if (g.personaId > 0) g.personaId else
                    db.insert("persona", null, ContentValues().apply { put("copertina", vs.maxByOrNull { it.area }!!.id) })
                for (v in vs) { upd.bindLong(1, pid); upd.bindLong(2, v.id); upd.executeUpdateDelete() }
            }
            Db.get(ctx).ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
