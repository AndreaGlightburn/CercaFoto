package eu.iz2oii.cercafoto

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement

/** Cartella dei dati dell'app: %LOCALAPPDATA%\CercaFoto (o ~/.cercafoto) */
object Percorsi {
    val base: File = (System.getenv("LOCALAPPDATA")?.let { File(it, "CercaFoto") } ?: File(System.getProperty("user.home"), ".cercafoto")).apply { mkdirs() }
    val miniature = File(base, "miniature").apply { mkdirs() }
    val volti = File(base, "volti").apply { mkdirs() }
    val fotogrammi = File(base, "fotogrammi").apply { mkdirs() }
    val temp = File(base, "temp").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    fun fotogramma(id: Long) = File(fotogrammi, "$id.jpg")
    fun miniatura(id: Long) = File(miniature, "$id.jpg")
    fun volto(id: Long) = File(volti, "$id.jpg")
}

data class VoltoAttr(val persona: Long, val eta: Float, val maschio: Float, val capelli: String?, val abiti: String?, val area: Float = 1f,
                     val etaMin: Float = eta, val etaMax: Float = eta, val fonte: Int = Eta.MODELLO, val id: Long = 0, val capo: String? = null) {
    val affidabile: Boolean get() = area >= 0.003f || fonte != Eta.MODELLO
}

data class FotoIdx(
    val id: Long,
    val data: Long,
    val nome: String,
    val album: String,
    val etichette: Map<String, Int>,
    val volti: Int,
    val sorriso: Float,
    val testo: String,
    val testoOriginale: String,
    val persone: Set<Long>,
    val colori: Map<String, Int> = emptyMap(),
    val attr: List<VoltoAttr> = emptyList(),
    val percorso: String = "",
    val cartella: String? = null,
    val manuali: List<String> = emptyList(),
    val rimosse: Set<String> = emptySet(),
    /** per i fotogrammi dei video: percorso del filmato, istante (ms) e durata */
    val video: String? = null,
    val tempo: Long = 0,
    val durata: Long = 0,
    /** nei risultati raggruppati: tutti i fotogrammi dello stesso video rappresentati da questa voce */
    val momenti: List<Long> = emptyList(),
    /** metadati: fotocamera (marca e modello), posizione GPS e località più vicina (id GeoNames, 0 = nessuna) */
    val fotocamera: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val luogo: Int = 0,
) {
    val testoManuali: String = Testo.normalizza(manuali.joinToString(" "))
    /** immagine da mostrare/analizzare (per i video: il fotogramma salvato) */
    val file: File get() = if (video != null) Percorsi.fotogramma(id) else File(percorso)
    val fileVideo: File? get() = video?.let { File(it) }
    val isVideo get() = video != null
}

data class Persona(val id: Long, val nome: String?, val foto: Int, val nascosta: Boolean, val coverVolto: Long, val coverFoto: Long, val nascita: String? = null, val sesso: Float? = null, val cerchie: List<String> = emptyList(), val social: List<String> = emptyList())

data class VoltoInfo(val id: Long, val persona: Long, val l: Float, val t: Float, val r: Float, val b: Float, val conVettore: Boolean, val manuale: Boolean)

fun FloatArray.toBlob(): ByteArray {
    val bb = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (v in this) bb.putFloat(v)
    return bb.array()
}

fun ByteArray.toFloats(): FloatArray {
    val bb = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(size / 4) { bb.getFloat() }
}

fun normalizza(v: FloatArray): FloatArray {
    var n = 0f
    for (x in v) n += x * x
    n = kotlin.math.sqrt(n)
    if (n > 0f) for (i in v.indices) v[i] /= n
    return v
}

fun dot(a: FloatArray, b: FloatArray): Float {
    var s = 0f
    for (i in a.indices) s += a[i] * b[i]
    return s
}

/** Indice SQLite (stesso schema logico dell'app Android) */
object Db {
    const val ESCLUSO = -2L
    private val c: Connection = DriverManager.getConnection("jdbc:sqlite:" + File(Percorsi.base, "indice.db").absolutePath)

    init {
        c.createStatement().use { s ->
            s.execute("PRAGMA journal_mode=WAL")
            s.execute("CREATE TABLE IF NOT EXISTS foto(id INTEGER PRIMARY KEY AUTOINCREMENT, percorso TEXT UNIQUE, cartella TEXT, nome TEXT, album TEXT, data INTEGER, modificata INTEGER, dimensione INTEGER, volti INTEGER, sorriso REAL, colori TEXT, manuali TEXT, rimosse TEXT, sha TEXT)")
            s.execute("CREATE TABLE IF NOT EXISTS volto(id INTEGER PRIMARY KEY AUTOINCREMENT, foto_id INTEGER, l REAL, t REAL, r REAL, b REAL, area REAL, emb BLOB, persona_id INTEGER DEFAULT 0, eta REAL, maschio REAL, capelli TEXT, abiti TEXT, manuale INTEGER DEFAULT 0)")
            s.execute("CREATE INDEX IF NOT EXISTS volto_foto ON volto(foto_id)")
            s.execute("CREATE INDEX IF NOT EXISTS volto_persona ON volto(persona_id)")
            s.execute("CREATE TABLE IF NOT EXISTS persona(id INTEGER PRIMARY KEY AUTOINCREMENT, nome TEXT, copertina INTEGER, foto INTEGER DEFAULT 0, nascosta INTEGER DEFAULT 0, uid TEXT)")
            // v2: ricerca libera (vettore CLIP) ed etichette automatiche
            for (col in listOf("clip BLOB", "etichette TEXT")) runCatching { s.execute("ALTER TABLE foto ADD COLUMN $col") }
            // campioni dei volti importati dall'altro dispositivo (fanno da riferimento per le persone con nome)
            s.execute("CREATE TABLE IF NOT EXISTS riferimento(persona_id INTEGER, emb BLOB)")
            s.execute("CREATE INDEX IF NOT EXISTS riferimento_persona ON riferimento(persona_id)")
            // v3: video (ogni fotogramma chiave è una riga di foto con video_id e tempo)
            for (col in listOf("video_id INTEGER DEFAULT 0", "tempo INTEGER DEFAULT 0")) runCatching { s.execute("ALTER TABLE foto ADD COLUMN $col") }
            s.execute("CREATE TABLE IF NOT EXISTS video(id INTEGER PRIMARY KEY AUTOINCREMENT, percorso TEXT UNIQUE, cartella TEXT, nome TEXT, album TEXT, data INTEGER, modificata INTEGER, dimensione INTEGER, durata INTEGER, larg INTEGER, alt INTEGER, fotogrammi INTEGER DEFAULT 0)")
            s.execute("CREATE INDEX IF NOT EXISTS foto_video ON foto(video_id)")
            // v4: zone (dettagli) ed esempi a zona dei filtri
            s.execute("CREATE TABLE IF NOT EXISTS zona(foto_id INTEGER PRIMARY KEY, dati BLOB)")
            // v5: metadati (fotocamera, GPS, località)
            for (col in listOf("fotocamera TEXT", "lat REAL", "lon REAL", "luogo INTEGER DEFAULT 0", "metaver INTEGER DEFAULT 0"))
                runCatching { s.execute("ALTER TABLE foto ADD COLUMN $col") }
            // v6: età coerenti (fascia a mano, data di nascita, data di scatto) e tipo di capo
            for (col in listOf("eta_min REAL", "eta_max REAL", "capo TEXT", "sesso REAL")) runCatching { s.execute("ALTER TABLE volto ADD COLUMN $col") }
            runCatching { s.execute("ALTER TABLE persona ADD COLUMN sesso REAL") }
            for (col in listOf("data_exif INTEGER DEFAULT 0", "attrver INTEGER DEFAULT 0")) runCatching { s.execute("ALTER TABLE foto ADD COLUMN $col") }
            runCatching { s.execute("ALTER TABLE persona ADD COLUMN nascita TEXT") }
            // gruppi scelti a mano (Famiglia, Ufficio, un social…), separati da |
            runCatching { s.execute("ALTER TABLE persona ADD COLUMN cerchie TEXT") }
            runCatching { s.execute("ALTER TABLE persona ADD COLUMN social TEXT") }
            // impronta del file: riconosce una foto spostata, copiata o rinominata senza rianalizzarla
            runCatching { s.execute("ALTER TABLE foto ADD COLUMN impronta INTEGER DEFAULT 0") }
            s.execute("CREATE INDEX IF NOT EXISTS foto_impronta ON foto(impronta)")
            // volti indicati «non è questa persona» e volti confermati in una persona (proposte e verifica)
            s.execute("CREATE TABLE IF NOT EXISTS rifiuto(volto_id INTEGER, persona_id INTEGER, PRIMARY KEY(volto_id, persona_id))")
            s.execute("CREATE TABLE IF NOT EXISTS confermato(volto_id INTEGER, persona_id INTEGER, PRIMARY KEY(volto_id, persona_id))")
            s.execute("CREATE TABLE IF NOT EXISTS esempio_zona(id INTEGER PRIMARY KEY AUTOINCREMENT, filtro_id INTEGER, foto_id INTEGER, l REAL, t REAL, r REAL, b REAL, giusto INTEGER, vettore BLOB)")
        }
    }

    // ------------------------------------------------------------ utilità JDBC

    private fun PreparedStatement.lega(a: Array<out Any?>) {
        a.forEachIndexed { i, v ->
            when (v) {
                null -> setObject(i + 1, null)
                is Long -> setLong(i + 1, v); is Int -> setInt(i + 1, v)
                is Float -> setFloat(i + 1, v); is Double -> setDouble(i + 1, v)
                is Boolean -> setInt(i + 1, if (v) 1 else 0)
                is ByteArray -> setBytes(i + 1, v)
                else -> setString(i + 1, v.toString())
            }
        }
    }

    @Synchronized fun q(sql: String, vararg a: Any?, riga: (ResultSet) -> Unit) {
        c.prepareStatement(sql).use { p -> p.lega(a); p.executeQuery().use { r -> while (r.next()) riga(r) } }
    }

    @Synchronized fun u(sql: String, vararg a: Any?): Int = c.prepareStatement(sql).use { p -> p.lega(a); p.executeUpdate() }

    @Synchronized fun ins(sql: String, vararg a: Any?): Long =
        c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { p ->
            p.lega(a); p.executeUpdate(); p.generatedKeys.use { k -> if (k.next()) k.getLong(1) else -1L }
        }

    fun n(sql: String, vararg a: Any?): Long { var x = 0L; q(sql, *a) { x = it.getLong(1) }; return x }

    @Synchronized fun <T> tx(blocco: () -> T): T {
        c.autoCommit = false
        try { val r = blocco(); c.commit(); return r }
        catch (e: Exception) { c.rollback(); throw e }
        finally { c.autoCommit = true }
    }

    private fun ResultSet.floatN(i: Int): Float? { val v = getFloat(i); return if (wasNull()) null else v }

    fun decodifica(s: String?): Map<String, Int> {
        val m = HashMap<String, Int>()
        s?.split(';')?.forEach { x -> val i = x.lastIndexOf(':'); if (i > 0) m[x.substring(0, i)] = x.substring(i + 1).toIntOrNull() ?: 0 }
        return m
    }

    // ------------------------------------------------------------ indicizzazione

    class Stato(val id: Long, val modificata: Long, val dimensione: Long, val cartella: String?)

    fun stati(): HashMap<String, Stato> {
        val m = HashMap<String, Stato>()
        q("SELECT percorso, id, modificata, dimensione, cartella FROM foto WHERE video_id = 0") { m[it.getString(1)] = Stato(it.getLong(2), it.getLong(3), it.getLong(4), it.getString(5)) }
        return m
    }

    fun rimuovi(ids: Collection<Long>) = tx {
        for (id in ids) {
            q("SELECT id FROM volto WHERE foto_id = ?", id) { Percorsi.volto(it.getLong(1)).delete() }
            u("DELETE FROM volto WHERE foto_id = ?", id); u("DELETE FROM foto WHERE id = ?", id); u("DELETE FROM zona WHERE foto_id = ?", id)
            Percorsi.miniatura(id).delete(); Percorsi.fotogramma(id).delete()
        }
        ricontaInterno()
    }

    // ------------------------------------------------------------ video

    fun statiVideo(): HashMap<String, Stato> {
        val m = HashMap<String, Stato>()
        q("SELECT percorso, id, modificata, dimensione, cartella FROM video") { m[it.getString(1)] = Stato(it.getLong(2), it.getLong(3), it.getLong(4), it.getString(5)) }
        return m
    }

    fun fotogrammiVideo(videoId: Long): List<Long> { val l = ArrayList<Long>(); q("SELECT id FROM foto WHERE video_id = ?", videoId) { l += it.getLong(1) }; return l }

    fun rimuoviVideo(ids: Collection<Long>) {
        for (v in ids) { rimuovi(fotogrammiVideo(v)); u("DELETE FROM video WHERE id = ?", v) }
    }

    /** Crea o aggiorna la riga del video togliendo i fotogrammi precedenti; ritorna l'id */
    fun salvaVideo(percorso: String, cartella: String, nome: String, album: String, data: Long, modificata: Long, dimensione: Long,
                   durata: Long, larg: Int, alt: Int): Long {
        var id = -1L
        q("SELECT id FROM video WHERE percorso = ?", percorso) { id = it.getLong(1) }
        if (id >= 0) {
            rimuovi(fotogrammiVideo(id))
            u("UPDATE video SET cartella=?, nome=?, album=?, data=?, modificata=?, dimensione=?, durata=?, larg=?, alt=?, fotogrammi=0 WHERE id=?",
                cartella, nome, album, data, modificata, dimensione, durata, larg, alt, id)
            return id
        }
        return ins("INSERT INTO video(percorso, cartella, nome, album, data, modificata, dimensione, durata, larg, alt) VALUES (?,?,?,?,?,?,?,?,?,?)",
            percorso, cartella, nome, album, data, modificata, dimensione, durata, larg, alt)
    }

    fun segnaFotogramma(fotoId: Long, videoId: Long, tempo: Long) = u("UPDATE foto SET video_id = ?, tempo = ? WHERE id = ?", videoId, tempo, fotoId)
    fun chiudiVideo(videoId: Long, n: Int) = u("UPDATE video SET fotogrammi = ? WHERE id = ?", n, videoId)
    fun contaVideo() = n("SELECT COUNT(*) FROM video").toInt()

    class VoltoNuovo(val l: Float, val t: Float, val r: Float, val b: Float, val emb: FloatArray?, val attr: Attributi?, val ritaglio: ByteArray?)

    /** Salva (o aggiorna) una foto analizzata; mantiene etichette manuali e collegamenti a mano. Ritorna l'id. */
    fun salva(percorso: String, cartella: String, nome: String, album: String, data: Long, modificata: Long, dimensione: Long,
              volti: List<VoltoNuovo>, sorriso: Float, colori: Map<String, Int>, clip: FloatArray? = null, etichette: Map<String, Int> = emptyMap()): Long = tx {
        var id = -1L
        q("SELECT id FROM foto WHERE percorso = ?", percorso) { id = it.getLong(1) }
        val colStr = colori.entries.joinToString(";") { "${it.key}:${it.value}" }
        if (id < 0) id = ins("INSERT INTO foto(percorso, cartella, nome, album, data, modificata, dimensione, volti, sorriso, colori) VALUES (?,?,?,?,?,?,?,?,?,?)",
            percorso, cartella, nome, album, data, modificata, dimensione, volti.size, sorriso, colStr)
        else {
            u("UPDATE foto SET cartella=?, nome=?, album=?, data=?, modificata=?, dimensione=?, volti=?, sorriso=?, colori=?, sha=NULL WHERE id=?",
                cartella, nome, album, data, modificata, dimensione, volti.size, sorriso, colStr, id)
            q("SELECT id FROM volto WHERE foto_id = ? AND manuale = 0", id) { Percorsi.volto(it.getLong(1)).delete() }
            u("DELETE FROM volto WHERE foto_id = ? AND manuale = 0", id)
        }
        u("UPDATE foto SET attrver = ? WHERE id = ?", ATTRVER, id)
        if (clip != null) u("UPDATE foto SET clip = ?, etichette = ? WHERE id = ?", clip.toBlob(), etichette.entries.joinToString(";") { "${it.key}:${it.value}" }, id)
        for (v in volti) {
            val vid = ins("INSERT INTO volto(foto_id, l, t, r, b, area, emb, persona_id, eta, maschio, capelli, abiti, capo) VALUES (?,?,?,?,?,?,?,0,?,?,?,?,?)",
                id, v.l, v.t, v.r, v.b, (v.r - v.l) * (v.b - v.t), v.emb?.toBlob(), v.attr?.eta, v.attr?.maschio, v.attr?.capelli, v.attr?.abiti, v.attr?.capo)
            v.ritaglio?.let { runCatching { Percorsi.volto(vid).writeBytes(it) } }
        }
        id
    }

    // ------------------------------------------------------------ lettura

    fun caricaFoto(): List<FotoIdx> {
        val pers = HashMap<Long, MutableSet<Long>>()
        val attr = HashMap<Long, MutableList<VoltoAttr>>()
        // età rese coerenti: fascia a mano, data di nascita della persona, data di scatto, mediana delle altre foto
        class Riga(val foto: Long, val id: Long, val persona: Long, val maschio: Float, val capelli: String?, val abiti: String?, val capo: String?, val area: Float)
        val righe = ArrayList<Riga>(); val facce = ArrayList<Eta.Faccia>()
        q("SELECT v.foto_id, v.persona_id, v.eta, v.maschio, v.capelli, v.abiti, v.area, v.id, v.eta_min, v.eta_max, v.capo, f.data, IFNULL(f.data_exif, 0), v.sesso " +
            "FROM volto v JOIN foto f ON f.id = v.foto_id") { r ->
            val f = r.getLong(1); val p = r.getLong(2)
            if (p > 0) pers.getOrPut(f) { mutableSetOf() }.add(p)
            val eta = r.floatN(3); val mn = r.floatN(9); val mx = r.floatN(10)
            if (eta != null || (mn != null && mx != null)) {
                righe += Riga(f, r.getLong(8), p, r.floatN(4) ?: 0.5f, r.getString(5), r.getString(6), r.getString(11), r.getFloat(7))
                facce += Eta.Faccia(p, eta, r.getFloat(7), r.getLong(12), r.getLong(13), mn, mx, r.floatN(4) ?: 0.5f, r.floatN(14))
            }
        }
        val nascite = HashMap<Long, Long>()
        q("SELECT id, nascita FROM persona WHERE nascita IS NOT NULL AND nascita <> ''") { r -> Eta.nascitaMs(r.getString(2))?.let { nascite[r.getLong(1)] = it } }
        val sessi = HashMap<Long, Float>()
        q("SELECT id, sesso FROM persona WHERE sesso IS NOT NULL") { r -> sessi[r.getLong(1)] = r.getFloat(2) }
        val esiti = Eta.calcola(facce, nascite, sessi)
        for ((i, x) in righe.withIndex()) {
            val e = esiti[i] ?: continue
            attr.getOrPut(x.foto) { mutableListOf() }.add(VoltoAttr(x.persona, e.eta, e.maschio, x.capelli, x.abiti, x.area, e.min, e.max, e.fonte, x.id, x.capo))
        }
        val out = ArrayList<FotoIdx>()
        q("SELECT f.id, f.data, f.nome, f.album, f.volti, f.sorriso, f.colori, f.percorso, f.cartella, f.manuali, f.rimosse, f.etichette, v.percorso, f.tempo, v.durata, " +
            "f.fotocamera, f.lat, f.lon, f.luogo " +
            "FROM foto f LEFT JOIN video v ON v.id = f.video_id ORDER BY f.data DESC") { r ->
            val id = r.getLong(1)
            val rimosse = r.getString(11)?.split(';')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
            out += FotoIdx(
                id = id, data = r.getLong(2), nome = r.getString(3) ?: "", album = r.getString(4) ?: "",
                etichette = decodifica(r.getString(12)).filterKeys { it !in rimosse },
                volti = r.getInt(5), sorriso = r.getFloat(6), testo = "", testoOriginale = "", persone = pers[id] ?: emptySet(),
                colori = decodifica(r.getString(7)), attr = attr[id] ?: emptyList(), percorso = r.getString(8), cartella = r.getString(9),
                manuali = r.getString(10)?.split(';')?.filter { it.isNotBlank() } ?: emptyList(),
                rimosse = rimosse,
                video = r.getString(13), tempo = r.getLong(14), durata = r.getLong(15),
                fotocamera = r.getString(16) ?: "", lat = r.getDouble(17).takeIf { !r.wasNull() }, lon = r.getDouble(18).takeIf { !r.wasNull() }, luogo = r.getInt(19),
            )
        }
        return out
    }

    /** Vettori CLIP di tutte le foto (per la ricerca libera) */
    fun vettoriClip(): HashMap<Long, FloatArray> {
        val m = HashMap<Long, FloatArray>()
        q("SELECT id, clip FROM foto WHERE clip IS NOT NULL AND length(clip) > 0") { m[it.getLong(1)] = it.getBytes(2).toFloats() }
        return m
    }

    fun senzaClip(): List<Pair<Long, String>> {
        val l = ArrayList<Pair<Long, String>>()
        q("SELECT id, percorso, video_id FROM foto WHERE clip IS NULL ORDER BY data DESC") {
            val id = it.getLong(1); l += id to (if (it.getLong(3) > 0) Percorsi.fotogramma(id).absolutePath else it.getString(2))
        }
        return l
    }

    // ------------------------------------------------------------ metadati

    fun salvaMeta(id: Long, m: Immagini.Meta) {
        val luogo = if (m.lat != null && m.lon != null) Luoghi.vicino(m.lat, m.lon) else 0
        u("UPDATE foto SET fotocamera = ?, lat = ?, lon = ?, luogo = ?, data_exif = ?, metaver = 2 WHERE id = ?", m.fotocamera, m.lat, m.lon, luogo, m.data ?: 0L, id)
    }

    /** foto (e fotogrammi) di cui non sono ancora stati letti i metadati: (id, percorso, video_id) */
    fun senzaMeta(): List<Triple<Long, String, Long>> {
        val l = ArrayList<Triple<Long, String, Long>>()
        q("SELECT f.id, IFNULL(v.percorso, f.percorso), f.video_id FROM foto f LEFT JOIN video v ON v.id = f.video_id AND f.video_id > 0 WHERE f.metaver < 2") {
            l += Triple(it.getLong(1), it.getString(2), it.getLong(3))
        }
        return l
    }

    // ------------------------------------------------------------ zone

    fun zone(): HashMap<Long, Zone> {
        val m = HashMap<Long, Zone>()
        q("SELECT foto_id, dati FROM zona") { r -> Zone.daBlob(r.getBytes(2))?.let { m[r.getLong(1)] = it } }
        return m
    }

    /** foto con vettore CLIP ma senza zone: (id, file da leggere) */
    fun senzaZone(): List<Pair<Long, String>> {
        val l = ArrayList<Pair<Long, String>>()
        q("SELECT f.id, f.percorso, f.video_id FROM foto f LEFT JOIN zona z ON z.foto_id = f.id WHERE z.foto_id IS NULL AND f.clip IS NOT NULL AND length(f.clip) > 0 ORDER BY f.data DESC") {
            val id = it.getLong(1); l += id to (if (it.getLong(3) > 0) Percorsi.fotogramma(id).absolutePath else it.getString(2))
        }
        return l
    }

    fun salvaZone(id: Long, z: Zone?) { u("INSERT OR REPLACE INTO zona(foto_id, dati) VALUES (?, ?)", id, z?.blob() ?: ByteArray(0)) }
    fun contaZone() = n("SELECT COUNT(*) FROM zona WHERE length(dati) > 0").toInt()

    class EsempioZona(val id: Long, val filtro: Long, val foto: Long, val l: Float, val t: Float, val r: Float, val b: Float, val giusto: Boolean, val vettore: FloatArray)

    fun esempiZona(filtro: Long): List<EsempioZona> {
        val out = ArrayList<EsempioZona>()
        q("SELECT id, filtro_id, foto_id, l, t, r, b, giusto, vettore FROM esempio_zona WHERE filtro_id = ? ORDER BY id", filtro) { x ->
            out += EsempioZona(x.getLong(1), x.getLong(2), x.getLong(3), x.getFloat(4), x.getFloat(5), x.getFloat(6), x.getFloat(7), x.getInt(8) == 1, x.getBytes(9).toFloats())
        }
        return out
    }

    fun nuovoEsempioZona(filtro: Long, foto: Long, l: Float, t: Float, r: Float, b: Float, giusto: Boolean, v: FloatArray) =
        ins("INSERT INTO esempio_zona(filtro_id, foto_id, l, t, r, b, giusto, vettore) VALUES (?,?,?,?,?,?,?,?)", filtro, foto, l, t, r, b, giusto, v.toBlob())

    fun eliminaEsempiZona(filtro: Long) = u("DELETE FROM esempio_zona WHERE filtro_id = ?", filtro)

    fun salvaClip(id: Long, clip: FloatArray?, etichette: Map<String, Int>) {
        // senza vettore (file illeggibile) si salva un vettore vuoto per non riprovare ogni volta
        u("UPDATE foto SET clip = ?, etichette = ? WHERE id = ?", (clip ?: FloatArray(0)).toBlob(), etichette.entries.joinToString(";") { "${it.key}:${it.value}" }, id)
    }

    fun caricaPersone(): List<Persona> {
        val out = ArrayList<Persona>()
        q("SELECT p.id, p.nome, p.foto, p.nascosta, v.id, v.foto_id, p.nascita, p.sesso, p.cerchie, p.social FROM persona p LEFT JOIN volto v ON v.id = p.copertina ORDER BY (p.nome IS NULL OR p.nome = ''), p.foto DESC") { r ->
            out += Persona(r.getLong(1), r.getString(2)?.takeIf { it.isNotBlank() }, r.getInt(3), r.getInt(4) == 1, r.getLong(5), r.getLong(6), r.getString(7)?.takeIf { it.isNotBlank() }, r.floatN(8), cerchieDa(r.getString(9)), r.getString(10)?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList())
        }
        return out
    }

    fun conteggi() = Triple(n("SELECT COUNT(*) FROM foto WHERE video_id = 0").toInt(), n("SELECT COUNT(*) FROM volto WHERE manuale = 0").toInt(),
        n("SELECT COUNT(*) FROM persona WHERE foto >= 2 OR (nome IS NOT NULL AND nome <> '')").toInt())

    fun voltiFoto(fotoId: Long): List<VoltoInfo> {
        val out = ArrayList<VoltoInfo>()
        q("SELECT id, persona_id, l, t, r, b, emb IS NOT NULL, manuale FROM volto WHERE foto_id = ? ORDER BY manuale, l", fotoId) { r ->
            out += VoltoInfo(r.getLong(1), r.getLong(2), r.getFloat(3), r.getFloat(4), r.getFloat(5), r.getFloat(6), r.getInt(7) == 1, r.getInt(8) == 1)
        }
        return out
    }

    fun vettoreVolto(id: Long): FloatArray? { var v: FloatArray? = null; q("SELECT emb FROM volto WHERE id = ? AND emb IS NOT NULL", id) { v = it.getBytes(1).toFloats() }; return v }

    fun centri(): HashMap<Long, FloatArray> {
        val somme = HashMap<Long, FloatArray>()
        q("SELECT persona_id, emb FROM volto WHERE persona_id > 0 AND emb IS NOT NULL") { r ->
            val e = r.getBytes(2).toFloats()
            val s = somme.getOrPut(r.getLong(1)) { FloatArray(e.size) }
            for (i in e.indices) s[i] += e[i]
        }
        somme.values.forEach { normalizza(it) }
        return somme
    }

    fun vettoriFotoPersona(fotoIds: List<Long>, personaId: Long): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        for (f in fotoIds) q("SELECT emb FROM volto WHERE foto_id = ? AND persona_id = ? AND emb IS NOT NULL", f, personaId) { out += it.getBytes(1).toFloats() }
        return out
    }

    // ------------------------------------------------------------ persone

    fun salvaRiferimenti(personaId: Long, campioni: List<FloatArray>) = tx {
        u("DELETE FROM riferimento WHERE persona_id = ?", personaId)
        for (c in campioni) ins("INSERT INTO riferimento(persona_id, emb) VALUES (?, ?)", personaId, c.toBlob())
    }

    fun riferimenti(): HashMap<Long, MutableList<FloatArray>> {
        val m = HashMap<Long, MutableList<FloatArray>>()
        q("SELECT persona_id, emb FROM riferimento") { m.getOrPut(it.getLong(1)) { mutableListOf() }.add(it.getBytes(2).toFloats()) }
        return m
    }

    fun ricontaInterno() {
        // un video conta una volta sola, anche se la persona compare in molti suoi fotogrammi
        u("UPDATE persona SET foto = (SELECT COUNT(DISTINCT CASE WHEN f.video_id > 0 THEN -f.video_id ELSE f.id END) FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.persona_id = persona.id)")
        u("UPDATE persona SET copertina = (SELECT id FROM volto WHERE persona_id = persona.id ORDER BY manuale, area DESC LIMIT 1) WHERE copertina IS NULL OR copertina NOT IN (SELECT id FROM volto WHERE persona_id = persona.id)")
        u("DELETE FROM persona WHERE foto = 0 AND (nome IS NULL OR nome = '')")
    }

    // ------------------------------------------------------------ proposte e verifica dei volti di una persona

    class Proposta(val voltoId: Long, val fotoId: Long, val percorso: String, val sim: Float, val gruppo: Long, val scartato: Boolean = false)
    @Volatile var totaleProposte = 0

    private fun proposteDa(sim: Map<Long, Float>, scartati: Set<Long> = emptySet()): List<Proposta> {
        if (sim.isEmpty()) return emptyList()
        val out = ArrayList<Proposta>()
        q("SELECT v.id, v.foto_id, f.percorso, v.persona_id FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.id IN (${sim.keys.joinToString(",")})") {
            val id = it.getLong(1); val p = it.getLong(4)
            out += Proposta(id, it.getLong(2), it.getString(3), sim[id] ?: 0f, p, id in scartati || p == ESCLUSO)
        }
        return out
    }

    /** Volti non assegnati o in gruppi senza nome che somigliano a [personaId], dal più simile */
    fun proposte(personaId: Long, minimo: Float, massimo: Int, conScartati: Boolean): List<Proposta> {
        val centro = centri()[personaId] ?: return emptyList()
        val nominate = HashSet<Long>(); q("SELECT id FROM persona WHERE nome IS NOT NULL AND nome <> ''") { nominate += it.getLong(1) }
        val rifiutati = HashSet<Long>(); q("SELECT volto_id FROM rifiuto WHERE persona_id = ?", personaId) { rifiutati += it.getLong(1) }
        val migliori = java.util.PriorityQueue<Pair<Float, Long>>(compareBy { it.first }); var tot = 0
        q("SELECT id, emb, persona_id FROM volto WHERE emb IS NOT NULL AND persona_id >= ? AND persona_id <> ?", if (conScartati) ESCLUSO else 0L, personaId) {
            val id = it.getLong(1); val p = it.getLong(3)
            if (p in nominate || (!conScartati && id in rifiutati)) return@q
            val s = dot(centro, it.getBytes(2).toFloats())
            if (s < minimo) return@q
            tot++; migliori.add(s to id); if (migliori.size > massimo) migliori.poll()
        }
        totaleProposte = tot
        return proposteDa(migliori.associate { it.second to it.first }, rifiutati).sortedByDescending { it.sim }
    }

    /** Volti di [personaId] che somigliano poco al gruppo (centro dal 70% più coerente), dal meno simile */
    fun dubbi(personaId: Long, massimo: Float, quanti: Int, ancheConfermati: Boolean): List<Proposta> {
        val ids = ArrayList<Long>(); val v = ArrayList<FloatArray>()
        q("SELECT id, emb FROM volto WHERE persona_id = ? AND emb IS NOT NULL", personaId) { ids += it.getLong(1); v += it.getBytes(2).toFloats() }
        if (v.size < 3) { totaleProposte = 0; return emptyList() }
        val dim = v[0].size
        fun centro(scelti: List<Int>): FloatArray { val m = FloatArray(dim); for (i in scelti) if (v[i].size == dim) for (k in 0 until dim) m[k] += v[i][k]; normalizza(m); return m }
        var c = centro(v.indices.toList())
        repeat(2) { c = centro(v.indices.sortedByDescending { if (v[it].size == dim) dot(c, v[it]) else -1f }.take(maxOf(2, v.size * 7 / 10))) }
        val conf = HashSet<Long>(); if (!ancheConfermati) q("SELECT volto_id FROM confermato WHERE persona_id = ?", personaId) { conf += it.getLong(1) }
        val sospetti = v.indices.filter { ids[it] !in conf && v[it].size == dim }.map { ids[it] to dot(c, v[it]) }.filter { it.second < massimo }.sortedBy { it.second }
        totaleProposte = sospetti.size
        return proposteDa(sospetti.take(quanti).toMap()).sortedBy { it.sim }
    }

    /** Volti fuori dai gruppi: [tipi] 0 = mai raggruppati, 1 = tolti a mano, 2 = soli in un gruppo; per somiglianza a [rif] o dal più grande */
    private fun doveCategorie(tipi: Set<Int>): String? {
        val cond = ArrayList<String>()
        if (0 in tipi) cond += "v.persona_id = 0"
        if (1 in tipi) cond += "v.persona_id = $ESCLUSO"
        if (2 in tipi) cond += "v.persona_id IN (SELECT id FROM persona WHERE nome IS NULL OR nome = '')"
        if (cond.isEmpty()) return null
        return "(" + cond.joinToString(" OR ") + ") AND v.emb IS NOT NULL AND f.video_id = 0"
    }

    private fun doveSetaccio(s: Setaccio, arg: MutableList<Any?>): String {
        val c = ArrayList<String>()
        val leggibile = "(v.area >= 0.003 OR v.sesso IS NOT NULL OR v.eta_min IS NOT NULL)"
        when (s.sesso) {
            "donna" -> c += "$leggibile AND IFNULL(v.sesso, v.maschio) < 0.4"
            "uomo" -> c += "$leggibile AND IFNULL(v.sesso, v.maschio) > 0.6"
        }
        s.etaMin?.let { c += "$leggibile AND IFNULL(v.eta_max, v.eta) >= $it" }
        s.etaMax?.let { c += "$leggibile AND IFNULL(v.eta_min, v.eta) <= $it" }
        if (s.capelli.isNotEmpty()) { c += "v.capelli IN (${s.capelli.joinToString(",") { "?" }})"; arg.addAll(s.capelli) }
        if (s.abiti.isNotEmpty()) { c += "v.abiti IN (${s.abiti.joinToString(",") { "?" }})"; arg.addAll(s.abiti) }
        if (s.capi.isNotEmpty()) { c += "v.capo IN (${s.capi.joinToString(",") { "?" }})"; arg.addAll(s.capi) }
        s.disco?.let { c += "f.cartella = ?"; arg += it }
        s.album?.let { c += "f.album = ?"; arg += it }
        when (s.gps) { true -> c += "f.lat IS NOT NULL"; false -> c += "f.lat IS NULL"; null -> {} }
        s.luogo?.let { c += "f.luogo = $it" }
        for (a in s.accessori) { c += "(';' || IFNULL(f.etichette, '')) LIKE ?"; arg += "%;$a:%" }
        if (s.nitidi) c += "v.area >= 0.006"
        s.daAnno?.let { c += "f.data >= ${java.util.GregorianCalendar(it, 0, 1).timeInMillis}" }
        s.aAnno?.let { c += "f.data < ${java.util.GregorianCalendar(it + 1, 0, 1).timeInMillis}" }
        return if (c.isEmpty()) "" else " AND " + c.joinToString(" AND ")
    }

    class OpzioniSetaccio(val dischi: List<Pair<String, Int>>, val album: List<Pair<String, Int>>, val luoghi: List<Pair<Int, Int>>,
                          val capelli: List<Pair<String, Int>>, val abiti: List<Pair<String, Int>>, val capi: List<Pair<String, Int>>,
                          val accessori: List<Pair<String, Int>>, val anni: IntRange?)

    fun opzioniSetaccio(tipi: Set<Int>, disco: String?): OpzioniSetaccio? {
        val base = doveCategorie(tipi) ?: return null
        val da = "FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $base"
        fun conta(col: String, extra: String = "", vararg a: Any?): List<Pair<String, Int>> {
            val l = ArrayList<Pair<String, Int>>()
            q("SELECT $col, COUNT(*) $da $extra GROUP BY 1 ORDER BY 2 DESC LIMIT 120", *a) { r -> r.getString(1)?.takeIf { it.isNotBlank() }?.let { l += it to r.getInt(2) } }
            return l
        }
        val dischi = conta("f.cartella", "AND f.cartella IS NOT NULL")
        val album = if (disco == null) conta("f.album") else conta("f.album", "AND f.cartella = ?", disco)
        val luoghi = ArrayList<Pair<Int, Int>>()
        q("SELECT f.luogo, COUNT(*) $da AND f.luogo <> 0 GROUP BY 1 ORDER BY 2 DESC LIMIT 60") { luoghi += it.getInt(1) to it.getInt(2) }
        val capelli = conta("v.capelli", "AND v.capelli IS NOT NULL")
        val abiti = conta("v.abiti", "AND v.abiti IS NOT NULL")
        val capi = conta("v.capo", "AND v.capo IS NOT NULL")
        val acc = HashMap<String, Int>()
        q("SELECT f.etichette $da AND f.etichette IS NOT NULL") { r ->
            val e = r.getString(1) ?: return@q
            for (k in ACCESSORI.keys) if (e.startsWith("$k:") || e.contains(";$k:")) acc[k] = (acc[k] ?: 0) + 1
        }
        var anni: IntRange? = null
        q("SELECT MIN(f.data), MAX(f.data) $da AND f.data > 0") { r ->
            val a = r.getLong(1); val b = r.getLong(2)
            if (a > 0) { val y = { ms: Long -> java.util.Calendar.getInstance().apply { timeInMillis = ms }.get(java.util.Calendar.YEAR) }; anni = y(a)..y(b) }
        }
        return OpzioniSetaccio(dischi, album, luoghi, capelli, abiti, capi, acc.entries.sortedByDescending { it.value }.map { it.key to it.value }, anni)
    }

    fun fuoriGruppi(tipi: Set<Int>, rif: Long?, quanti: Int, setaccio: Setaccio = Setaccio()): List<Proposta> {
        val base = doveCategorie(tipi) ?: run { totaleProposte = 0; return emptyList() }
        val arg = ArrayList<Any?>()
        val dove = base + doveSetaccio(setaccio, arg)
        val da = "FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $dove"
        val a = arg.toTypedArray()
        var centro: FloatArray? = null
        if (rif != null) q("SELECT emb FROM volto WHERE id = ? AND emb IS NOT NULL", rif) { centro = it.getBytes(1).toFloats() }
        val c = centro
        if (c == null) {
            var n = 0; q("SELECT COUNT(*) $da", *a) { n = it.getInt(1) }; totaleProposte = n
            val ids = LinkedHashMap<Long, Float>(); q("SELECT v.id $da ORDER BY v.area DESC LIMIT $quanti", *a) { ids[it.getLong(1)] = 0f }
            val per = proposteDa(ids).associateBy { it.voltoId }
            return ids.keys.mapNotNull { per[it] }
        }
        val migliori = java.util.PriorityQueue<Pair<Float, Long>>(compareBy { it.first }); var tot = 0
        q("SELECT v.id, v.emb $da", *a) { tot++; migliori.add(dot(c, it.getBytes(2).toFloats()) to it.getLong(1)); if (migliori.size > quanti) migliori.poll() }
        totaleProposte = tot
        return proposteDa(migliori.associate { it.second to it.first }).sortedByDescending { it.sim }
    }

    fun rifiuta(voltoId: Long, personaId: Long) = u("INSERT OR IGNORE INTO rifiuto(volto_id, persona_id) VALUES (?, ?)", voltoId, personaId)
    fun confermaVolti(volti: List<Long>, personaId: Long) = tx { for (x in volti) u("INSERT OR IGNORE INTO confermato(volto_id, persona_id) VALUES (?, ?)", x, personaId) }

    /** Conferma volti proposti in una persona (annulla eventuali scarti precedenti) */
    fun assegnaVolti(volti: List<Long>, personaId: Long) = tx {
        for (x in volti) { u("UPDATE volto SET persona_id = ? WHERE id = ?", personaId, x); u("DELETE FROM rifiuto WHERE volto_id = ? AND persona_id = ?", x, personaId) }
        ricontaInterno()
    }

    /** Volti che non sono di [daRifiutare]: in [personaId] o in una nuova persona [nuovoNome] */
    fun spostaVolti(volti: List<Long>, personaId: Long?, nuovoNome: String?, daRifiutare: Long) = tx {
        val dest = personaId ?: ins("INSERT INTO persona(nome, copertina) VALUES (?, ?)", nuovoNome!!.trim(), volti.first())
        for (x in volti) { u("UPDATE volto SET persona_id = ? WHERE id = ?", dest, x); rifiuta(x, daRifiutare) }
        ricontaInterno()
    }

    /** Toglie volti dalla persona (tornano liberi) e ricorda che non sono suoi */
    fun togliVolti(volti: List<Long>, personaId: Long) = tx {
        for (x in volti) { u("UPDATE volto SET persona_id = 0 WHERE id = ? AND persona_id = ?", x, personaId); rifiuta(x, personaId) }
        ricontaInterno()
    }

    // ------------------------------------------------------------ età e attributi

    /** versione del calcolo degli attributi dei volti (età mediata, abiti dal busto) */
    const val ATTRVER = 2   // 2 = anche sesso con seconda opinione CLIP
    fun impostaNascita(personaId: Long, nascita: String?) = u("UPDATE persona SET nascita = ? WHERE id = ?", nascita?.trim()?.ifBlank { null }, personaId)
    /** foto che rappresenta la persona: un suo volto, oppure il volto più grande della persona in una foto */
    fun impostaCopertina(personaId: Long, voltoId: Long) = u("UPDATE persona SET copertina = ? WHERE id = ?", voltoId, personaId)
    fun copertinaDaFoto(personaId: Long, fotoId: Long) =
        u("UPDATE persona SET copertina = (SELECT id FROM volto WHERE foto_id = ? AND persona_id = ? ORDER BY manuale, area DESC LIMIT 1) WHERE id = ? " +
            "AND EXISTS (SELECT 1 FROM volto WHERE foto_id = ? AND persona_id = ?)", fotoId, personaId, personaId, fotoId, personaId)

    // ------------------------------------------------------------ impronte (foto spostate o copiate)

    fun fotoPerImpronta(impronta: Long, tranne: String): Long? {
        if (impronta == 0L) return null
        var r: Long? = null
        q("SELECT id FROM foto WHERE impronta = ? AND percorso <> ? AND video_id = 0 LIMIT 1", impronta, tranne) { r = it.getLong(1) }
        return r
    }

    /** impronte per cartella: (foto, con impronta) */
    fun impronte(): Map<String, Pair<Int, Int>> {
        val m = HashMap<String, Pair<Int, Int>>()
        q("SELECT IFNULL(cartella, ''), COUNT(*), SUM(CASE WHEN IFNULL(impronta, 0) <> 0 THEN 1 ELSE 0 END) FROM foto WHERE video_id = 0 GROUP BY IFNULL(cartella, '')") {
            m[it.getString(1)] = it.getInt(2) to it.getInt(3)
        }
        return m
    }

    fun salvaImpronta(id: Long, impronta: Long) = u("UPDATE foto SET impronta = ? WHERE id = ?", impronta, id)

    fun senzaImpronta(): List<Pair<Long, String>> {
        val l = ArrayList<Pair<Long, String>>()
        q("SELECT id, percorso FROM foto WHERE IFNULL(impronta, 0) = 0 AND video_id = 0") { l += it.getLong(1) to it.getString(2) }
        return l
    }

    private fun colonne(t: String): List<String> { val l = ArrayList<String>(); q("PRAGMA table_info($t)") { l += it.getString(2) }; return l }

    /**
     * Copia l'analisi della foto [da] (volti con persone, etichette, testo, ricerca libera, metadati, correzioni) sul file [f]
     * trovato in un altro posto con la stessa impronta: nessuna rianalisi, il file non viene toccato.
     */
    fun copiaAnalisi(da: Long, f: File, cartella: String, impronta: Long): Long = tx {
        val propri = mapOf<String, Any?>("percorso" to f.absolutePath, "cartella" to cartella, "nome" to f.name, "album" to (f.parentFile?.name ?: ""),
            "modificata" to f.lastModified(), "dimensione" to f.length(), "impronta" to impronta)
        val cf = colonne("foto").filter { it != "id" }
        u("DELETE FROM foto WHERE percorso = ?", f.absolutePath)
        val nuovo = ins("INSERT INTO foto(${cf.joinToString(",")}) SELECT ${cf.joinToString(",") { if (it in propri) "?" else it }} FROM foto WHERE id = ?",
            *(cf.filter { it in propri }.map { propri[it] } + da).toTypedArray())
        val cv = colonne("volto").filter { it != "id" }
        val vecchi = ArrayList<Long>(); q("SELECT id FROM volto WHERE foto_id = ? ORDER BY id", da) { vecchi += it.getLong(1) }
        for (v in vecchi) {
            val n = ins("INSERT INTO volto(${cv.joinToString(",")}) SELECT ${cv.joinToString(",") { if (it == "foto_id") "?" else it }} FROM volto WHERE id = ?", nuovo, v)
            runCatching { Percorsi.volto(v).takeIf { it.exists() }?.copyTo(Percorsi.volto(n), true) }
        }
        runCatching { u("INSERT OR REPLACE INTO zona(foto_id, dati) SELECT ?, dati FROM zona WHERE foto_id = ?", nuovo, da) }
        runCatching { Percorsi.miniatura(da).takeIf { it.exists() }?.copyTo(Percorsi.miniatura(nuovo), true) }
        nuovo
    }

    fun impostaSocial(personaId: Long, social: List<String>) {
        val v = social.map { it.trim() }.filter { it.isNotEmpty() }
        u("UPDATE persona SET social = ? WHERE id = ?", v.takeIf { it.isNotEmpty() }?.joinToString("\n"), personaId)
    }

    fun impostaCerchie(personaId: Long, cerchie: Collection<String>) {
        val v = cerchie.map { it.trim().replace("|", "/") }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
        u("UPDATE persona SET cerchie = ? WHERE id = ?", v.takeIf { it.isNotEmpty() }?.joinToString("|"), personaId)
    }
    /** rinomina un gruppo in tutte le persone; con [nuovo] null lo toglie a tutti */
    fun rinominaCerchia(vecchio: String, nuovo: String?) {
        val righe = ArrayList<Pair<Long, List<String>>>()
        q("SELECT id, cerchie FROM persona WHERE cerchie IS NOT NULL") { righe += it.getLong(1) to cerchieDa(it.getString(2)) }
        for ((id, l) in righe) if (vecchio in l) impostaCerchie(id, l.map { if (it == vecchio) nuovo ?: "" else it })
    }
    fun membriCerchia(cerchia: String, dentro: Set<Long>, persone: List<Persona>) {
        for (p in persone) {
            val ha = cerchia in p.cerchie
            if (p.id in dentro && !ha) impostaCerchie(p.id, p.cerchie + cerchia)
            else if (p.id !in dentro && ha) impostaCerchie(p.id, p.cerchie - cerchia)
        }
    }

    fun impostaSesso(personaId: Long, maschio: Float?) = u("UPDATE persona SET sesso = ? WHERE id = ?", maschio, personaId)
    fun impostaSessoVolto(voltoId: Long, maschio: Float?) = u("UPDATE volto SET sesso = ? WHERE id = ?", maschio, voltoId)
    fun sessoVolto(voltoId: Long): Float? { var r: Float? = null; q("SELECT sesso FROM volto WHERE id = ? AND sesso IS NOT NULL", voltoId) { r = it.getFloat(1) }; return r }

    /** foto di una persona di cui non è ancora stata letta la data di scatto: (id, percorso, video_id) */
    fun senzaMetaDi(personaId: Long): List<Triple<Long, String, Long>> {
        val l = ArrayList<Triple<Long, String, Long>>()
        q("SELECT DISTINCT f.id, IFNULL(v.percorso, f.percorso), f.video_id FROM foto f JOIN volto x ON x.foto_id = f.id LEFT JOIN video v ON v.id = f.video_id AND f.video_id > 0 " +
            "WHERE x.persona_id = ? AND f.metaver < 2", personaId) { l += Triple(it.getLong(1), it.getString(2), it.getLong(3)) }
        return l
    }

    fun impostaEtaVolto(voltoId: Long, min: Float?, max: Float?) = u("UPDATE volto SET eta_min = ?, eta_max = ? WHERE id = ?", min, max, voltoId)
    fun etaVolto(voltoId: Long): Pair<Float, Float>? {
        var r: Pair<Float, Float>? = null
        q("SELECT eta_min, eta_max FROM volto WHERE id = ? AND eta_min IS NOT NULL AND eta_max IS NOT NULL", voltoId) { r = it.getFloat(1) to it.getFloat(2) }
        return r
    }

    /** foto con volti analizzate con il calcolo precedente degli attributi: (id, percorso) */
    fun senzaAttr(): List<Pair<Long, String>> {
        val l = ArrayList<Pair<Long, String>>()
        u("UPDATE foto SET attrver = $ATTRVER WHERE attrver < $ATTRVER AND (volti = 0 OR video_id > 0)")
        q("SELECT id, percorso FROM foto WHERE attrver < $ATTRVER AND volti > 0 AND video_id = 0 ORDER BY data DESC") { l += it.getLong(1) to it.getString(2) }
        return l
    }

    fun riquadriVolti(fotoId: Long): List<Pair<Long, FloatArray>> {
        val l = ArrayList<Pair<Long, FloatArray>>()
        q("SELECT id, l, t, r, b FROM volto WHERE foto_id = ? AND manuale = 0", fotoId) { l += it.getLong(1) to floatArrayOf(it.getFloat(2), it.getFloat(3), it.getFloat(4), it.getFloat(5)) }
        return l
    }

    fun aggiornaAttr(fotoId: Long, attr: List<Pair<Long, Attributi?>>) = tx {
        for ((id, a) in attr) if (a != null) u("UPDATE volto SET eta = ?, maschio = ?, capelli = ?, abiti = ?, capo = ? WHERE id = ?", a.eta, a.maschio, a.capelli, a.abiti, a.capo, id)
        u("UPDATE foto SET attrver = $ATTRVER WHERE id = ?", fotoId)
    }

    fun rinomina(id: Long, nome: String) { u("UPDATE persona SET nome = ? WHERE id = ?", nome.trim().ifBlank { null }, id) }
    fun nascondi(id: Long, s: Boolean) { u("UPDATE persona SET nascosta = ? WHERE id = ?", s, id) }

    fun unisci(dest: Long, src: Long) = tx {
        var nomeSrc: String? = null; var nomeDest: String? = null; var uidSrc: String? = null
        q("SELECT id, nome, uid FROM persona WHERE id IN (?, ?)", dest, src) { if (it.getLong(1) == src) { nomeSrc = it.getString(2); uidSrc = it.getString(3) } else nomeDest = it.getString(2) }
        u("UPDATE volto SET persona_id = ? WHERE persona_id = ?", dest, src)
        u("UPDATE riferimento SET persona_id = ? WHERE persona_id = ?", dest, src)
        if (nomeDest.isNullOrBlank() && !nomeSrc.isNullOrBlank()) u("UPDATE persona SET nome = ? WHERE id = ?", nomeSrc, dest)
        if (uidSrc != null) u("UPDATE persona SET uid = ? WHERE id = ? AND (uid IS NULL OR uid = '')", uidSrc, dest)
        u("DELETE FROM persona WHERE id = ?", src)
        ricontaInterno()
    }

    fun escludi(fotoId: Long, personaId: Long) = tx {
        u("DELETE FROM volto WHERE foto_id = ? AND persona_id = ? AND manuale = 1", fotoId, personaId)
        u("UPDATE volto SET persona_id = ? WHERE foto_id = ? AND persona_id = ?", ESCLUSO, fotoId, personaId)
        ricontaInterno()
    }

    fun assegnaVolto(voltoId: Long, personaId: Long) = tx { u("UPDATE volto SET persona_id = ? WHERE id = ?", personaId, voltoId); ricontaInterno() }

    fun nuovaPersona(nome: String): Long = ins("INSERT INTO persona(nome) VALUES (?)", nome.trim())

    fun nuovaPersonaDaVolto(voltoId: Long, nome: String) = tx {
        val id = nuovaPersona(nome)
        u("UPDATE volto SET persona_id = ? WHERE id = ?", id, voltoId); u("UPDATE persona SET copertina = ? WHERE id = ?", voltoId, id)
        ricontaInterno()
    }

    private fun inserisciManuale(fotoId: Long, personaId: Long) {
        ins("INSERT INTO volto(foto_id, l, t, r, b, area, persona_id, manuale) VALUES (?, 0.05, 0.05, 0.95, 0.95, 0, ?, 1)", fotoId, personaId)
    }

    fun associa(fotoIds: List<Long>, personaId: Long): Int = tx {
        var k = 0
        for (f in fotoIds) if (n("SELECT COUNT(*) FROM volto WHERE foto_id = ? AND persona_id = ?", f, personaId) == 0L) { inserisciManuale(f, personaId); k++ }
        ricontaInterno(); k
    }

    fun rimuoviVolto(voltoId: Long) = tx { u("DELETE FROM volto WHERE id = ?", voltoId); ricontaInterno() }

    fun spostaFoto(fotoIds: List<Long>, da: Long, a: Long) = tx {
        for (f in fotoIds) {
            if (n("SELECT COUNT(*) FROM volto WHERE foto_id = ? AND persona_id = ?", f, a) > 0)
                u("DELETE FROM volto WHERE foto_id = ? AND persona_id = ? AND manuale = 1", f, da)
            u("UPDATE volto SET persona_id = ? WHERE foto_id = ? AND persona_id = ?", a, f, da)
        }
        ricontaInterno()
    }

    fun etichetteManuali(fotoId: Long, manuali: List<String>, rimosse: Set<String>) {
        u("UPDATE foto SET manuali = ?, rimosse = ? WHERE id = ?",
            manuali.map { it.replace(";", ",").trim() }.filter { it.isNotEmpty() }.distinct().joinToString(";"), rimosse.joinToString(";"), fotoId)
    }

    fun azzera() = tx {
        u("DELETE FROM volto"); u("DELETE FROM foto"); u("DELETE FROM persona"); u("DELETE FROM riferimento"); u("DELETE FROM video"); u("DELETE FROM zona")
        Percorsi.miniature.listFiles()?.forEach { it.delete() }; Percorsi.volti.listFiles()?.forEach { it.delete() }
        Percorsi.fotogrammi.listFiles()?.forEach { it.delete() }
    }
}


fun cerchieDa(s: String?): List<String> = s?.split('|')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()


/** Filtri del setaccio dei volti senza nome (null / vuoto = qualsiasi) */
data class Setaccio(
    val sesso: String? = null,
    val etaMin: Int? = null, val etaMax: Int? = null,
    val capelli: Set<String> = emptySet(),
    val abiti: Set<String> = emptySet(),
    /** tipo di capo (riconosciuto sul PC) */
    val capi: Set<String> = emptySet(),
    /** URI della cartella esterna; "" = galleria del telefono */
    val disco: String? = null,
    val album: String? = null,
    val gps: Boolean? = null,
    val luogo: Int? = null,
    /** etichette della foto (chiavi inglesi di ML Kit), vedi [ACCESSORI] */
    val accessori: Set<String> = emptySet(),
    /** solo volti grandi e nitidi */
    val nitidi: Boolean = false,
    val daAnno: Int? = null, val aAnno: Int? = null,
) {
    val attivi get() = listOf(sesso != null, etaMin != null || etaMax != null, capelli.isNotEmpty(), abiti.isNotEmpty(), capi.isNotEmpty(), disco != null, album != null,
        gps != null, luogo != null, accessori.isNotEmpty(), nitidi, daAnno != null || aAnno != null).count { it }
}

/** accessori e capi riconoscibili dalle etichette della foto (sono della foto intera, non del singolo volto) */
val ACCESSORI = linkedMapOf(
    "Sunglasses" to "occhiali da sole", "Glasses" to "occhiali", "Goggles" to "occhialini/maschera", "Hat" to "cappello", "Cap" to "cappellino",
    "Beanie" to "berretto", "Helmet" to "casco", "Scarf" to "sciarpa", "Tie" to "cravatta", "Bow tie" to "papillon", "Jewelry" to "gioielli",
    "Necklace" to "collana", "Earrings" to "orecchini", "Watch" to "orologio", "Handbag" to "borsetta", "Bag" to "borsa", "Backpack" to "zaino",
    "Headphones" to "cuffie", "Umbrella" to "ombrello", "Mask" to "mascherina", "Veil" to "velo", "Tattoo" to "tatuaggio", "Swimwear" to "costume da bagno",
    "Bikini" to "bikini", "Suit" to "abito/completo", "Uniform" to "divisa", "Jacket" to "giacca", "Dress" to "vestito",
)
