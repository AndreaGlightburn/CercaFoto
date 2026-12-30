package eu.iz2oii.cercafoto

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.MediaStore
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** Foto indicizzata, in forma leggera per la ricerca in memoria. */
/** Attributi stimati di un volto (età, sesso apparente, colore capelli e abiti) */
data class VoltoAttr(val persona: Long, val eta: Float, val maschio: Float, val capelli: String?, val abiti: String?, val area: Float = 1f,
                     val etaMin: Float = eta, val etaMax: Float = eta, val fonte: Int = Eta.MODELLO, val id: Long = 0, val capo: String? = null) {
    /** Volto abbastanza grande (circa 70 px su 1280) perché età e sesso siano attendibili, oppure età corretta (nascita, fascia a mano, coerenza) */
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
    val testo: String,          // testo letto, normalizzato (minuscolo, senza accenti)
    /** non tenuto in memoria (raddoppiava il peso del testo): il visore lo legge dal database con [Db.testoFoto] */
    val testoOriginale: String = "",
    val persone: Set<Long>,
    val colori: Map<String, Int> = emptyMap(),
    val attr: List<VoltoAttr> = emptyList(),
    val uri: Uri = uriFoto(id),
    val cartella: String? = null,   // null = galleria di Android, altrimenti URI della cartella esterna
    val manuali: List<String> = emptyList(),   // etichette aggiunte a mano (testo libero)
    val rimosse: Set<String> = emptySet(),     // etichette automatiche tolte a mano (nomi EN)
    /** fotogrammi dei video: uri del filmato, istante (ms) e durata; uri = immagine del fotogramma salvata dall'app */
    val video: Uri? = null,
    val tempo: Long = 0,
    val durata: Long = 0,
    /** nei risultati raggruppati: tutti i fotogrammi dello stesso video rappresentati da questa voce */
    val momenti: List<Long> = emptyList(),
    /** metadati: fotocamera, posizione GPS e località più vicina (id GeoNames, 0 = nessuna) */
    val fotocamera: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val luogo: Int = 0,
    /** quante copie uguali (unite da te) rappresenta questa foto */
    val copie: Int = 0,
) {
    val testoManuali: String = if (manuali.isEmpty()) "" else Testo.normalizza(manuali.joinToString(" "))
    val isVideo get() = video != null
}

fun tempoVideo(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

data class Persona(
    val id: Long,
    val nome: String?,
    val foto: Int,
    val nascosta: Boolean,
    val coverVolto: Long,
    val coverFoto: Long,
    val l: Float, val t: Float, val r: Float, val b: Float,
    val coverUri: Uri,
    val nascita: String? = null,
    val sesso: Float? = null,
    /** gruppi scelti a mano (Famiglia, Ufficio, un social…): una persona può stare in più gruppi */
    val cerchie: List<String> = emptyList(),
    /** profili social (indirizzo o @nome), scritti a mano */
    val social: List<String> = emptyList(),
)

/** Un volto di una foto, per il visore */
data class VoltoInfo(val id: Long, val persona: Long, val l: Float, val t: Float, val r: Float, val b: Float, val conVettore: Boolean, val manuale: Boolean = false)

fun uriFoto(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

fun FloatArray.toBlob(): ByteArray {
    val bb = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (v in this) bb.putFloat(v)
    return bb.array()
}

fun ByteArray.toFloats(): FloatArray {
    val bb = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(size / 4) { bb.getFloat() }
}

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "indice.db", null, 18) {
    /** immagini dei fotogrammi dei video (nella memoria privata dell'app) */
    val cartellaFotogrammi = java.io.File(ctx.filesDir, "fotogrammi").apply { mkdirs() }
    fun fileFotogramma(id: Long) = java.io.File(cartellaFotogrammi, "${-id}.jpg")

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(ctx.applicationContext).also { inst = it }
        }
        const val ESCLUSO = -2L
        /** volti delle foto unite come copie: ignorati da gruppi, conteggi e proposte */
        const val COPIA = -3L
        /** non è un volto (animale, oggetto, disegno…): escluso da gruppi, conteggi, filtri e setaccio */
        const val NON_VOLTO = -4L
        /** 3 = età media di più letture e abiti dal busto */
        const val VERSIONE = 3

        fun uriDi(id: Long, s: String?): Uri = if (s.isNullOrEmpty()) uriFoto(id) else Uri.parse(s)

        fun codificaColori(m: Map<String, Int>) = m.entries.joinToString(";") { "${it.key}:${it.value}" }
        fun decodifica(s: String?): Map<String, Int> {
            val m = HashMap<String, Int>()
            s?.split(';')?.forEach { x ->
                val i = x.lastIndexOf(':')
                if (i > 0) m[x.substring(0, i)] = x.substring(i + 1).toIntOrNull() ?: 0
            }
            return m
        }
    }

    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE foto(id INTEGER PRIMARY KEY, data INTEGER, modificata INTEGER, nome TEXT, album TEXT, etichette TEXT, volti INTEGER, sorriso REAL, testo TEXT)")
        db.execSQL("CREATE TABLE volto(id INTEGER PRIMARY KEY AUTOINCREMENT, foto_id INTEGER, l REAL, t REAL, r REAL, b REAL, area REAL, emb BLOB, persona_id INTEGER DEFAULT 0)")
        db.execSQL("CREATE INDEX volto_foto ON volto(foto_id)")
        db.execSQL("CREATE INDEX volto_persona ON volto(persona_id)")
        db.execSQL("CREATE TABLE persona(id INTEGER PRIMARY KEY AUTOINCREMENT, nome TEXT, copertina INTEGER, foto INTEGER DEFAULT 0, nascosta INTEGER DEFAULT 0)")
        onUpgrade(db, 1, 18)
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) {
            db.execSQL("ALTER TABLE foto ADD COLUMN colori TEXT")
            db.execSQL("ALTER TABLE foto ADD COLUMN versione INTEGER DEFAULT 1")
            db.execSQL("ALTER TABLE volto ADD COLUMN eta REAL")
            db.execSQL("ALTER TABLE volto ADD COLUMN maschio REAL")
            db.execSQL("ALTER TABLE volto ADD COLUMN capelli TEXT")
            db.execSQL("ALTER TABLE volto ADD COLUMN abiti TEXT")
            db.execSQL("ALTER TABLE foto ADD COLUMN uri TEXT")
            db.execSQL("ALTER TABLE foto ADD COLUMN cartella TEXT")
            db.execSQL("ALTER TABLE foto ADD COLUMN manuali TEXT")
            db.execSQL("ALTER TABLE foto ADD COLUMN rimosse TEXT")
        }
        if (o < 3) {
            // associazioni foto-persona fatte a mano, senza volto visibile
            db.execSQL("ALTER TABLE volto ADD COLUMN manuale INTEGER DEFAULT 0")
        }
        if (o < 5) runCatching { db.execSQL("ALTER TABLE foto ADD COLUMN volume TEXT") }
        if (o < 6) {
            // campioni dei volti importati dall'altro dispositivo (riferimento per le persone con nome)
            db.execSQL("CREATE TABLE IF NOT EXISTS riferimento(persona_id INTEGER, emb BLOB)")
            db.execSQL("CREATE INDEX IF NOT EXISTS riferimento_persona ON riferimento(persona_id)")
        }
        if (o < 8) {
            // metadati: fotocamera, GPS, località
            for (col in listOf("fotocamera TEXT", "lat REAL", "lon REAL", "luogo INTEGER DEFAULT 0", "metaver INTEGER DEFAULT 0"))
                runCatching { db.execSQL("ALTER TABLE foto ADD COLUMN $col") }
        }
        if (o < 7) {
            // video: ogni fotogramma chiave è una riga di foto con video_id e tempo
            runCatching { db.execSQL("ALTER TABLE foto ADD COLUMN video_id INTEGER DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE foto ADD COLUMN tempo INTEGER DEFAULT 0") }
            db.execSQL("CREATE TABLE IF NOT EXISTS video(id INTEGER PRIMARY KEY, uri TEXT, nome TEXT, album TEXT, data INTEGER, modificata INTEGER, durata INTEGER, cartella TEXT, volume TEXT, fotogrammi INTEGER DEFAULT 0)")
            db.execSQL("CREATE INDEX IF NOT EXISTS foto_video ON foto(video_id)")
        }
        if (o < 9) {
            // età coerenti: fascia a mano per volto, data di nascita della persona, data di scatto letta dai metadati
            for (col in listOf("eta_min REAL", "eta_max REAL", "capo TEXT")) runCatching { db.execSQL("ALTER TABLE volto ADD COLUMN $col") }
            runCatching { db.execSQL("ALTER TABLE foto ADD COLUMN data_exif INTEGER DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE persona ADD COLUMN nascita TEXT") }
        }
        // persona del volto prima che la sua foto venisse unita come doppione (per non perderla e poterla ripristinare)
        // cosa è, quando non è un volto (cane, gatto, statua…)
        if (o < 18) runCatching { db.execSQL("ALTER TABLE volto ADD COLUMN cosa TEXT") }
        if (o < 17) runCatching { db.execSQL("ALTER TABLE persona ADD COLUMN social TEXT") }
        if (o < 16) runCatching { db.execSQL("ALTER TABLE volto ADD COLUMN prima INTEGER DEFAULT 0") }
        if (o < 15) runCatching { db.execSQL("ALTER TABLE persona ADD COLUMN cerchie TEXT") }
        if (o < 14) {
            // volti confermati a mano in una persona: la verifica dei dubbi non li ripropone
            db.execSQL("CREATE TABLE IF NOT EXISTS confermato(volto_id INTEGER, persona_id INTEGER, PRIMARY KEY(volto_id, persona_id))")
        }
        if (o < 13) {
            // impronta del file (dimensione + inizio + fine): riconosce una foto spostata o copiata altrove senza rianalizzarla
            runCatching { db.execSQL("ALTER TABLE foto ADD COLUMN impronta INTEGER DEFAULT 0") }
            db.execSQL("CREATE INDEX IF NOT EXISTS foto_impronta ON foto(impronta)")
        }
        if (o < 12) {
            // foto uguali unite a mano: la copia resta sul disco ma nell'app conta solo la principale
            runCatching { db.execSQL("ALTER TABLE foto ADD COLUMN copia_di INTEGER DEFAULT 0") }
            db.execSQL("CREATE TABLE IF NOT EXISTS diversi(a INTEGER, b INTEGER, PRIMARY KEY(a, b))")
        }
        if (o < 11) {
            // volti indicati come «non è questa persona»: non vengono più proposti né raggruppati con lei
            db.execSQL("CREATE TABLE IF NOT EXISTS rifiuto(volto_id INTEGER, persona_id INTEGER, PRIMARY KEY(volto_id, persona_id))")
        }
        if (o < 10) {
            // sesso indicato a mano per volto e per persona
            runCatching { db.execSQL("ALTER TABLE volto ADD COLUMN sesso REAL") }
            runCatching { db.execSQL("ALTER TABLE persona ADD COLUMN sesso REAL") }
        }
        if (o < 4) {
            // scambio con l'app Windows: identificativo stabile delle persone e impronta dei file
            db.execSQL("ALTER TABLE persona ADD COLUMN uid TEXT")
            db.execSQL("ALTER TABLE foto ADD COLUMN sha TEXT")
        }
    }

    /** Foto analizzate con una versione precedente: mancano colori e attributi dei volti */
    fun daCompletare(): List<Pair<Long, Uri>> {
        val out = ArrayList<Pair<Long, Uri>>()
        // dalla versione 2 alla 3 cambiano solo gli attributi dei volti: le foto senza volti sono già a posto
        writableDatabase.execSQL("UPDATE foto SET versione = $VERSIONE WHERE versione = 2 AND (volti = 0 OR video_id <> 0)")
        readableDatabase.rawQuery("SELECT id, uri FROM foto WHERE versione < $VERSIONE AND video_id = 0 ORDER BY data DESC", null).use { c ->
            while (c.moveToNext()) out += c.getLong(0) to uriDi(c.getLong(0), c.getString(1))
        }
        return out
    }

    /** Completa il volume delle foto indicizzate prima che venisse salvato */
    fun completaVolumi(galleria: List<MediaFoto>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("UPDATE foto SET volume = ? WHERE id = ? AND volume IS NULL")
            for (m in galleria) if (m.volume != null) { st.bindString(1, m.volume); st.bindLong(2, m.id); st.executeUpdateDelete() }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** id -> volume della galleria (memoria interna / scheda SD) */
    fun volumi(): HashMap<Long, String> {
        val m = HashMap<Long, String>()
        readableDatabase.rawQuery("SELECT id, volume FROM foto WHERE cartella IS NULL AND volume IS NOT NULL", null).use { c ->
            while (c.moveToNext()) m[c.getLong(0)] = c.getString(1)
        }
        return m
    }

    /** id -> cartella (solo foto di cartelle esterne) */
    fun fotoEsterne(): HashMap<Long, String> {
        val m = HashMap<Long, String>()
        readableDatabase.rawQuery("SELECT id, cartella FROM foto WHERE cartella IS NOT NULL", null).use { c ->
            while (c.moveToNext()) m[c.getLong(0)] = c.getString(1)
        }
        return m
    }

    class Box(val id: Long, val l: Float, val t: Float, val r: Float, val b: Float)

    fun voltiDi(fotoId: Long): List<Box> {
        val out = ArrayList<Box>()
        readableDatabase.rawQuery("SELECT id, l, t, r, b FROM volto WHERE foto_id = ? AND manuale = 0", arrayOf(fotoId.toString())).use { c ->
            while (c.moveToNext()) out += Box(c.getLong(0), c.getFloat(1), c.getFloat(2), c.getFloat(3), c.getFloat(4))
        }
        return out
    }

    fun completa(fotoId: Long, colori: Map<String, Int>?, attr: List<Pair<Long, Analizzatore.Attributi>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.update("foto", ContentValues().apply {
                colori?.let { put("colori", codificaColori(it)) }
                put("versione", VERSIONE)
            }, "id=?", arrayOf(fotoId.toString()))
            for ((id, a) in attr) db.update("volto", a.valori(), "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** id -> data modifica, per sapere cosa è già indicizzato */
    fun modifiche(): HashMap<Long, Long> {
        val m = HashMap<Long, Long>()
        readableDatabase.rawQuery("SELECT id, modificata FROM foto WHERE video_id = 0", null).use { c ->
            while (c.moveToNext()) m[c.getLong(0)] = c.getLong(1)
        }
        return m
    }

    fun rimuovi(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                db.delete("volto", "foto_id=?", arrayOf(id.toString()))
                db.delete("foto", "id=?", arrayOf(id.toString()))
                if (id < 0) fileFotogramma(id).delete()
            }
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // ------------------------------------------------------------ metadati

    fun salvaMeta(id: Long, m: Metadati.Meta) {
        val luogo = if (m.lat != null && m.lon != null) Luoghi.vicino(m.lat, m.lon) else 0
        writableDatabase.update("foto", ContentValues().apply {
            put("fotocamera", m.fotocamera); if (m.lat != null) put("lat", m.lat) else putNull("lat"); if (m.lon != null) put("lon", m.lon) else putNull("lon")
            put("luogo", luogo); put("data_exif", m.data ?: 0L); put("metaver", 2)
        }, "id=?", arrayOf(id.toString()))
    }

    class SenzaMeta(val id: Long, val uri: Uri, val cartella: String?, val video: Uri?)

    fun senzaMeta(): List<SenzaMeta> {
        val l = ArrayList<SenzaMeta>()
        readableDatabase.rawQuery("SELECT f.id, f.uri, f.cartella, v.uri FROM foto f LEFT JOIN video v ON v.id = f.video_id AND f.video_id <> 0 WHERE f.metaver < 2", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                l += SenzaMeta(id, c.getString(1)?.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) } ?: uriFoto(id), c.getString(2), c.getString(3)?.let { Uri.parse(it) })
            }
        }
        return l
    }

    fun aggiornaDopoMetadati(id: Long, data: Long?, modificata: Long?) {
        writableDatabase.update("foto", ContentValues().apply { data?.let { put("data", it) }; modificata?.let { put("modificata", it) } }, "id=?", arrayOf(id.toString()))
    }

    // ------------------------------------------------------------ video

    class StatoVideo(val id: Long, val modificata: Long, val cartella: String?, val volume: String?)

    fun statiVideo(): HashMap<Long, StatoVideo> {
        val m = HashMap<Long, StatoVideo>()
        readableDatabase.rawQuery("SELECT id, modificata, cartella, volume FROM video", null).use { c ->
            while (c.moveToNext()) m[c.getLong(0)] = StatoVideo(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3))
        }
        return m
    }

    fun fotogrammiVideo(videoId: Long): List<Long> {
        val l = ArrayList<Long>()
        readableDatabase.rawQuery("SELECT id FROM foto WHERE video_id = ?", arrayOf(videoId.toString())).use { c -> while (c.moveToNext()) l += c.getLong(0) }
        return l
    }

    fun rimuoviVideo(ids: Collection<Long>) {
        for (v in ids) { rimuovi(fotogrammiVideo(v)); writableDatabase.delete("video", "id=?", arrayOf(v.toString())) }
    }

    /** Crea o aggiorna il video togliendo i fotogrammi precedenti */
    fun salvaVideo(m: MediaFoto, durata: Long) {
        rimuovi(fotogrammiVideo(m.id))
        writableDatabase.insertWithOnConflict("video", null, ContentValues().apply {
            put("id", m.id); put("uri", m.uriEffettivoVideo.toString()); put("nome", m.nome); put("album", m.album)
            put("data", m.data); put("modificata", m.modificata); put("durata", durata)
            put("cartella", m.cartella); put("volume", m.volume); put("fotogrammi", 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun segnaFotogramma(fotoId: Long, videoId: Long, tempo: Long) =
        writableDatabase.update("foto", ContentValues().apply { put("video_id", videoId); put("tempo", tempo) }, "id=?", arrayOf(fotoId.toString()))

    fun chiudiVideo(videoId: Long, n: Int) =
        writableDatabase.update("video", ContentValues().apply { put("fotogrammi", n) }, "id=?", arrayOf(videoId.toString()))

    fun contaVideo(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM video", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun salva(m: MediaFoto, r: Analizzatore.Risultato?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val associate = ArrayList<Long>()
            db.rawQuery("SELECT persona_id FROM volto WHERE foto_id = ? AND manuale = 1", arrayOf(m.id.toString())).use { c ->
                while (c.moveToNext()) associate += c.getLong(0)
            }
            db.delete("volto", "foto_id=?", arrayOf(m.id.toString()))
            for (p in associate) inserisciManuale(db, m.id, p)
            var manuali: String? = null; var rimosse: String? = null
            db.rawQuery("SELECT manuali, rimosse FROM foto WHERE id = ?", arrayOf(m.id.toString())).use { c ->
                if (c.moveToFirst()) { manuali = c.getString(0); rimosse = c.getString(1) }
            }
            val cv = ContentValues().apply {
                put("manuali", manuali); put("rimosse", rimosse)
                put("id", m.id); put("data", r?.dataExif ?: m.data); put("modificata", m.modificata); put("data_exif", r?.dataExif ?: 0L)
                put("uri", m.uri?.toString()); put("cartella", m.cartella); put("volume", m.volume)
                put("nome", m.nome); put("album", m.album)
                put("etichette", r?.etichette?.joinToString(";") { "${it.first}:${it.second}" } ?: "")
                put("volti", r?.volti?.size ?: 0)
                put("sorriso", r?.sorriso ?: 0f)
                put("testo", r?.testo ?: "")
                put("colori", r?.colori?.let { codificaColori(it) } ?: "")
                put("versione", VERSIONE)
            }
            db.insertWithOnConflict("foto", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            r?.volti?.forEach { v ->
                db.insert("volto", null, ContentValues().apply {
                    put("foto_id", m.id); put("l", v.l); put("t", v.t); put("r", v.r); put("b", v.b)
                    put("area", (v.r - v.l) * (v.b - v.t))
                    if (v.emb != null) put("emb", v.emb.toBlob())
                    v.attr?.let { putAll(it.valori()) }
                })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** [soloPersona]: solo le foto di quella persona (per la sua scheda, senza caricare tutto l'elenco) */
    /** [leggero]: del testo letto resta in memoria solo l'inizio (il resto si cerca nel database, vedi [idConTesto]) */
    fun caricaFoto(soloPersona: Long? = null, leggero: Boolean = false): List<FotoIdx> {
        val db = readableDatabase
        val filtro = if (soloPersona == null) "" else " AND f.id IN (SELECT foto_id FROM volto WHERE persona_id = $soloPersona)"
        val pers = HashMap<Long, MutableSet<Long>>()
        val attr = HashMap<Long, MutableList<VoltoAttr>>()
        // età rese coerenti: fascia a mano, data di nascita della persona, data di scatto, mediana delle altre foto
        class Riga(val foto: Long, val id: Long, val persona: Long, val maschio: Float, val capelli: String?, val abiti: String?, val capo: String?, val area: Float)
        val righe = ArrayList<Riga>(); val facce = ArrayList<Eta.Faccia>()
        db.rawQuery("SELECT v.foto_id, v.persona_id, v.eta, v.maschio, v.capelli, v.abiti, v.area, v.id, v.eta_min, v.eta_max, v.capo, f.data, IFNULL(f.data_exif, 0), v.sesso " +
            "FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.persona_id <> $NON_VOLTO$filtro", null).use { c ->
            while (c.moveToNext()) {
                val f = c.getLong(0); val p = c.getLong(1)
                if (p > 0) pers.getOrPut(f) { mutableSetOf() }.add(p)
                val eta = if (c.isNull(2)) null else c.getFloat(2)
                val mn = if (c.isNull(8)) null else c.getFloat(8); val mx = if (c.isNull(9)) null else c.getFloat(9)
                if (eta != null || (mn != null && mx != null)) {
                    righe += Riga(f, c.getLong(7), p, if (c.isNull(3)) 0.5f else c.getFloat(3), c.getString(4), c.getString(5), c.getString(10), c.getFloat(6))
                    facce += Eta.Faccia(p, eta, c.getFloat(6), c.getLong(11), c.getLong(12), mn, mx,
                        if (c.isNull(3)) 0.5f else c.getFloat(3), if (c.isNull(13)) null else c.getFloat(13))
                }
            }
        }
        val nascite = HashMap<Long, Long>()
        db.rawQuery("SELECT id, nascita FROM persona WHERE nascita IS NOT NULL AND nascita <> ''", null).use { c ->
            while (c.moveToNext()) Eta.nascitaMs(c.getString(1))?.let { nascite[c.getLong(0)] = it }
        }
        val sessi = HashMap<Long, Float>()
        db.rawQuery("SELECT id, sesso FROM persona WHERE sesso IS NOT NULL", null).use { c -> while (c.moveToNext()) sessi[c.getLong(0)] = c.getFloat(1) }
        val esiti = Eta.calcola(facce, nascite, sessi)
        for ((i, x) in righe.withIndex()) {
            val e = esiti[i] ?: continue
            attr.getOrPut(x.foto) { mutableListOf() }.add(VoltoAttr(x.persona, e.eta, e.maschio, x.capelli, x.abiti, x.area, e.min, e.max, e.fonte, x.id, x.capo))
        }
        val out = ArrayList<FotoIdx>()
        val copie = HashMap<Long, Int>()
        db.rawQuery("SELECT copia_di, COUNT(*) FROM foto WHERE IFNULL(copia_di, 0) <> 0 GROUP BY copia_di", null).use { c -> while (c.moveToNext()) copie[c.getLong(0)] = c.getInt(1) }
        // stringhe ripetute (cartelle, album, etichette, fotocamere) tenute in memoria una volta sola
        val unico = HashMap<String, String>()
        val uriVideo = HashMap<String, Uri>()
        fun u(s: String?): String = if (s.isNullOrEmpty()) "" else unico.getOrPut(s) { s }
        // "chiave:valore;chiave:valore" letto direttamente in due array (molta meno memoria di una HashMap per foto)
        fun mappa(s: String?, togli: Set<String> = emptySet()): Map<String, Int> {
            if (s.isNullOrEmpty()) return emptyMap()
            var n = 1; for (ch in s) if (ch == ';') n++
            val k = arrayOfNulls<String>(n); val v = IntArray(n); var q = 0
            var i = 0
            while (i < s.length) {
                var j = s.indexOf(';', i); if (j < 0) j = s.length
                val d = s.lastIndexOf(':', j - 1)
                if (d > i) {
                    val chiave = s.substring(i, d)
                    if (chiave !in togli) { k[q] = u(chiave); v[q] = s.substring(d + 1, j).toIntOrNull() ?: 0; q++ }
                }
                i = j + 1
            }
            return if (q == 0) emptyMap() else MappaCompatta(k.copyOf(q).requireNoNulls(), v.copyOf(q))
        }
        db.rawQuery("SELECT f.id, f.data, f.nome, f.album, f.etichette, f.volti, f.sorriso, f.testo, f.colori, f.uri, f.cartella, f.manuali, f.rimosse, v.uri, f.tempo, v.durata, " +
            "f.fotocamera, f.lat, f.lon, f.luogo " +
            "FROM foto f LEFT JOIN video v ON v.id = f.video_id AND f.video_id <> 0 WHERE IFNULL(f.copia_di, 0) = 0$filtro ORDER BY f.data DESC", null).use { c ->
            while (c.moveToNext()) {
                val rimosse = c.getString(12)?.takeIf { it.isNotBlank() }?.split(';')?.filter { it.isNotBlank() }?.map { u(it) }?.toSet() ?: emptySet()
                val et = mappa(c.getString(4), rimosse)
                val testo = (c.getString(7) ?: "").let { if (leggero && it.length > 200) it.substring(0, 200) else it }
                val norm = if (testo.isEmpty()) "" else Testo.normalizza(testo).let { if (leggero && it.length > 80) it.substring(0, 80) else it }.let { if (it == testo) testo else it }
                out += FotoIdx(
                    copie = copie[c.getLong(0)] ?: 0,
                    id = c.getLong(0), data = c.getLong(1), nome = c.getString(2) ?: "",
                    album = u(c.getString(3)), etichette = et, volti = c.getInt(5),
                    sorriso = c.getFloat(6), testo = norm,
                    persone = pers[c.getLong(0)] ?: emptySet(),
                    colori = mappa(c.getString(8)),
                    attr = attr[c.getLong(0)] ?: emptyList(),
                    uri = uriDi(c.getLong(0), c.getString(9)),
                    cartella = c.getString(10)?.let { u(it) },
                    manuali = c.getString(11)?.takeIf { it.isNotBlank() }?.split(';')?.filter { it.isNotBlank() } ?: emptyList(),
                    rimosse = rimosse,
                    video = c.getString(13)?.let { v -> uriVideo.getOrPut(v) { Uri.parse(v) } }, tempo = c.getLong(14), durata = c.getLong(15),
                    fotocamera = u(c.getString(16)), lat = if (c.isNull(17)) null else c.getDouble(17), lon = if (c.isNull(18)) null else c.getDouble(18), luogo = c.getInt(19),
                )
            }
        }
        return out
    }

    fun caricaPersone(): List<Persona> {
        val out = ArrayList<Persona>()
        readableDatabase.rawQuery(
            "SELECT p.id, p.nome, p.foto, p.nascosta, v.id, v.foto_id, v.l, v.t, v.r, v.b, f.uri, p.nascita, p.sesso, p.cerchie, p.social FROM persona p LEFT JOIN volto v ON v.id = p.copertina LEFT JOIN foto f ON f.id = v.foto_id ORDER BY (p.nome IS NULL OR p.nome = ''), p.foto DESC",
            null
        ).use { c ->
            while (c.moveToNext()) out += Persona(
                c.getLong(0), c.getString(1)?.takeIf { it.isNotBlank() }, c.getInt(2), c.getInt(3) == 1,
                c.getLong(4), c.getLong(5), c.getFloat(6), c.getFloat(7), c.getFloat(8), c.getFloat(9),
                uriDi(c.getLong(5), c.getString(10)), c.getString(11)?.takeIf { it.isNotBlank() }, if (c.isNull(12)) null else c.getFloat(12),
                cerchieDa(c.getString(13)),
                c.getString(14)?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
            )
        }
        return out
    }

    fun conteggi(): Triple<Int, Int, Int> {
        val db = readableDatabase
        fun n(q: String) = db.rawQuery(q, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        return Triple(
            n("SELECT COUNT(*) FROM foto WHERE video_id = 0"),
            n("SELECT COUNT(*) FROM volto"),
            n("SELECT COUNT(*) FROM persona WHERE foto >= 2 OR (nome IS NOT NULL AND nome <> '')")
        )
    }

    class StatoVolti(val conNome: Int, val persone: Int, val inGruppi: Int, val gruppi: Int, val liberi: Int, val esclusi: Int)

    /** Quanti volti hanno già un nome e quanti restano da riconoscere */
    fun statoVolti(): StatoVolti {
        val db = readableDatabase
        fun n(q: String) = db.rawQuery(q, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val nominate = "(SELECT id FROM persona WHERE nome IS NOT NULL AND nome <> '')"
        return StatoVolti(
            n("SELECT COUNT(*) FROM volto WHERE persona_id IN $nominate"),
            n("SELECT COUNT(*) FROM persona WHERE nome IS NOT NULL AND nome <> ''"),
            n("SELECT COUNT(*) FROM volto WHERE persona_id > 0 AND persona_id NOT IN $nominate"),
            n("SELECT COUNT(*) FROM persona WHERE (nome IS NULL OR nome = '') AND foto >= 2"),
            n("SELECT COUNT(*) FROM volto WHERE persona_id = 0"),
            n("SELECT COUNT(*) FROM volto WHERE persona_id < 0"),
        )
    }

    /** Foto che contengono almeno un volto non assegnato a una persona con nome (esclusi quelli tolti a mano) */
    fun fotoConVoltiSenzaNome(): List<Pair<Long, Uri>> {
        val out = ArrayList<Pair<Long, Uri>>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT f.id, f.uri FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.manuale = 0 AND v.persona_id <> $ESCLUSO AND " +
                "v.persona_id NOT IN (SELECT id FROM persona WHERE nome IS NOT NULL AND nome <> '') ORDER BY f.data DESC", null
        ).use { c -> while (c.moveToNext()) out += c.getLong(0) to uriDi(c.getLong(0), c.getString(1)) }
        return out
    }

    /**
     * Sostituisce i volti di una foto con quelli di una nuova analisi.
     * Le assegnazioni a persone con nome e le esclusioni manuali passano al nuovo volto nella stessa posizione.
     */
    fun sostituisciVolti(fotoId: Long, volti: List<Analizzatore.Volto>, sorriso: Float) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            class Vecchio(val l: Float, val t: Float, val r: Float, val b: Float, val p: Long)
            val tenere = ArrayList<Vecchio>()
            db.rawQuery(
                "SELECT l, t, r, b, persona_id FROM volto WHERE foto_id = ? AND manuale = 0 AND (persona_id = $ESCLUSO OR persona_id = $NON_VOLTO OR persona_id IN " +
                    "(SELECT id FROM persona WHERE nome IS NOT NULL AND nome <> ''))", arrayOf(fotoId.toString())
            ).use { c -> while (c.moveToNext()) tenere += Vecchio(c.getFloat(0), c.getFloat(1), c.getFloat(2), c.getFloat(3), c.getLong(4)) }
            fun iou(a: Vecchio, v: Analizzatore.Volto): Float {
                val il = max(a.l, v.l); val itop = max(a.t, v.t); val ir = min(a.r, v.r); val ib = min(a.b, v.b)
                val inter = max(0f, ir - il) * max(0f, ib - itop)
                val uni = (a.r - a.l) * (a.b - a.t) + (v.r - v.l) * (v.b - v.t) - inter
                return if (uni > 0f) inter / uni else 0f
            }
            db.delete("volto", "foto_id=? AND manuale = 0", arrayOf(fotoId.toString()))
            val usati = HashSet<Vecchio>()
            for (v in volti) {
                val match = tenere.filter { it !in usati }.maxByOrNull { iou(it, v) }?.takeIf { iou(it, v) >= 0.35f }
                match?.let { usati += it }
                db.insert("volto", null, ContentValues().apply {
                    put("foto_id", fotoId); put("l", v.l); put("t", v.t); put("r", v.r); put("b", v.b)
                    put("area", (v.r - v.l) * (v.b - v.t))
                    if (v.emb != null) put("emb", v.emb.toBlob())
                    v.attr?.let { putAll(it.valori()) }
                    put("persona_id", match?.p ?: 0L)
                })
            }
            // volti con nome non ritrovati dalla nuova analisi: si tengono com'erano
            for (o in tenere) if (o !in usati) db.insert("volto", null, ContentValues().apply {
                put("foto_id", fotoId); put("l", o.l); put("t", o.t); put("r", o.r); put("b", o.b)
                put("area", (o.r - o.l) * (o.b - o.t)); put("persona_id", o.p)
            })
            db.update("foto", ContentValues().apply {
                put("volti", volti.size.coerceAtLeast(tenere.size)); put("sorriso", sorriso)
            }, "id=?", arrayOf(fotoId.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // ------------------------------------------------------------ età

    fun impostaNascita(personaId: Long, nascita: String?) {
        writableDatabase.update("persona", ContentValues().apply { val n = nascita?.trim()?.ifBlank { null }; if (n == null) putNull("nascita") else put("nascita", n) },
            "id=?", arrayOf(personaId.toString()))
    }

    /** foto che rappresenta la persona: un suo volto, oppure il volto più grande della persona in una foto */
    fun impostaCopertina(personaId: Long, voltoId: Long) {
        writableDatabase.execSQL("UPDATE persona SET copertina = ? WHERE id = ?", arrayOf(voltoId, personaId))
    }
    fun copertinaDaFoto(personaId: Long, fotoId: Long) {
        writableDatabase.execSQL("UPDATE persona SET copertina = (SELECT id FROM volto WHERE foto_id = ? AND persona_id = ? ORDER BY manuale, area DESC LIMIT 1) " +
            "WHERE id = ? AND EXISTS (SELECT 1 FROM volto WHERE foto_id = ? AND persona_id = ?)", arrayOf(fotoId, personaId, personaId, fotoId, personaId))
    }

    fun fotoPerCartella(): Map<String, Int> {
        val m = HashMap<String, Int>()
        readableDatabase.rawQuery("SELECT cartella, COUNT(*) FROM foto WHERE cartella IS NOT NULL AND video_id = 0 GROUP BY cartella", null).use { c ->
            while (c.moveToNext()) m[c.getString(0)] = c.getInt(1)
        }
        return m
    }

    /** impronte per cartella: chiave "" = galleria del telefono; valore = (foto, con impronta) */
    fun impronte(): Map<String, Pair<Int, Int>> {
        val m = HashMap<String, Pair<Int, Int>>()
        readableDatabase.rawQuery("SELECT IFNULL(cartella, ''), COUNT(*), SUM(CASE WHEN IFNULL(impronta, 0) <> 0 THEN 1 ELSE 0 END) FROM foto " +
            "WHERE video_id = 0 AND IFNULL(copia_di, 0) = 0 GROUP BY IFNULL(cartella, '')", null).use { c ->
            while (c.moveToNext()) m[c.getString(0)] = c.getInt(1) to c.getInt(2)
        }
        return m
    }

    fun impostaSesso(personaId: Long, maschio: Float?) {
        writableDatabase.update("persona", ContentValues().apply { if (maschio == null) putNull("sesso") else put("sesso", maschio) }, "id=?", arrayOf(personaId.toString()))
    }
    fun impostaSessoVolto(voltoId: Long, maschio: Float?) {
        writableDatabase.update("volto", ContentValues().apply { if (maschio == null) putNull("sesso") else put("sesso", maschio) }, "id=?", arrayOf(voltoId.toString()))
    }
    fun sessoVolto(voltoId: Long): Float? =
        readableDatabase.rawQuery("SELECT sesso FROM volto WHERE id = ? AND sesso IS NOT NULL", arrayOf(voltoId.toString())).use { c -> if (c.moveToFirst()) c.getFloat(0) else null }

    /** foto di una persona senza data di scatto letta */
    fun senzaMetaDi(personaId: Long): List<SenzaMeta> {
        val l = ArrayList<SenzaMeta>()
        readableDatabase.rawQuery("SELECT DISTINCT f.id, f.uri, f.cartella, v.uri FROM foto f JOIN volto x ON x.foto_id = f.id " +
            "LEFT JOIN video v ON v.id = f.video_id AND f.video_id <> 0 WHERE x.persona_id = ? AND f.metaver < 2", arrayOf(personaId.toString())).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                l += SenzaMeta(id, c.getString(1)?.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) } ?: uriFoto(id), c.getString(2), c.getString(3)?.let { Uri.parse(it) })
            }
        }
        return l
    }

    fun impostaEtaVolto(voltoId: Long, min: Float?, max: Float?) {
        writableDatabase.update("volto", ContentValues().apply {
            if (min == null || max == null) { putNull("eta_min"); putNull("eta_max") } else { put("eta_min", min); put("eta_max", max) }
        }, "id=?", arrayOf(voltoId.toString()))
    }

    fun etaVolto(voltoId: Long): Pair<Float, Float>? =
        readableDatabase.rawQuery("SELECT eta_min, eta_max FROM volto WHERE id = ? AND eta_min IS NOT NULL AND eta_max IS NOT NULL", arrayOf(voltoId.toString())).use { c ->
            if (c.moveToFirst()) c.getFloat(0) to c.getFloat(1) else null
        }

    fun voltiFoto(fotoId: Long): List<VoltoInfo> {
        val out = ArrayList<VoltoInfo>()
        readableDatabase.rawQuery("SELECT id, persona_id, l, t, r, b, emb IS NOT NULL, manuale FROM volto WHERE foto_id = ? AND persona_id <> $NON_VOLTO ORDER BY manuale, l", arrayOf(fotoId.toString())).use { c ->
            while (c.moveToNext()) out += VoltoInfo(c.getLong(0), c.getLong(1), c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getInt(6) == 1, c.getInt(7) == 1)
        }
        return out
    }

    fun vettoreVolto(voltoId: Long): FloatArray? =
        readableDatabase.rawQuery("SELECT emb FROM volto WHERE id = ?", arrayOf(voltoId.toString())).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getBlob(0).toFloats() else null
        }

    /** Assegna un singolo volto a una persona (o ESCLUSO per toglierlo da ogni gruppo) */
    fun assegnaVolto(voltoId: Long, personaId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.update("volto", ContentValues().apply { put("persona_id", personaId) }, "id=?", arrayOf(voltoId.toString()))
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    class Proposta(val voltoId: Long, val fotoId: Long, val uri: Uri, val l: Float, val t: Float, val r: Float, val b: Float, val sim: Float, val gruppo: Long,
                   val scartato: Boolean = false) {
        /** false = la foto sta su un'unità esterna non collegata ora (la miniatura c'è solo se già vista) */
        var raggiungibile = true
    }

    /**
     * Volti che potrebbero essere di [personaId]: non ancora assegnati o in gruppi senza nome, mai rifiutati per lei,
     * ordinati per somiglianza al centro della persona.
     */
    fun proposte(personaId: Long, minimo: Float, massimo: Int = 80, conScartati: Boolean = false): List<Proposta> {
        val centro = centri()[personaId] ?: return emptyList()
        val nominate = HashSet<Long>()
        readableDatabase.rawQuery("SELECT id FROM persona WHERE nome IS NOT NULL AND nome <> ''", null).use { c -> while (c.moveToNext()) nominate += c.getLong(0) }
        val rifiutati = HashSet<Long>()
        readableDatabase.rawQuery("SELECT volto_id FROM rifiuto WHERE persona_id = ?", arrayOf(personaId.toString())).use { c -> while (c.moveToNext()) rifiutati += c.getLong(0) }
        val migliori = java.util.PriorityQueue<Pair<Float, Long>>(compareBy { it.first })
        var totale = 0
        // con [conScartati] tornano anche i volti scartati per lei (✗) e quelli tolti da ogni gruppo
        val minP = if (conScartati) ESCLUSO else 0L
        readableDatabase.rawQuery("SELECT id, emb, persona_id FROM volto WHERE emb IS NOT NULL AND persona_id >= ? AND persona_id <> ?", arrayOf(minP.toString(), personaId.toString())).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0); val p = c.getLong(2)
                if (p in nominate || (!conScartati && id in rifiutati)) continue
                val s = dot(centro, c.getBlob(1).toFloats())
                if (s < minimo) continue
                totale++
                migliori.add(s to id); if (migliori.size > massimo) migliori.poll()
            }
        }
        totaleProposte = totale
        if (migliori.isEmpty()) return emptyList()
        val sim = migliori.associate { it.second to it.first }
        val out = ArrayList<Proposta>()
        readableDatabase.rawQuery("SELECT v.id, v.foto_id, f.uri, v.l, v.t, v.r, v.b, v.persona_id FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.id IN (${sim.keys.joinToString(",")})", null).use { c ->
            while (c.moveToNext()) out += Proposta(c.getLong(0), c.getLong(1), uriDi(c.getLong(1), c.getString(2)),
                c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6), sim[c.getLong(0)] ?: 0f, c.getLong(7),
                c.getLong(0) in rifiutati || c.getLong(7) == ESCLUSO)
        }
        return out.sortedByDescending { it.sim }
    }

    /**
     * Volti di [personaId] che somigliano poco al resto del gruppo (aggiunte sbagliate, raggruppamento troppo largo),
     * dal meno simile. Il centro si calcola tenendo solo il 70% dei volti più coerenti, così gli intrusi non lo spostano.
     * [massimo]: somiglianza oltre la quale un volto non è più considerato dubbio.
     */
    fun dubbi(personaId: Long, massimo: Float, quanti: Int = 80, ancheConfermati: Boolean = false): List<Proposta> {
        val ids = ArrayList<Long>(); val vett = ArrayList<FloatArray>()
        readableDatabase.rawQuery("SELECT id, emb FROM volto WHERE persona_id = ? AND emb IS NOT NULL", arrayOf(personaId.toString())).use { c ->
            while (c.moveToNext()) { ids += c.getLong(0); vett += c.getBlob(1).toFloats() }
        }
        if (vett.size < 3) { totaleProposte = 0; return emptyList() }
        val dim = vett[0].size
        fun centro(scelti: List<Int>): FloatArray {
            val m = FloatArray(dim)
            for (i in scelti) { val v = vett[i]; if (v.size == dim) for (k in 0 until dim) m[k] += v[k] }
            var n = 0f; for (x in m) n += x * x
            val inv = if (n > 0f) 1f / kotlin.math.sqrt(n) else 0f
            for (k in 0 until dim) m[k] *= inv
            return m
        }
        var c = centro(vett.indices.toList())
        repeat(2) {
            val ordine = vett.indices.sortedByDescending { if (vett[it].size == dim) dot(c, vett[it]) else -1f }
            c = centro(ordine.take(maxOf(2, vett.size * 7 / 10)))
        }
        val confermati = HashSet<Long>()
        if (!ancheConfermati) readableDatabase.rawQuery("SELECT volto_id FROM confermato WHERE persona_id = ?", arrayOf(personaId.toString())).use { q ->
            while (q.moveToNext()) confermati += q.getLong(0)
        }
        val sospetti = vett.indices.filter { ids[it] !in confermati && vett[it].size == dim }.map { ids[it] to dot(c, vett[it]) }
            .filter { it.second < massimo }.sortedBy { it.second }
        totaleProposte = sospetti.size
        val scelti = sospetti.take(quanti)
        if (scelti.isEmpty()) return emptyList()
        val sim = scelti.toMap()
        val out = ArrayList<Proposta>()
        readableDatabase.rawQuery("SELECT v.id, v.foto_id, f.uri, v.l, v.t, v.r, v.b FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.id IN (${sim.keys.joinToString(",")})", null).use { q ->
            while (q.moveToNext()) out += Proposta(q.getLong(0), q.getLong(1), uriDi(q.getLong(1), q.getString(2)),
                q.getFloat(3), q.getFloat(4), q.getFloat(5), q.getFloat(6), sim[q.getLong(0)] ?: 0f, personaId)
        }
        return out.sortedBy { it.sim }
    }

    /**
     * Volti fuori dai gruppi: [tipo] 0 = mai raggruppati (liberi), 1 = tolti dai gruppi a mano, 2 = soli in un gruppo senza nome.
     * Con [rif] (un volto) li ordina per somiglianza a quello; altrimenti dal più grande (più leggibile).
     */
    /** categorie del setaccio: 0 = mai raggruppati, 1 = tolti a mano, 2 = in gruppi senza nome */
    private fun doveCategorie(tipi: Set<Int>): String? {
        val cond = ArrayList<String>()
        if (0 in tipi) cond += "v.persona_id = 0"
        if (1 in tipi) cond += "v.persona_id = $ESCLUSO"
        if (2 in tipi) cond += "v.persona_id IN (SELECT id FROM persona WHERE nome IS NULL OR nome = '')"
        if (3 in tipi) cond += "v.persona_id = $NON_VOLTO"
        if (cond.isEmpty()) return null
        return "(" + cond.joinToString(" OR ") + ") AND v.emb IS NOT NULL AND IFNULL(f.copia_di, 0) = 0 AND f.video_id = 0"
    }

    /** condizioni SQL del setaccio (i valori di testo vanno come parametri, nell'ordine) */
    private fun doveSetaccio(s: Setaccio, arg: MutableList<String>): String {
        val c = ArrayList<String>()
        // sesso ed età solo su volti abbastanza grandi, o corretti a mano
        val leggibile = "(v.area >= 0.003 OR v.sesso IS NOT NULL OR v.eta_min IS NOT NULL)"
        when (s.sesso) {
            "donna" -> c += "$leggibile AND IFNULL(v.sesso, v.maschio) < 0.4"
            "uomo" -> c += "$leggibile AND IFNULL(v.sesso, v.maschio) > 0.6"
        }
        s.etaMin?.let { c += "$leggibile AND IFNULL(v.eta_max, v.eta) >= $it" }
        s.etaMax?.let { c += "$leggibile AND IFNULL(v.eta_min, v.eta) <= $it" }
        if (s.capelli.isNotEmpty()) { c += "v.capelli IN (${s.capelli.joinToString(",") { "?" }})"; arg += s.capelli }
        if (s.abiti.isNotEmpty()) { c += "v.abiti IN (${s.abiti.joinToString(",") { "?" }})"; arg += s.abiti }
        if (s.capi.isNotEmpty()) { c += "v.capo IN (${s.capi.joinToString(",") { "?" }})"; arg += s.capi }
        s.disco?.let { if (it.isEmpty()) c += "f.cartella IS NULL" else { c += "f.cartella = ?"; arg += it } }
        s.album?.let { c += "f.album = ?"; arg += it }
        when (s.gps) { true -> c += "f.lat IS NOT NULL"; false -> c += "f.lat IS NULL"; null -> {} }
        s.luogo?.let { c += "f.luogo = $it" }
        for (a in s.accessori) { c += "(';' || IFNULL(f.etichette, '')) LIKE ?"; arg += "%;$a:%" }
        if (s.nitidi) c += "v.area >= 0.006"
        s.daAnno?.let { c += "f.data >= ${java.util.GregorianCalendar(it, 0, 1).timeInMillis}" }
        s.aAnno?.let { c += "f.data < ${java.util.GregorianCalendar(it + 1, 0, 1).timeInMillis}" }
        return if (c.isEmpty()) "" else " AND " + c.joinToString(" AND ")
    }

    /** Valori presenti tra i volti delle categorie scelte, per i filtri del setaccio (con quanti volti ciascuno) */
    class OpzioniSetaccio(val dischi: List<Pair<String, Int>>, val album: List<Pair<String, Int>>, val luoghi: List<Pair<Int, Int>>,
                          val capelli: List<Pair<String, Int>>, val abiti: List<Pair<String, Int>>, val capi: List<Pair<String, Int>>, val accessori: List<Pair<String, Int>>, val anni: IntRange?)

    fun opzioniSetaccio(tipi: Set<Int>, disco: String?): OpzioniSetaccio? {
        val base = doveCategorie(tipi) ?: return null
        val r = readableDatabase
        fun <T> conta(col: String, extra: String = "", arg: Array<String>? = null, leggi: (android.database.Cursor) -> T?): List<Pair<T, Int>> {
            val l = ArrayList<Pair<T, Int>>()
            r.rawQuery("SELECT $col, COUNT(*) FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $base $extra GROUP BY 1 ORDER BY 2 DESC LIMIT 120", arg).use { c ->
                while (c.moveToNext()) leggi(c)?.let { l += it to c.getInt(1) }
            }
            return l
        }
        val dischi = conta("IFNULL(f.cartella, '')") { it.getString(0) }
        val album = if (disco == null) conta("f.album") { it.getString(0)?.takeIf { s -> s.isNotBlank() } }
            else if (disco.isEmpty()) conta("f.album", "AND f.cartella IS NULL") { it.getString(0)?.takeIf { s -> s.isNotBlank() } }
            else conta("f.album", "AND f.cartella = ?", arrayOf(disco)) { it.getString(0)?.takeIf { s -> s.isNotBlank() } }
        val luoghi = conta("f.luogo", "AND f.luogo <> 0") { it.getInt(0) }
        val capelli = conta("v.capelli", "AND v.capelli IS NOT NULL") { it.getString(0) }
        val abiti = conta("v.abiti", "AND v.abiti IS NOT NULL") { it.getString(0) }
        val capi = conta("v.capo", "AND v.capo IS NOT NULL") { it.getString(0) }
        val acc = HashMap<String, Int>()
        r.rawQuery("SELECT f.etichette FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $base AND f.etichette IS NOT NULL", null).use { c ->
            while (c.moveToNext()) { val e = c.getString(0) ?: continue; for (k in ACCESSORI.keys) if (e.startsWith("$k:") || e.contains(";$k:")) acc[k] = (acc[k] ?: 0) + 1 }
        }
        var anni: IntRange? = null
        r.rawQuery("SELECT MIN(f.data), MAX(f.data) FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $base AND f.data > 0", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) {
                val y = { ms: Long -> java.util.Calendar.getInstance().apply { timeInMillis = ms }.get(java.util.Calendar.YEAR) }
                anni = y(c.getLong(0))..y(c.getLong(1))
            }
        }
        return OpzioniSetaccio(dischi, album, luoghi, capelli, abiti, capi, acc.entries.sortedByDescending { it.value }.map { it.key to it.value }, anni)
    }

    fun fuoriGruppi(tipi: Set<Int>, rif: Long?, quanti: Int, setaccio: Setaccio = Setaccio()): List<Proposta> {
        val base = doveCategorie(tipi) ?: run { totaleProposte = 0; return emptyList() }
        val argL = ArrayList<String>()
        val dove = base + doveSetaccio(setaccio, argL)
        val arg = argL.toTypedArray().takeIf { it.isNotEmpty() }
        val centro = rif?.let { r -> readableDatabase.rawQuery("SELECT emb FROM volto WHERE id = ?", arrayOf(r.toString())).use { if (it.moveToFirst() && !it.isNull(0)) it.getBlob(0).toFloats() else null } }
        val out = ArrayList<Proposta>()
        if (centro == null) {
            totaleProposte = readableDatabase.rawQuery("SELECT COUNT(*) FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $dove", arg).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            readableDatabase.rawQuery("SELECT v.id, v.foto_id, f.uri, v.l, v.t, v.r, v.b, v.area, v.persona_id FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $dove ORDER BY v.area DESC LIMIT $quanti", arg).use { c ->
                while (c.moveToNext()) out += Proposta(c.getLong(0), c.getLong(1), uriDi(c.getLong(1), c.getString(2)), c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6),
                    0f, c.getLong(8), c.getLong(8) == ESCLUSO)
            }
            return out
        }
        val migliori = java.util.PriorityQueue<Pair<Float, Long>>(compareBy { it.first }); var tot = 0
        readableDatabase.rawQuery("SELECT v.id, v.emb FROM volto v JOIN foto f ON f.id = v.foto_id WHERE $dove", arg).use { c ->
            while (c.moveToNext()) { tot++; migliori.add(dot(centro, c.getBlob(1).toFloats()) to c.getLong(0)); if (migliori.size > quanti) migliori.poll() }
        }
        totaleProposte = tot
        val sim = migliori.associate { it.second to it.first }
        if (sim.isEmpty()) return out
        readableDatabase.rawQuery("SELECT v.id, v.foto_id, f.uri, v.l, v.t, v.r, v.b, v.persona_id FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.id IN (${sim.keys.joinToString(",")})", null).use { c ->
            while (c.moveToNext()) out += Proposta(c.getLong(0), c.getLong(1), uriDi(c.getLong(1), c.getString(2)), c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6),
                sim[c.getLong(0)] ?: 0f, c.getLong(7), c.getLong(7) == ESCLUSO)
        }
        return out.sortedByDescending { it.sim }
    }

    /**
     * Segna i riquadri come «non è un volto»; con [cosa] (es. «cane») la parola si aggiunge alle etichette della foto,
     * così la foto si trova cercando «cane». Il numero di volti della foto scende.
     */
    fun nonVolti(volti: List<Long>, cosa: String?) {
        val db = writableDatabase
        val c0 = cosa?.trim()?.takeIf { it.isNotEmpty() }
        db.beginTransaction()
        try {
            for (v in volti) {
                var foto = 0L; var prima = 0L
                db.rawQuery("SELECT foto_id, persona_id FROM volto WHERE id = ?", arrayOf(v.toString())).use { c -> if (c.moveToFirst()) { foto = c.getLong(0); prima = c.getLong(1) } }
                if (foto == 0L) continue
                db.execSQL("UPDATE volto SET persona_id = $NON_VOLTO, cosa = ? WHERE id = ?", arrayOf<Any?>(c0, v))
                db.execSQL("DELETE FROM rifiuto WHERE volto_id = ?", arrayOf(v))
                if (prima != NON_VOLTO) db.execSQL("UPDATE foto SET volti = MAX(0, volti - 1) WHERE id = ?", arrayOf(foto))
                if (c0 != null) {
                    var man: String? = null
                    db.rawQuery("SELECT manuali FROM foto WHERE id = ?", arrayOf(foto.toString())).use { c -> if (c.moveToFirst()) man = c.getString(0) }
                    val l = man?.split(';')?.filter { it.isNotBlank() }?.toMutableList() ?: mutableListOf()
                    if (l.none { it.equals(c0, true) }) { l += c0; db.execSQL("UPDATE foto SET manuali = ? WHERE id = ?", arrayOf<Any>(l.joinToString(";"), foto)) }
                }
            }
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Torna a considerarli volti (liberi); la parola aggiunta alle etichette resta, si toglie dalle etichette della foto */
    fun ripristinaVolti(volti: List<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (v in volti) {
                db.execSQL("UPDATE foto SET volti = volti + 1 WHERE id = (SELECT foto_id FROM volto WHERE id = ? AND persona_id = $NON_VOLTO)", arrayOf(v))
                db.execSQL("UPDATE volto SET persona_id = 0, cosa = NULL WHERE id = ? AND persona_id = $NON_VOLTO", arrayOf(v))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** che cosa sono i non-volti già segnati (per proporre le stesse parole) */
    fun coseNonVolto(): List<Pair<String, Int>> {
        val l = ArrayList<Pair<String, Int>>()
        readableDatabase.rawQuery("SELECT cosa, COUNT(*) FROM volto WHERE persona_id = $NON_VOLTO AND cosa IS NOT NULL GROUP BY cosa ORDER BY 2 DESC", null).use { c ->
            while (c.moveToNext()) l += c.getString(0) to c.getInt(1)
        }
        return l
    }

    fun confermaVolti(volti: List<Long>, personaId: Long) {
        val db = writableDatabase
        for (v in volti) db.execSQL("INSERT OR IGNORE INTO confermato(volto_id, persona_id) VALUES (?, ?)", arrayOf(v, personaId))
    }

    /** Toglie i volti dalla persona (tornano liberi) e ricorda che non sono suoi */
    fun togliVolti(volti: List<Long>, personaId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (v in volti) {
                db.execSQL("UPDATE volto SET persona_id = 0 WHERE id = ? AND persona_id = ?", arrayOf(v, personaId))
                db.execSQL("INSERT OR IGNORE INTO rifiuto(volto_id, persona_id) VALUES (?, ?)", arrayOf(v, personaId))
            }
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun rifiuta(voltoId: Long, personaId: Long) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO rifiuto(volto_id, persona_id) VALUES (?, ?)", arrayOf(voltoId, personaId))
    }

    /** Conferma più volti in una persona con una sola transazione */
    fun assegnaVolti(volti: List<Long>, personaId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("UPDATE volto SET persona_id = ? WHERE id = ?")
            val rip = db.compileStatement("DELETE FROM rifiuto WHERE volto_id = ? AND persona_id = ?")
            for (v in volti) {
                st.bindLong(1, personaId); st.bindLong(2, v); st.executeUpdateDelete()
                rip.bindLong(1, v); rip.bindLong(2, personaId); rip.executeUpdateDelete()   // ripensamento su uno scartato
            }
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /**
     * Volti proposti per [daRifiutare] ma che sono di un'altra persona: vanno in [personaId] (o in una nuova con [nuovoNome])
     * e non verranno più proposti per [daRifiutare]. Restituisce l'id della persona di destinazione.
     */
    fun spostaProposte(volti: List<Long>, personaId: Long?, nuovoNome: String?, daRifiutare: Long): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val dest = personaId ?: db.insert("persona", null, ContentValues().apply { put("nome", nuovoNome!!.trim()); put("copertina", volti.first()) })
            val st = db.compileStatement("UPDATE volto SET persona_id = ? WHERE id = ?")
            val rif = db.compileStatement("INSERT OR IGNORE INTO rifiuto(volto_id, persona_id) VALUES (?, ?)")
            for (v in volti) {
                st.bindLong(1, dest); st.bindLong(2, v); st.executeUpdateDelete()
                rif.bindLong(1, v); rif.bindLong(2, daRifiutare); rif.executeInsert()
            }
            ricontaInterno(db)
            db.setTransactionSuccessful()
            return dest
        } finally { db.endTransaction() }
    }

    // ------------------------------------------------------------ impronte (foto spostate o copiate)

    /** Una foto già analizzata con la stessa impronta (anche su un disco ora scollegato) */
    fun fotoPerImpronta(impronta: Long, tranne: Long): Long? {
        if (impronta == 0L) return null
        return readableDatabase.rawQuery("SELECT id FROM foto WHERE impronta = ? AND id <> ? AND video_id = 0 AND IFNULL(copia_di, 0) = 0 LIMIT 1",
            arrayOf(impronta.toString(), tranne.toString())).use { if (it.moveToFirst()) it.getLong(0) else null }
    }

    fun salvaImpronta(id: Long, impronta: Long) = writableDatabase.execSQL("UPDATE foto SET impronta = ? WHERE id = ?", arrayOf(impronta, id))

    /** foto senza impronta: (id, uri) */
    fun senzaImpronta(): List<Pair<Long, Uri>> {
        val l = ArrayList<Pair<Long, Uri>>()
        readableDatabase.rawQuery("SELECT id, uri FROM foto WHERE IFNULL(impronta, 0) = 0 AND video_id = 0", null).use { c ->
            while (c.moveToNext()) l += c.getLong(0) to uriDi(c.getLong(0), c.getString(1))
        }
        return l
    }

    private fun colonne(t: String): List<String> = readableDatabase.rawQuery("PRAGMA table_info($t)", null).use { c ->
        val l = ArrayList<String>(); while (c.moveToNext()) l += c.getString(1); l
    }

    /**
     * Copia l'analisi della foto [da] (volti con persone, etichette, testo, colori, metadati, correzioni) sulla foto [m]
     * appena trovata in un altro posto: nessuna rianalisi. Il file non viene toccato.
     */
    fun copiaAnalisi(da: Long, m: MediaFoto, impronta: Long) {
        val db = writableDatabase
        val propri = mapOf("id" to m.id, "modificata" to m.modificata, "uri" to m.uri?.toString(), "cartella" to m.cartella, "volume" to m.volume,
            "nome" to m.nome, "album" to m.album, "impronta" to impronta, "copia_di" to 0L)
        val cf = colonne("foto")
        val sel = cf.joinToString(",") { if (it in propri) "?" else it }
        val arg = cf.filter { it in propri }.map { propri[it] } + da
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM volto WHERE foto_id = ?", arrayOf(m.id))
            db.execSQL("INSERT OR REPLACE INTO foto(${cf.joinToString(",")}) SELECT $sel FROM foto WHERE id = ?", arg.toTypedArray())
            val cv = colonne("volto").filter { it != "id" }
            db.execSQL("INSERT INTO volto(${cv.joinToString(",")}) SELECT ${cv.joinToString(",") { if (it == "foto_id") "?" else it }} FROM volto WHERE foto_id = ?",
                arrayOf(m.id, da))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun riconta() { val db = writableDatabase; db.beginTransaction(); try { ricontaInterno(db); db.setTransactionSuccessful() } finally { db.endTransaction() } }

    // ------------------------------------------------------------ foto doppie (unione solo su scelta dell'utente)

    /** quanti volti superavano la soglia nell'ultima ricerca di proposte (anche oltre quelli mostrati) */
    @Volatile var totaleProposte = 0

    class Doppio(val id: Long, val uri: Uri, val nome: String, val album: String, val cartella: String?, val data: Long, val volti: Int)

    /** Gruppi di possibili doppioni: stessa data di scatto (al secondo) e stessi volti, oppure stesso nome e volti se manca la data */
    fun candidatiDoppi(): List<List<Doppio>> {
        val perChiave = HashMap<String, MutableList<Doppio>>()
        readableDatabase.rawQuery("SELECT id, uri, nome, album, cartella, IFNULL(data_exif, 0), volti, data FROM foto WHERE video_id = 0 AND IFNULL(copia_di, 0) = 0", null).use { c ->
            while (c.moveToNext()) {
                val d = Doppio(c.getLong(0), uriDi(c.getLong(0), c.getString(1)), c.getString(2) ?: "", c.getString(3) ?: "", c.getString(4), c.getLong(7), c.getInt(6))
                val ex = c.getLong(5)
                val k = if (ex > 0) "d${ex / 1000}|${d.volti}" else "n${d.nome.lowercase()}|${d.volti}"
                perChiave.getOrPut(k) { mutableListOf() }.add(d)
            }
        }
        val diversi = HashSet<Long>()
        readableDatabase.rawQuery("SELECT a, b FROM diversi", null).use { c -> while (c.moveToNext()) diversi += c.getLong(0) * 31 + c.getLong(1) }
        return perChiave.values.filter { it.size in 2..12 }.mapNotNull { g ->
            // tolte le coppie già indicate come diverse
            val tenuti = g.filter { a -> g.any { b -> b.id != a.id && (minOf(a.id, b.id) * 31 + maxOf(a.id, b.id)) !in diversi } }
            tenuti.takeIf { it.size >= 2 }
        }
    }

    fun unisciCopie(principale: Long, copie: List<Long>) {
        if (copie.isEmpty()) return
        val db = writableDatabase
        val ids = copie.joinToString(",")
        db.beginTransaction()
        try {
            db.execSQL("UPDATE foto SET copia_di = ? WHERE copia_di IN ($ids)", arrayOf(principale))
            db.execSQL("UPDATE foto SET copia_di = ? WHERE id IN ($ids)", arrayOf(principale))
            // i volti delle copie che erano già di una persona passano allo stesso volto della foto che resta
            // (è la stessa immagine: stesso vettore), così lo spostamento fatto su una copia non si perde
            val nominate = HashSet<Long>()
            db.rawQuery("SELECT id FROM persona WHERE nome IS NOT NULL AND nome <> ''", null).use { c -> while (c.moveToNext()) nominate += c.getLong(0) }
            val principali = ArrayList<Triple<Long, Long, FloatArray>>()
            db.rawQuery("SELECT id, persona_id, emb FROM volto WHERE foto_id = ? AND emb IS NOT NULL", arrayOf(principale.toString())).use { c ->
                while (c.moveToNext()) principali += Triple(c.getLong(0), c.getLong(1), c.getBlob(2).toFloats())
            }
            db.rawQuery("SELECT persona_id, emb FROM volto WHERE foto_id IN ($ids) AND persona_id > 0 AND emb IS NOT NULL", null).use { c ->
                while (c.moveToNext()) {
                    val p = c.getLong(0); val e = c.getBlob(1).toFloats()
                    val m = principali.maxByOrNull { dot(it.third, e) }?.takeIf { dot(it.third, e) > 0.8f } ?: continue
                    val q = m.second
                    if (q != p && (q <= 0 || q !in nominate)) db.execSQL("UPDATE volto SET persona_id = ? WHERE id = ?", arrayOf<Any>(p, m.first))
                }
            }
            db.execSQL("UPDATE volto SET prima = persona_id WHERE foto_id IN ($ids) AND persona_id <> $COPIA")
            db.execSQL("UPDATE volto SET persona_id = $COPIA WHERE foto_id IN ($ids)")
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun separaCopie(principale: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // torna la persona che il volto aveva prima dell'unione (se esiste ancora), altrimenti libero
            db.execSQL("UPDATE volto SET persona_id = CASE WHEN IFNULL(prima, 0) <> 0 AND (prima < 0 OR prima IN (SELECT id FROM persona)) THEN prima ELSE 0 END, prima = 0 " +
                "WHERE persona_id = $COPIA AND foto_id IN (SELECT id FROM foto WHERE copia_di = ?)", arrayOf(principale))
            db.execSQL("UPDATE foto SET copia_di = 0 WHERE copia_di = ?", arrayOf(principale))
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Una copia di una foto: dove si trova e se è quella che conta nell'app */
    class Copia(val id: Long, val uri: Uri, val nome: String, val album: String, val cartella: String?, val data: Long, val volti: Int,
                val principale: Boolean, val unita: Boolean)

    /**
     * Gruppi di file identici per le foto indicate: le copie unite da te (copia_di) e i file con la stessa impronta
     * (stessa dimensione, stesso inizio e fine) anche se non ancora uniti. La chiave è la foto che conta nell'app.
     */
    fun identiche(fotoIds: Collection<Long>): Map<Long, List<Copia>> {
        if (fotoIds.isEmpty()) return emptyMap()
        val r = readableDatabase
        val out = LinkedHashMap<Long, MutableList<Copia>>()
        val impronte = HashMap<Long, Long>()      // impronta → foto principale
        val col = "id, uri, nome, album, cartella, data, volti, IFNULL(copia_di, 0), IFNULL(impronta, 0)"
        fun riga(c: android.database.Cursor, principale: Boolean) = Copia(c.getLong(0), uriDi(c.getLong(0), c.getString(1)), c.getString(2) ?: "", c.getString(3) ?: "",
            c.getString(4), c.getLong(5), c.getInt(6), principale, c.getLong(7) != 0L)
        for (blocco in fotoIds.distinct().chunked(500)) {
            r.rawQuery("SELECT $col FROM foto WHERE id IN (${blocco.joinToString(",")})", null).use { c ->
                while (c.moveToNext()) { out.getOrPut(c.getLong(0)) { mutableListOf() } += riga(c, true); if (c.getLong(8) != 0L) impronte[c.getLong(8)] = c.getLong(0) }
            }
            r.rawQuery("SELECT $col FROM foto WHERE copia_di IN (${blocco.joinToString(",")})", null).use { c ->
                while (c.moveToNext()) out[c.getLong(7)]?.add(riga(c, false))
            }
        }
        for (blocco in impronte.keys.toList().chunked(500)) {
            r.rawQuery("SELECT $col FROM foto WHERE impronta IN (${blocco.joinToString(",")}) AND video_id = 0", null).use { c ->
                while (c.moveToNext()) {
                    val p = impronte[c.getLong(8)] ?: continue
                    val l = out[p] ?: continue
                    if (l.none { it.id == c.getLong(0) }) l += riga(c, false)
                }
            }
        }
        return out
    }

    /** id delle foto (non video, non copie) in cui compare la persona */
    fun fotoIdPersona(personaId: Long): List<Long> {
        val l = ArrayList<Long>()
        readableDatabase.rawQuery("SELECT DISTINCT f.id FROM volto v JOIN foto f ON f.id = v.foto_id WHERE v.persona_id = ? AND f.video_id = 0 AND IFNULL(f.copia_di, 0) = 0 ORDER BY f.data",
            arrayOf(personaId.toString())).use { c -> while (c.moveToNext()) l += c.getLong(0) }
        return l
    }

    fun copieDi(principale: Long): List<Doppio> {
        val l = ArrayList<Doppio>()
        readableDatabase.rawQuery("SELECT id, uri, nome, album, cartella, data, volti FROM foto WHERE copia_di = ?", arrayOf(principale.toString())).use { c ->
            while (c.moveToNext()) l += Doppio(c.getLong(0), uriDi(c.getLong(0), c.getString(1)), c.getString(2) ?: "", c.getString(3) ?: "", c.getString(4), c.getLong(5), c.getInt(6))
        }
        return l
    }

    fun segnaDiversi(ids: List<Long>) {
        val db = writableDatabase
        for (a in ids) for (b in ids) if (a < b) db.execSQL("INSERT OR IGNORE INTO diversi(a, b) VALUES (?, ?)", arrayOf(a, b))
    }

    /** Crea una nuova persona con nome a partire da un volto */
    fun nuovaPersonaDaVolto(voltoId: Long, nome: String): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = db.insert("persona", null, ContentValues().apply { put("nome", nome.trim()); put("copertina", voltoId) })
            db.update("volto", ContentValues().apply { put("persona_id", id) }, "id=?", arrayOf(voltoId.toString()))
            ricontaInterno(db)
            db.setTransactionSuccessful()
            return id
        } finally { db.endTransaction() }
    }

    /** Centro (media normalizzata dei vettori dei volti) di ogni persona */
    fun centri(): HashMap<Long, FloatArray> {
        val somme = HashMap<Long, FloatArray>()
        readableDatabase.rawQuery("SELECT persona_id, emb FROM volto WHERE persona_id > 0 AND emb IS NOT NULL", null).use { c ->
            while (c.moveToNext()) {
                val e = c.getBlob(1).toFloats()
                val s = somme.getOrPut(c.getLong(0)) { FloatArray(e.size) }
                for (i in e.indices) s[i] += e[i]
            }
        }
        somme.values.forEach { normalizza(it) }
        return somme
    }

    fun salvaRiferimenti(personaId: Long, campioni: List<FloatArray>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("riferimento", "persona_id=?", arrayOf(personaId.toString()))
            for (c in campioni) db.insert("riferimento", null, ContentValues().apply { put("persona_id", personaId); put("emb", c.toBlob()) })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun riferimenti(): HashMap<Long, MutableList<FloatArray>> {
        val m = HashMap<Long, MutableList<FloatArray>>()
        readableDatabase.rawQuery("SELECT persona_id, emb FROM riferimento", null).use { c ->
            while (c.moveToNext()) m.getOrPut(c.getLong(0)) { mutableListOf() }.add(c.getBlob(1).toFloats())
        }
        return m
    }

    /** foto il cui testo letto contiene [t] (già minuscolo e senza accenti; LIKE ignora maiuscole) */
    fun idConTesto(t: String): Set<Long> {
        val out = HashSet<Long>()
        val esc = t.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        readableDatabase.rawQuery("SELECT id FROM foto WHERE testo LIKE ? ESCAPE '\\'", arrayOf("%$esc%")).use { c -> while (c.moveToNext()) out += c.getLong(0) }
        return out
    }

    fun testoFoto(id: Long): String =
        readableDatabase.rawQuery("SELECT testo FROM foto WHERE id = ?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getString(0) ?: "" else "" }

    fun impostaSocial(personaId: Long, social: List<String>) {
        val v = social.map { it.trim() }.filter { it.isNotEmpty() }
        writableDatabase.update("persona", ContentValues().apply { if (v.isEmpty()) putNull("social") else put("social", v.joinToString("\n")) }, "id=?", arrayOf(personaId.toString()))
    }

    fun impostaCerchie(personaId: Long, cerchie: Collection<String>) {
        val v = cerchie.map { it.trim().replace("|", "/") }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
        writableDatabase.update("persona", ContentValues().apply { if (v.isEmpty()) putNull("cerchie") else put("cerchie", v.joinToString("|")) }, "id=?", arrayOf(personaId.toString()))
    }
    /** rinomina un gruppo in tutte le persone; con [nuovo] null lo toglie a tutti */
    fun rinominaCerchia(vecchio: String, nuovo: String?) {
        val db = writableDatabase
        val righe = ArrayList<Pair<Long, List<String>>>()
        db.rawQuery("SELECT id, cerchie FROM persona WHERE cerchie IS NOT NULL", null).use { c -> while (c.moveToNext()) righe += c.getLong(0) to cerchieDa(c.getString(1)) }
        db.beginTransaction()
        try {
            for ((id, l) in righe) if (vecchio in l) impostaCerchie(id, l.map { if (it == vecchio) nuovo ?: "" else it })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    /** mette (o toglie) il gruppo a più persone in un colpo */
    fun membriCerchia(cerchia: String, dentro: Set<Long>, persone: List<Persona>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (p in persone) {
                val ha = cerchia in p.cerchie
                if (p.id in dentro && !ha) impostaCerchie(p.id, p.cerchie + cerchia)
                else if (p.id !in dentro && ha) impostaCerchie(p.id, p.cerchie - cerchia)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun rinomina(id: Long, nome: String) {
        writableDatabase.update("persona", ContentValues().apply { put("nome", nome.trim().ifBlank { null }) }, "id=?", arrayOf(id.toString()))
    }

    fun nascondi(id: Long, s: Boolean) {
        writableDatabase.update("persona", ContentValues().apply { put("nascosta", if (s) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }

    /** Sposta tutti i volti di [src] dentro [dest]. */
    fun unisci(dest: Long, src: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var nomeSrc: String? = null
            var nomeDest: String? = null
            db.rawQuery("SELECT id, nome FROM persona WHERE id IN (?, ?)", arrayOf(dest.toString(), src.toString())).use { c ->
                while (c.moveToNext()) if (c.getLong(0) == src) nomeSrc = c.getString(1) else nomeDest = c.getString(1)
            }
            db.execSQL("UPDATE volto SET persona_id = ? WHERE persona_id = ?", arrayOf(dest, src))
            db.execSQL("UPDATE riferimento SET persona_id = ? WHERE persona_id = ?", arrayOf(dest, src))
            if (nomeDest.isNullOrBlank() && !nomeSrc.isNullOrBlank())
                db.update("persona", ContentValues().apply { put("nome", nomeSrc) }, "id=?", arrayOf(dest.toString()))
            db.delete("persona", "id=?", arrayOf(src.toString()))
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** "Non è questa persona": toglie il volto della foto dal gruppo e lo esclude dai raggruppamenti. */
    fun escludi(fotoId: Long, personaId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("volto", "foto_id = ? AND persona_id = ? AND manuale = 1", arrayOf(fotoId.toString(), personaId.toString()))
            db.execSQL("UPDATE volto SET persona_id = ? WHERE foto_id = ? AND persona_id = ?", arrayOf(ESCLUSO, fotoId, personaId))
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun inserisciManuale(db: SQLiteDatabase, fotoId: Long, personaId: Long) {
        db.insert("volto", null, ContentValues().apply {
            put("foto_id", fotoId); put("l", 0.05f); put("t", 0.05f); put("r", 0.95f); put("b", 0.95f)
            put("area", 0f); put("persona_id", personaId); put("manuale", 1)
        })
    }

    /** Collega a mano delle foto a una persona (anche senza volto visibile). Ritorna quante sono state aggiunte. */
    fun associa(fotoIds: List<Long>, personaId: Long): Int {
        val db = writableDatabase
        var n = 0
        db.beginTransaction()
        try {
            for (f in fotoIds) {
                val gia = db.rawQuery("SELECT 1 FROM volto WHERE foto_id = ? AND persona_id = ? LIMIT 1",
                    arrayOf(f.toString(), personaId.toString())).use { it.moveToFirst() }
                if (!gia) { inserisciManuale(db, f, personaId); n++ }
            }
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return n
    }

    fun nuovaPersonaConFoto(fotoIds: List<Long>, nome: String): Long {
        val id = writableDatabase.insert("persona", null, ContentValues().apply { put("nome", nome.trim()) })
        associa(fotoIds, id)
        return id
    }

    /** Sposta i volti (e i collegamenti a mano) di [da] nelle foto indicate verso la persona [a] */
    fun spostaFoto(fotoIds: List<Long>, da: Long, a: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (f in fotoIds) {
                // se la foto è già collegata a mano alla destinazione, il collegamento doppio si toglie
                db.delete("volto", "foto_id = ? AND persona_id = ? AND manuale = 1 AND EXISTS (SELECT 1 FROM volto x WHERE x.foto_id = ? AND x.persona_id = ?)",
                    arrayOf(f.toString(), da.toString(), f.toString(), a.toString()))
                db.execSQL("UPDATE volto SET persona_id = ? WHERE foto_id = ? AND persona_id = ?", arrayOf<Any>(a, f, da))
            }
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun nuovaPersonaDaFoto(fotoIds: List<Long>, da: Long, nome: String) {
        val id = writableDatabase.insert("persona", null, ContentValues().apply { put("nome", nome.trim()) })
        spostaFoto(fotoIds, da, id)
    }

    /** Vettori dei volti di [personaId] nelle foto indicate */
    fun vettoriFotoPersona(fotoIds: List<Long>, personaId: Long): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        for (f in fotoIds) readableDatabase.rawQuery("SELECT emb FROM volto WHERE foto_id = ? AND persona_id = ? AND emb IS NOT NULL",
            arrayOf(f.toString(), personaId.toString())).use { c -> while (c.moveToNext()) out += c.getBlob(0).toFloats() }
        return out
    }

    fun rimuoviVolto(voltoId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("volto", "id=?", arrayOf(voltoId.toString()))
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun ricontaInterno(db: SQLiteDatabase) {
        // un video conta una volta sola, anche se la persona compare in molti suoi fotogrammi
        db.execSQL("UPDATE persona SET foto = (SELECT COUNT(DISTINCT CASE WHEN f.video_id <> 0 THEN 'v' || f.video_id ELSE f.id END) FROM volto vv JOIN foto f ON f.id = vv.foto_id WHERE vv.persona_id = persona.id)")
        db.execSQL("UPDATE persona SET copertina = (SELECT id FROM volto WHERE persona_id = persona.id ORDER BY manuale, area DESC LIMIT 1) WHERE copertina IS NULL OR copertina NOT IN (SELECT id FROM volto WHERE persona_id = persona.id)")
        // i gruppi senza nome rimasti vuoti spariscono; le persone con nome restano (servono per lo scambio con Windows)
        db.execSQL("DELETE FROM persona WHERE foto = 0 AND (nome IS NULL OR nome = '')")
    }

    /** Salva le correzioni manuali delle etichette di una foto */
    fun etichetteManuali(fotoId: Long, manuali: List<String>, rimosse: Set<String>) {
        writableDatabase.update("foto", ContentValues().apply {
            put("manuali", manuali.map { it.replace(";", ",").trim() }.filter { it.isNotEmpty() }.distinct().joinToString(";"))
            put("rimosse", rimosse.joinToString(";"))
        }, "id=?", arrayOf(fotoId.toString()))
    }

    /** Dopo una copia nella galleria: duplica la voce dell'indice (niente nuova analisi) */
    fun duplica(vecchio: Long, nuovo: Long, modificata: Long, album: String, nome: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO foto(id, data, modificata, nome, album, etichette, volti, sorriso, testo, colori, versione, uri, cartella, manuali, rimosse) " +
                    "SELECT ?, data, ?, ?, ?, etichette, volti, sorriso, testo, colori, versione, NULL, NULL, manuali, rimosse FROM foto WHERE id = ?",
                arrayOf<Any>(nuovo, modificata, nome, album, vecchio)
            )
            db.execSQL(
                "INSERT INTO volto(foto_id, l, t, r, b, area, emb, persona_id, eta, maschio, capelli, abiti) " +
                    "SELECT ?, l, t, r, b, area, emb, persona_id, eta, maschio, capelli, abiti FROM volto WHERE foto_id = ?",
                arrayOf<Any>(nuovo, vecchio)
            )
            ricontaInterno(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun aggiornaAlbum(id: Long, album: String) {
        writableDatabase.update("foto", ContentValues().apply { put("album", album) }, "id=?", arrayOf(id.toString()))
    }

    fun azzera() {
        val db = writableDatabase
        db.execSQL("DELETE FROM volto"); db.execSQL("DELETE FROM foto"); db.execSQL("DELETE FROM persona"); db.execSQL("DELETE FROM riferimento")
        db.execSQL("DELETE FROM video"); cartellaFotogrammi.listFiles()?.forEach { it.delete() }
    }
}


/** Mappa di sola lettura su due array: per le poche etichette/colori di una foto pesa una frazione di una HashMap */
class MappaCompatta(private val k: Array<String>, private val v: IntArray) : AbstractMap<String, Int>() {
    override val size get() = k.size
    override fun get(key: String): Int? { for (i in k.indices) if (k[i] == key) return v[i]; return null }
    override fun containsKey(key: String): Boolean = k.any { it == key }
    override val entries: Set<Map.Entry<String, Int>>
        get() = object : AbstractSet<Map.Entry<String, Int>>() {
            override val size get() = k.size
            override fun iterator() = k.indices.asSequence().map { i -> java.util.AbstractMap.SimpleImmutableEntry(k[i], v[i]) as Map.Entry<String, Int> }.iterator()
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
