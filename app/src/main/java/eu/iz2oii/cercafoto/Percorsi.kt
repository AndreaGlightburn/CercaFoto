package eu.iz2oii.cercafoto

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Elenco dei percorsi delle foto (con le copie identiche) da salvare in PDF o CSV, per lavorarci con un file manager */
object Percorsi {
    class Voce(val gruppo: Int, val disco: String, val relativo: String, val completo: String, val data: Long, val principale: Boolean, val unita: Boolean, val copie: Int)

    private fun data(ms: Long) = if (ms <= 0) "" else SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(Date(ms))

    /** CSV con separatore «;» (si apre direttamente in Excel in italiano), UTF-8 con BOM */
    fun csv(ctx: Context, dest: Uri, voci: List<Voce>) {
        ctx.contentResolver.openOutputStream(dest, "wt")!!.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("\uFEFFFoto;Copie identiche;Disco;Percorso;Percorso completo;Data;Ruolo\r\n")
            fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
            for (v in voci) w.write(listOf(v.gruppo.toString(), v.copie.toString(), q(v.disco), q(v.relativo), q(v.completo), data(v.data),
                if (v.principale) "conta nell'app" else if (v.unita) "copia unita" else "copia identica").joinToString(";") + "\r\n")
        }
    }

    /** PDF A4: titolo, riepilogo per disco e l'elenco; le foto con copie raggruppate */
    fun pdf(ctx: Context, dest: Uri, titolo: String, voci: List<Voce>) {
        val doc = PdfDocument()
        val w = 595; val h = 842; val m = 36f
        val testo = Paint().apply { textSize = 8.5f; isAntiAlias = true }
        val grassetto = Paint(testo).apply { typeface = Typeface.DEFAULT_BOLD }
        val titoloP = Paint(grassetto).apply { textSize = 14f }
        val grigio = Paint(testo).apply { color = 0xFF666666.toInt() }
        var pagina: PdfDocument.Page? = null
        var n = 0; var y = 0f
        fun nuova() {
            pagina?.let { doc.finishPage(it) }
            n++; pagina = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create()); y = m
            pagina!!.canvas.drawText("$titolo — pagina $n", m, h - 18f, grigio)
        }
        fun riga(s: String, p: Paint, rientro: Float = 0f, dopo: Float = 3f) {
            // a capo sulle righe lunghe (i percorsi)
            var resto = s
            while (resto.isNotEmpty()) {
                if (pagina == null || y > h - m - 12) nuova()
                val k = p.breakText(resto, true, w - 2 * m - rientro, null).coerceAtLeast(1)
                y += p.textSize + 1
                pagina!!.canvas.drawText(resto, 0, k, m + rientro, y, p)
                resto = resto.substring(k)
            }
            y += dopo
        }
        nuova()
        riga(titolo, titoloP, dopo = 6f)
        val gruppi = voci.groupBy { it.gruppo }
        val conCopie = gruppi.count { it.value.size > 1 }
        riga("${gruppi.size} foto, ${voci.size} file in tutto; $conCopie foto hanno copie identiche. Creato il ${data(System.currentTimeMillis())}.", testo)
        for ((d, l) in voci.groupBy { it.disco }.entries.sortedByDescending { it.value.size }) riga("• $d: ${l.size} file", testo, 8f, 1f)
        y += 8
        for ((g, l) in gruppi) {
            riga("Foto $g" + (if (l.size > 1) " — ${l.size} file identici" else "") + (l.first().data.takeIf { it > 0 }?.let { " — ${data(it)}" } ?: ""), grassetto, dopo = 1f)
            for (v in l) riga((if (v.principale) "★ " else "   ") + v.completo, if (v.principale) testo else grigio, 8f, 1f)
            y += 4
        }
        riga("★ = il file che conta nell'app; gli altri sono copie identiche (unite da te o con la stessa impronta).", grigio)
        pagina?.let { doc.finishPage(it) }
        ctx.contentResolver.openOutputStream(dest, "wt")!!.use { doc.writeTo(it) }
        doc.close()
    }
}
