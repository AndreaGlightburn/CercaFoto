package eu.iz2oii.cercafoto

// File CONDIVISO tra Android e Windows (copia identica in app/src/main/java/eu/iz2oii/cercafoto/Luoghi.kt).
// Geolocalizzazione inversa SENZA internet: dalle coordinate GPS della foto alla località più vicina,
// usando l'elenco GeoNames (CC BY 4.0, www.geonames.org) incluso nell'app come /luoghi.tsv.gz.

import java.util.zip.GZIPInputStream
import kotlin.math.cos
import kotlin.math.floor

object Luoghi {
    private class Dati(
        val id: IntArray, val lat: FloatArray, val lon: FloatArray,
        val nome: Array<String>, val regione: Array<String>, val paese: Array<String>, val altri: Array<String>,
        val celle: HashMap<Int, IntArray>, val perId: HashMap<Int, Int>,
    )

    @Volatile private var dati: Dati? = null
    val disponibile: Boolean get() = carica() != null

    private val PAESI = mapOf(
        "IT" to "Italia", "FR" to "Francia", "ES" to "Spagna", "DE" to "Germania", "CH" to "Svizzera", "AT" to "Austria",
        "GB" to "Regno Unito", "IE" to "Irlanda", "US" to "Stati Uniti", "GR" to "Grecia", "PT" to "Portogallo", "HR" to "Croazia",
        "SI" to "Slovenia", "NL" to "Paesi Bassi", "BE" to "Belgio", "LU" to "Lussemburgo", "MT" to "Malta", "SM" to "San Marino",
        "VA" to "Città del Vaticano", "MC" to "Monaco", "CZ" to "Repubblica Ceca", "PL" to "Polonia", "HU" to "Ungheria",
        "DK" to "Danimarca", "SE" to "Svezia", "NO" to "Norvegia", "FI" to "Finlandia", "IS" to "Islanda", "EG" to "Egitto",
        "MA" to "Marocco", "TN" to "Tunisia", "TR" to "Turchia", "AL" to "Albania", "ME" to "Montenegro", "BR" to "Brasile",
        "AR" to "Argentina", "MX" to "Messico", "CA" to "Canada", "JP" to "Giappone", "CN" to "Cina", "TH" to "Thailandia",
        "AU" to "Australia", "CY" to "Cipro", "RO" to "Romania", "BG" to "Bulgaria", "SK" to "Slovacchia",
    )

    private fun cella(lat: Float, lon: Float) = (floor(lat.toDouble()).toInt() + 90) * 360 + (floor(lon.toDouble()).toInt() + 180)

    @Synchronized
    private fun carica(): Dati? {
        dati?.let { return it }
        val ingresso = Luoghi::class.java.getResourceAsStream("/luoghi.tsv.gz") ?: return null
        val id = ArrayList<Int>(180_000); val la = ArrayList<Float>(180_000); val lo = ArrayList<Float>(180_000)
        val no = ArrayList<String>(180_000); val re = ArrayList<String>(180_000); val pa = ArrayList<String>(180_000); val al = ArrayList<String>(180_000)
        runCatching {
            GZIPInputStream(ingresso).bufferedReader(Charsets.UTF_8).useLines { righe ->
                for (r in righe) {
                    val p = r.split('\t')
                    if (p.size < 6) continue
                    id += p[0].toInt(); la += p[1].toFloat(); lo += p[2].toFloat()
                    no += p[3]; re += p[4].intern(); pa += p[5].intern(); al += p.getOrElse(6) { "" }
                }
            }
        }.onFailure { return null }
        val celle = HashMap<Int, MutableList<Int>>()
        for (i in id.indices) celle.getOrPut(cella(la[i], lo[i])) { mutableListOf() } += i
        val perId = HashMap<Int, Int>(id.size * 2)
        for (i in id.indices) perId[id[i]] = i
        return Dati(id.toIntArray(), la.toFloatArray(), lo.toFloatArray(), no.toTypedArray(), re.toTypedArray(), pa.toTypedArray(), al.toTypedArray(),
            HashMap(celle.mapValues { it.value.toIntArray() }), perId).also { dati = it }
    }

    /** id GeoNames della località più vicina (entro ~60 km), 0 se nessuna */
    fun vicino(lat: Double, lon: Double): Int {
        val d = carica() ?: return 0
        if (lat.isNaN() || lon.isNaN() || (lat == 0.0 && lon == 0.0)) return 0
        val k = cos(Math.toRadians(lat)).toFloat().coerceAtLeast(0.05f)
        var migliore = -1; var dist = Float.MAX_VALUE
        val cl = floor(lat).toInt(); val cn = floor(lon).toInt()
        for (dy in -1..1) for (dx in -1..1) {
            val lst = d.celle[(cl + dy + 90) * 360 + (((cn + dx + 180) % 360 + 360) % 360)] ?: continue
            for (i in lst) {
                val a = d.lat[i] - lat.toFloat(); val b = (d.lon[i] - lon.toFloat()) * k
                val q = a * a + b * b
                if (q < dist) { dist = q; migliore = i }
            }
        }
        // 0,55° ≈ 60 km
        return if (migliore >= 0 && dist < 0.55f * 0.55f) d.id[migliore] else 0
    }

    /** "Abbiategrasso, Lombardia (Italia)" */
    fun descrizione(id: Int): String? {
        val d = carica() ?: return null
        val i = d.perId[id] ?: return null
        val nome = localeItaliano(i, d)
        val reg = d.regione[i].substringBefore('|')
        return nome + (if (reg.isNotBlank() && reg != nome) ", $reg" else "") + (PAESI[d.paese[i]]?.let { " ($it)" } ?: " (${d.paese[i]})")
    }

    /** per le grandi città italiane GeoNames usa spesso il nome inglese: preferisce quello italiano se presente */
    private val ITALIANI = mapOf("Milan" to "Milano", "Rome" to "Roma", "Turin" to "Torino", "Naples" to "Napoli", "Florence" to "Firenze",
        "Venice" to "Venezia", "Genoa" to "Genova", "Padua" to "Padova", "Syracuse" to "Siracusa", "Mantua" to "Mantova", "Leghorn" to "Livorno")
    private fun localeItaliano(i: Int, d: Dati) = if (d.paese[i] == "IT") ITALIANI[d.nome[i]] ?: d.nome[i] else d.nome[i]

    /** Tutti i nomi con cui si può cercare una località: nome, altri nomi, regione, paese (normalizzati) */
    fun nomi(id: Int): List<String> {
        val d = carica() ?: return emptyList()
        val i = d.perId[id] ?: return emptyList()
        val l = ArrayList<String>()
        l += d.nome[i]; l += localeItaliano(i, d)
        d.altri[i].split('|').filterTo(l) { it.isNotBlank() }
        d.regione[i].split('|').filterTo(l) { it.isNotBlank() }
        PAESI[d.paese[i]]?.let { l += it }
        return l.map { Testo.normalizza(it) }.filter { it.length >= 2 }.distinct()
    }
}
