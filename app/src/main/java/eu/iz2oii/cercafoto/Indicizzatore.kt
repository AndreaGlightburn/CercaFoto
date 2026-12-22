package eu.iz2oii.cercafoto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.exifinterface.media.ExifInterface
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

/** Foto da indicizzare. uri/cartella valorizzati solo per le cartelle esterne (SAF). */
class MediaFoto(
    val id: Long, val data: Long, val modificata: Long, val nome: String, val album: String,
    val uri: Uri? = null, val cartella: String? = null, val volume: String? = null,
    /** byte (solo cartelle esterne: serve per l'indice portatile) */
    val dimensione: Long = -1,
) {
    val uriEffettivo: Uri get() = uri ?: uriFoto(id)
    val uriEffettivoVideo: Uri get() = uri ?: android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
}

/** Carica un'immagine ridotta: miniatura di sistema per galleria/cartelle, decodifica diretta per i file dell'app (fotogrammi) */
/**
 * Impronta del file: dimensione + primi e ultimi 16 KB. Uguale per la stessa foto spostata, copiata o rinominata;
 * diversa appena cambia il contenuto. Si leggono solo 32 KB, quindi è veloce anche su un disco esterno.
 */
fun improntaFile(ctx: Context, uri: Uri): Long {
    val pfd = if (uri.scheme == "file") android.os.ParcelFileDescriptor.open(java.io.File(uri.path!!), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        else ctx.contentResolver.openFileDescriptor(uri, "r") ?: return 0L
    pfd.use { d ->
        java.io.FileInputStream(d.fileDescriptor).channel.use { ch ->
            val n = ch.size()
            if (n <= 0L) return 0L
            val md = java.security.MessageDigest.getInstance("SHA-1")
            md.update(java.nio.ByteBuffer.allocate(8).putLong(n).array())
            val b = java.nio.ByteBuffer.allocate(16384)
            fun leggi(pos: Long) { b.clear(); ch.position(pos); while (b.hasRemaining() && ch.read(b) > 0) {}; b.flip(); md.update(b) }
            leggi(0L)
            if (n > 16384L) leggi(maxOf(16384L, n - 16384L))
            val h = md.digest()
            var x = 0L; for (i in 0 until 8) x = (x shl 8) or (h[i].toLong() and 0xff)
            return if (x == 0L) 1L else x
        }
    }
}

fun caricaBitmap(ctx: Context, uri: Uri, lato: Int): Bitmap {
    var bmp = if (uri.scheme == "file") {
        val path = uri.path!!
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= lato) s *= 2
        android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = s }) ?: error("illeggibile")
    } else ctx.contentResolver.loadThumbnail(uri, Size(lato, lato), null)
    if (bmp.config != Bitmap.Config.ARGB_8888) {
        val c = bmp.copy(Bitmap.Config.ARGB_8888, false); bmp.recycle(); bmp = c
    }
    return bmp
}

object Impostazioni {
    private fun p(ctx: Context) = ctx.getSharedPreferences("impostazioni", Context.MODE_PRIVATE)
    fun ocr(ctx: Context) = p(ctx).getBoolean("ocr", true)
    fun setOcr(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("ocr", v).apply()
    fun soglia(ctx: Context) = p(ctx).getFloat("soglia", 0.5f)
    fun setSoglia(ctx: Context, v: Float) = p(ctx).edit().putFloat("soglia", v).apply()
    fun cartelle(ctx: Context): Set<String> = p(ctx).getStringSet("cartelle", emptySet())!!.toSet()
    fun setCartelle(ctx: Context, v: Set<String>) = p(ctx).edit().putStringSet("cartelle", v).apply()
    /** analizza anche i video */
    fun video(ctx: Context) = p(ctx).getBoolean("video", true)
    fun setVideo(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("video", v).apply()
    /** analizza i video anche senza caricatore (di norma solo in carica) */
    fun videoSempre(ctx: Context) = p(ctx).getBoolean("video_sempre", false)
    fun setVideoSempre(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("video_sempre", v).apply()
    /** video in attesa del caricatore (per mostrarlo nell'app) */
    fun videoInAttesa(ctx: Context) = p(ctx).getInt("video_attesa", 0)
    fun setVideoInAttesa(ctx: Context, n: Int) = p(ctx).edit().putInt("video_attesa", n).apply()
}

/** Id stabile e negativo per i file delle cartelle esterne (non collide con gli id della galleria) */
fun idEsterno(uri: String): Long {
    var h = -0x340d631b7bdddcdbL // FNV-1a 64
    for (ch in uri) { h = h xor ch.code.toLong(); h *= 0x100000001b3L }
    return -((h and Long.MAX_VALUE) or 1L)
}

/** Nome leggibile di una cartella scelta col selettore (es. "Unità 1A2B-3C4D · DCIM/Vacanze") */
fun nomeCartella(tree: String): String {
    val id = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(tree)) }.getOrDefault(tree)
    val parti = id.split(':', limit = 2)
    val vol = parti[0]; val path = parti.getOrElse(1) { "" }
    val v = when (vol) { "primary" -> "Memoria interna"; "home" -> "Documenti"; else -> Unita.descrizioni[vol] ?: "Unità $vol" }
    return if (path.isBlank()) v else "$v · $path"
}

class Indicizzatore(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {

    companion object {
        const val NOME = "indicizza"
        private const val CANALE = "indice"
        private const val NOTIFICA = 42

        /** [rileggi] = rilegge davvero le cartelle esterne invece di usare l'elenco salvato (pulsante «Aggiorna indice», cartella nuova) */
        fun avvia(ctx: Context, sostituisci: Boolean = false, rianalisiVolti: Boolean = false, rileggi: Boolean = sostituisci) {
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                NOME,
                if (sostituisci || rianalisiVolti) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<Indicizzatore>().setInputData(workDataOf("rianalisi_volti" to rianalisiVolti, "rileggi" to rileggi)).build()
            )
        }

        /**
         * Elenco dei file di una cartella esterna salvato per qualche ora: se Android chiude l'app e l'analisi riparte,
         * non serve riscorrere tutto il disco (su dischi grandi richiede minuti). Solo nomi e date, nella memoria privata dell'app.
         */
        private const val VALIDITA_ELENCO = 6 * 3_600_000L
        private fun fileElenco(ctx: Context, tree: String) = java.io.File(java.io.File(ctx.filesDir, "elenchi").apply { mkdirs() }, "e" + Integer.toHexString(tree.hashCode()) + ".txt")

        fun leggiCartellaSalvata(ctx: Context, tree: String, video: MutableList<MediaFoto>?, indici: MutableList<Uri>?, rileggi: Boolean,
                                 avanza: ((Int) -> Unit)? = null): List<MediaFoto>? {
            val f = fileElenco(ctx, tree)
            if (!rileggi && f.exists() && System.currentTimeMillis() - f.lastModified() < VALIDITA_ELENCO) runCatching {
                // l'unità deve essere collegata: basta una lettura della radice
                val t = Uri.parse(tree)
                ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(t, DocumentsContract.getTreeDocumentId(t)),
                    arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.close() ?: error("scollegata")
                val out = ArrayList<MediaFoto>()
                f.bufferedReader().useLines { righe ->
                    for (r in righe) {
                        val p = r.split('\t')
                        when (p[0]) {
                            "I" -> indici?.add(Uri.parse(p[1]))
                            "F", "V" -> {
                                val m = MediaFoto(p[1].toLong(), p[2].toLong(), p[2].toLong() / 1000, p[4], p[5], Uri.parse(p[6]), tree, dimensione = p[3].toLong())
                                if (p[0] == "F") out += m else video?.add(m)
                            }
                        }
                    }
                }
                if (out.isNotEmpty()) return out
            }
            val v0 = video?.size ?: 0
            val l = leggiCartella(ctx, tree, video, indici, avanza) ?: return null
            runCatching {
                val tmp = java.io.File(f.path + ".tmp")
                tmp.bufferedWriter().use { w ->
                    fun riga(t: String, m: MediaFoto) = w.write("$t\t${m.id}\t${m.data}\t${m.dimensione}\t${m.nome.replace('\t', ' ')}\t${m.album.replace('\t', ' ')}\t${m.uri}\n")
                    indici?.forEach { w.write("I\t$it\n") }
                    for (m in l) riga("F", m)
                    if (video != null) for (i in v0 until video.size) riga("V", video[i])
                }
                tmp.renameTo(f)
            }
            return l
        }

        fun ferma(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork(NOME); WorkManager.getInstance(ctx).cancelUniqueWork(NOME_VIDEO) }

        const val NOME_VIDEO = "indicizza_video"
        /** un solo lavoro alla volta sui video (lavoro normale e lavoro "in carica") */
        val lucchettoVideo = kotlinx.coroutines.sync.Mutex()

        /** Analisi dei video rimandata: parte da sola quando il telefono è in carica */
        fun avviaVideoInCarica(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                NOME_VIDEO, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<Indicizzatore>().setInputData(workDataOf("solo_video" to true))
                    .setConstraints(androidx.work.Constraints.Builder().setRequiresCharging(true).build()).build()
            )
        }

        fun inCarica(ctx: Context) = runCatching { ctx.getSystemService(android.os.BatteryManager::class.java).isCharging }.getOrDefault(false)

        fun leggiVideo(ctx: Context): List<MediaFoto> = runCatching {
            val out = ArrayList<MediaFoto>()
            val proj = arrayOf(
                MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_TAKEN, MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.BUCKET_DISPLAY_NAME, MediaStore.Video.Media.VOLUME_NAME
            )
            ctx.contentResolver.query(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), proj, null, null,
                "${MediaStore.Video.Media.DATE_TAKEN} DESC")?.use { c ->
                while (c.moveToNext()) {
                    val mod = c.getLong(2); val taken = if (c.isNull(1)) 0L else c.getLong(1)
                    out += MediaFoto(c.getLong(0), if (taken > 0) taken else mod * 1000, mod, c.getString(3) ?: "", c.getString(4) ?: "", volume = c.getString(5))
                }
            }
            out
        }.getOrDefault(emptyList())

        fun leggiGalleria(ctx: Context): List<MediaFoto> {
            val out = ArrayList<MediaFoto>()
            val proj = arrayOf(
                MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.VOLUME_NAME
            )
            // VOLUME_EXTERNAL comprende memoria interna e schede SD
            ctx.contentResolver.query(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), proj, null, null,
                "${MediaStore.Images.Media.DATE_TAKEN} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val mod = c.getLong(2)
                    val taken = if (c.isNull(1)) 0L else c.getLong(1)
                    out += MediaFoto(
                        c.getLong(0), if (taken > 0) taken else mod * 1000, mod,
                        c.getString(3) ?: "", c.getString(4) ?: "", volume = c.getString(5)
                    )
                }
            }
            return out
        }

        /** Visita ricorsiva di una cartella scelta col selettore. Ritorna null se non è accessibile (unità scollegata). */
        fun leggiCartella(ctx: Context, tree: String, video: MutableList<MediaFoto>? = null, indici: MutableList<Uri>? = null,
                          avanza: ((Int) -> Unit)? = null): List<MediaFoto>? = runCatching {
            val treeUri = Uri.parse(tree)
            val out = ArrayList<MediaFoto>()
            val coda = ArrayDeque<Pair<String, String>>()
            val radice = DocumentsContract.getTreeDocumentId(treeUri)
            coda.addLast(radice to radice.substringAfterLast('/').substringAfterLast(':'))
            val proj = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE
            )
            var visitate = 0
            while (coda.isNotEmpty() && visitate < 20000) {
                val (docId, album) = coda.removeFirst()
                visitate++
                if (avanza != null && visitate % 20 == 0) avanza(out.size + (video?.size ?: 0))
                val figli = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val c = ctx.contentResolver.query(figli, proj, null, null, null) ?: error("non accessibile")
                c.use {
                    while (it.moveToNext()) {
                        val id = it.getString(0); val nome = it.getString(1) ?: ""; val mime = it.getString(2) ?: ""
                        val dim = if (it.isNull(4)) -1L else it.getLong(4)
                        // indice portatile scritto dall'altro dispositivo
                        if (indici != null && nome == IndicePortatile.CARTELLA && mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, id), proj, null, null, null)?.use { k ->
                                while (k.moveToNext()) if (IndicePortatile.eIndice(k.getString(1) ?: "")) indici += DocumentsContract.buildDocumentUriUsingTree(treeUri, k.getString(0))
                            }
                            continue
                        }
                        if (nome.startsWith(".")) continue
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { if (nome !in CARTELLE_IGNORATE) coda.addLast(id to nome) }
                        else if (mime.startsWith("image/")) {
                            val u = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            val mod = if (it.isNull(3)) 0L else it.getLong(3)
                            out += MediaFoto(idEsterno(u.toString()), mod, mod / 1000, nome, album, u, tree, dimensione = dim)
                        } else if (video != null && mime.startsWith("video/") && videoVero(nome, mime, dim)) {
                            val u = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            val mod = if (it.isNull(3)) 0L else it.getLong(3)
                            video += MediaFoto(idEsterno(u.toString()), mod, mod / 1000, nome, album, u, tree, dimensione = dim)
                        }
                    }
                }
            }
            out
        }.getOrNull()

        /** cartelle di programmi e di sistema: niente foto da cercare, solo migliaia di file */
        private val CARTELLE_IGNORATE = setOf("node_modules", "System Volume Information", "\$RECYCLE.BIN", "__pycache__", "site-packages", "Android", "LOST.DIR")

        /** ".ts" è anche il formato dei file TypeScript (es. index.d.ts): Android li scambia per video MPEG-TS */
        fun videoVero(nome: String, mime: String, dim: Long): Boolean {
            val n = nome.lowercase()
            if (n.endsWith(".d.ts") || (dim in 0 until 50_000L)) return false
            if (mime == "video/mp2t" && dim in 0 until 1_000_000L) return false
            return true
        }

        private val formatoExif = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)

        fun dataExif(ctx: Context, uri: Uri): Long? = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { s ->
                val e = ExifInterface(s)
                (e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME))
                    ?.let { synchronized(formatoExif) { formatoExif.parse(it)?.time } }
            }
        }.getOrNull()
    }

    private fun notifica(testo: String, fatte: Int, tot: Int) =
        NotificationCompat.Builder(ctx, CANALE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Cerca Foto: indicizzazione")
            .setContentText(testo)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(tot, fatte, tot == 0)
            .build()

    private fun foreground(testo: String, fatte: Int, tot: Int): ForegroundInfo {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANALE) == null)
            nm.createNotificationChannel(NotificationChannel(CANALE, "Indicizzazione foto", NotificationManager.IMPORTANCE_LOW))
        // "specialUse" (Android 14+) non ha il limite di 6 ore al giorno che Android 15 impone a "dataSync": l'analisi di un disco grande dura di più
        val tipo = if (android.os.Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(NOTIFICA, notifica(testo, fatte, tot), tipo)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("Preparazione…", 0, 0)

    private fun carica(uri: Uri, lato: Int = 1280): Bitmap = caricaBitmap(ctx, uri, lato)

    // ------------------------------------------------------------ video

    private suspend fun progresso(fase: String, fatte: Int, totale: Int, testo: String, nome: String = "") {
        setProgress(workDataOf("fase" to fase, "fatte" to fatte, "totale" to totale, "nome" to nome))
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTIFICA, notifica(testo, fatte, totale)) }
    }

    /**
     * Video nuovi o modificati: estrae un fotogramma ogni pochi secondi e lo analizza come una foto.
     * Di norma solo in carica: altrimenti rimanda tutto a un lavoro che parte da solo col caricatore.
     * Ritorna true se l'indice è cambiato.
     */
    /** Indici portatili caricati solo quando servono (cartella con foto o video da fare); se l'app si chiude leggendoli, la volta dopo si saltano */
    private inner class IndiciPigri(private val db: Db, private val trovati: Map<String, List<Uri>>) {
        private val indici = HashMap<String, Portatile.Indici?>()
        val mappe = HashMap<String, Map<String, Long>>()
        // attenzione: getOrPut rifarebbe il calcolo quando il risultato è null (indice assente o rifiutato)
        fun di(c: String): Portatile.Indici? {
            if (indici.containsKey(c)) return indici[c]
            val l = trovati[c]
            val k = "indice:$c"
            val r = if (l.isNullOrEmpty() || Registro.salta(ctx, k)) null else {
                Registro.inizio(ctx, k)
                try {
                    Portatile.carica(ctx, c, l)?.also { mappe[c] = Portatile.mappaPersone(db, it) }
                } catch (t: Throwable) { Registro.scrivi(ctx, "Indice del disco non usato", t); null }
                finally { Registro.fine(ctx) }
            }
            indici[c] = r
            return r
        }
        fun chiudi() { indici.values.forEach { Portatile.chiudi(it) }; indici.clear() }
    }

    private suspend fun fasevideo(db: Db, video: List<MediaFoto>, raggiungibili: Set<String>, soloInCarica: Boolean, ip: IndiciPigri? = null): Boolean {
        if (!Impostazioni.video(ctx)) return false
        val cartelle = Impostazioni.cartelle(ctx)
        val noti = db.statiVideo()
        val presenti = video.mapTo(HashSet()) { it.id }
        val montati = runCatching { MediaStore.getExternalVolumeNames(ctx) }.getOrDefault(emptySet())
        val tolti = noti.values.filter { v ->
            v.id !in presenti && if (v.cartella == null) (v.volume == null || v.volume in montati) else (v.cartella in raggiungibili || v.cartella !in cartelle)
        }.map { it.id }
        db.rimuoviVideo(tolti)
        val tutti = video.filter { noti[it.id]?.modificata != it.modificata && videoVero(it.nome, "video/", it.dimensione) }.sortedByDescending { it.data }
        // video già analizzati dall'altro dispositivo: si estraggono solo le immagini dei momenti, subito (niente analisi)
        var importati = 0
        val daFare = tutti.filter { m ->
            if (Registro.salta(ctx, "video:${m.id}")) return@filter false
            val vp = m.cartella?.let { c -> ip?.di(c)?.let { ix -> m.uri?.let { u -> Portatile.relativo(c, u) }?.let { rel -> ix.video(rel, m.dimensione) } } }
            if (vp != null && !isStopped) {
                Registro.inizio(ctx, "video:${m.id}")
                val ok = runCatching { importaVideo(db, m, vp, ip?.mappe?.get(m.cartella) ?: emptyMap()) }.isSuccess
                Registro.fine(ctx)
                if (ok) { importati++; false } else true
            } else true
        }
        Impostazioni.setVideoInAttesa(ctx, daFare.size)
        if (importati > 0 && daFare.isEmpty()) return true
        if (daFare.isEmpty()) return tolti.isNotEmpty()
        if (soloInCarica && !inCarica(ctx) && !Impostazioni.videoSempre(ctx)) { avviaVideoInCarica(ctx); return tolti.isNotEmpty() }
        if (!lucchettoVideo.tryLock()) return tolti.isNotEmpty()
        try {
            var fatti = 0
            Analizzatore(ctx, Impostazioni.ocr(ctx)).use { an ->
                for ((i, m) in daFare.withIndex()) {
                    if (isStopped) break
                    if (soloInCarica && !inCarica(ctx) && !Impostazioni.videoSempre(ctx)) { avviaVideoInCarica(ctx); break }
                    progresso("video", i, daFare.size, "Video ${i + 1} di ${daFare.size}: ${m.nome}", m.nome)
                    Registro.inizio(ctx, "video:${m.id}")
                    runCatching { analizzaVideo(db, an, m) }.onFailure {
                        Registro.scrivi(ctx, "Video non leggibile, saltato: ${m.nome}", it)
                        // segnato come fatto (senza fotogrammi): non si riprova a ogni avvio
                        runCatching { db.salvaVideo(m, 0L); db.chiudiVideo(m.id, 0) }
                    }
                    Registro.fine(ctx)
                    fatti++
                    Impostazioni.setVideoInAttesa(ctx, daFare.size - fatti)
                }
            }
            return true
        } finally { lucchettoVideo.unlock() }
    }

    private val formatoDataVideo = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }

    private fun analizzaVideo(db: Db, an: Analizzatore, m: MediaFoto) {
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, m.uriEffettivoVideo)
            val durata = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val rot = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val vw = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val vh = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val dataReg = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DATE)
                ?.let { runCatching { formatoDataVideo.parse(it.take(15))?.time }.getOrNull() }?.takeIf { it > 315532800000L }
            val inizio = dataReg ?: m.data
            db.salvaVideo(m, durata)
            val orizzontale = if (rot % 180 == 90) vh > vw else vw > vh
            val passo = maxOf(3000L, durata / 300)
            var t = 0L
            var firmaPrec: IntArray? = null; var voltiPrec = -1; var tenuti = 0
            while (t <= durata && !isStopped) {
                val ms = t; t += passo
                var bmp = (if (android.os.Build.VERSION.SDK_INT >= 27)
                    mmr.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1280, 1280)
                else mmr.getFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)) ?: continue
                // alcuni dispositivi restituiscono il fotogramma non ruotato
                if (rot % 180 == 90 && vw != vh && (bmp.width > bmp.height) != orizzontale)
                    bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, android.graphics.Matrix().apply { postRotate(rot.toFloat()) }, true)
                if (bmp.config != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
                val firma = firma(bmp)
                val r = runCatching { an.analizza(bmp) }.getOrNull()
                if (r == null) { bmp.recycle(); continue }
                // scena praticamente uguale alla precedente con gli stessi volti: non serve tenerla
                if (firmaPrec != null && distanza(firma, firmaPrec) < 7 && r.volti.size == voltiPrec) { bmp.recycle(); continue }
                val id = idEsterno("v:${m.uriEffettivoVideo}#$ms")
                val file = db.fileFotogramma(id)
                runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
                bmp.recycle()
                db.salva(MediaFoto(id, inizio + ms, m.modificata, m.nome, m.album, Uri.fromFile(file)), r)
                db.segnaFotogramma(id, m.id, ms)
                firmaPrec = firma; voltiPrec = r.volti.size; tenuti++
            }
            db.chiudiVideo(m.id, tenuti)
        } finally { runCatching { mmr.release() } }
    }

    /** Video presente nell'indice portatile: ricrea i fotogrammi ai tempi indicati con l'analisi già fatta */
    private fun importaVideo(db: Db, m: MediaFoto, vp: IndicePortatile.VideoP, persone: Map<String, Long>) {
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, m.uriEffettivoVideo)
            val rot = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val vw = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val vh = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val orizzontale = if (rot % 180 == 90) vh > vw else vw > vh
            db.salvaVideo(m, vp.durata)
            val inizio = if (vp.d > 0) vp.d else m.data
            var n = 0
            for (mo in vp.momenti) {
                if (isStopped) break
                var bmp = (if (android.os.Build.VERSION.SDK_INT >= 27)
                    mmr.getScaledFrameAtTime(mo.t * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1280, 1280)
                else mmr.getFrameAtTime(mo.t * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)) ?: continue
                if (rot % 180 == 90 && vw != vh && (bmp.width > bmp.height) != orizzontale)
                    bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, android.graphics.Matrix().apply { postRotate(rot.toFloat()) }, true)
                val id = idEsterno("v:${m.uriEffettivoVideo}#${mo.t}")
                val file = db.fileFotogramma(id)
                runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
                bmp.recycle()
                val fm = MediaFoto(id, inizio + mo.t, m.modificata, m.nome, m.album, Uri.fromFile(file))
                val r = Portatile.risultato(mo.foto).also { it.dataExif = inizio + mo.t }
                db.salva(fm, r)
                db.segnaFotogramma(id, m.id, mo.t)
                Portatile.applicaPersone(db, id, mo.foto, persone)
                n++
            }
            db.chiudiVideo(m.id, n)
        } finally { runCatching { mmr.release() } }
    }

    private suspend fun fasemeta(db: Db): Boolean {
        val l = db.senzaMeta()
        if (l.isEmpty()) return false
        val perVideo = HashMap<Uri, Metadati.Meta>()
        for ((i, x) in l.withIndex()) {
            if (isStopped) break
            if (i % 50 == 0) progresso("metadati", i, l.size, "Leggo i metadati ${i + 1} di ${l.size}")
            val k = "meta:${x.id}"
            if (Registro.salta(ctx, k)) { runCatching { db.salvaMeta(x.id, Metadati.Meta("", null, null)) }; continue }
            Registro.inizio(ctx, k)
            val m = runCatching { x.video?.let { v -> perVideo.getOrPut(v) { Metadati.metaVideo(ctx, v) } } ?: Metadati.meta(ctx, x.uri, x.cartella) }
                .getOrDefault(Metadati.Meta("", null, null))
            runCatching { db.salvaMeta(x.id, m) }
            Registro.fine(ctx)
        }
        return true
    }

    /** impronta 16x16 in grigi per riconoscere scene uguali */
    private fun firma(b: Bitmap): IntArray {
        val p = Bitmap.createScaledBitmap(b, 16, 16, true)
        val px = IntArray(256); p.getPixels(px, 0, 16, 0, 0, 16, 16)
        if (p !== b) p.recycle()
        return IntArray(256) { val c = px[it]; (((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255)) / 10 }
    }

    private fun distanza(a: IntArray, b: IntArray): Int { var s = 0; for (i in a.indices) s += kotlin.math.abs(a[i] - b[i]); return s / a.size }

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        Registro.installa(ctx)
        Registro.controllaAvvio(ctx)
        try { lavora().also { if (isStopped) registraStop() } } catch (t: Throwable) {
            if (isStopped) registraStop() else Registro.scrivi(ctx, "Indicizzazione interrotta", t)
            Result.success()   // niente ripetizioni automatiche a raffica: si riprende al prossimo avvio
        }
    }

    /** Perché Android ha fermato l'analisi (visibile nel Registro errori) */
    private fun registraStop() {
        val motivo = if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { stopReason }.getOrDefault(-256) else -256
        val testo = when (motivo) {
            1 -> "annullata (nuovo avvio o «Ferma»)"; 2 -> "sostituita da un nuovo avvio"; 3 -> "tempo massimo superato"
            4 -> "stato del telefono (es. risparmio energetico)"; 5, 6, 7, 8, 9 -> "vincoli non più soddisfatti (batteria/carica/rete/spazio)"
            10 -> "quota di lavoro in background esaurita"; 11 -> "app limitata in background (impostazioni batteria)"
            12 -> "app in sospensione (non usata di recente)"; 13 -> "fermata dall'utente dalle impostazioni"; 14 -> "il sistema era occupato"
            else -> "motivo $motivo"
        }
        Registro.scrivi(ctx, "Analisi fermata da Android: $testo. Riprende da dove era arrivata.")
    }

    private suspend fun lavora(): Result = withContext(Dispatchers.Default) {
        runCatching { setForeground(foreground("Lettura galleria…", 0, 0)) }
            .onFailure { Registro.scrivi(ctx, "Servizio in primo piano non avviato: Android potrebbe fermare l'analisi in background", it) }
        val db = Db.get(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)

        // Lavoro "in carica": solo i video rimandati, poi raggruppa i volti
        if (inputData.getBoolean("solo_video", false)) {
            val video = ArrayList(leggiVideo(ctx))
            val ragg = HashSet<String>()
            val trov = HashMap<String, MutableList<Uri>>()
            for (c in Impostazioni.cartelle(ctx)) if (leggiCartellaSalvata(ctx, c, video, trov.getOrPut(c) { mutableListOf() }, rileggi = false) != null) ragg += c
            val ip = IndiciPigri(db, trov)
            val fatto = try { fasevideo(db, video, ragg, soloInCarica = false, ip) } finally { ip.chiudi() }
            if (fatto && !isStopped) {
                progresso("volti", 0, 0, "Raggruppo i volti…")
                Raggruppa.esegui(ctx)
            }
            return@withContext Result.success()
        }

        // Rianalisi approfondita dei soli volti senza nome: alta risoluzione e volti più piccoli
        if (inputData.getBoolean("rianalisi_volti", false)) {
            val lista = db.fotoConVoltiSenzaNome()
            Analizzatore(ctx, false, minVolto = 0.025f).use { an ->
                for ((i, f) in lista.withIndex()) {
                    if (isStopped) break
                    runCatching {
                        val bmp = carica(f.second, 2560)
                        val (volti, sorriso) = an.volti(bmp)
                        bmp.recycle()
                        db.sostituisciVolti(f.first, volti, sorriso)
                    }
                    if (i % 5 == 0 || i == lista.size - 1) {
                        setProgress(workDataOf("fase" to "volti_hd", "fatte" to i + 1, "totale" to lista.size))
                        runCatching { nm.notify(NOTIFICA, notifica("Volti in alta risoluzione: ${i + 1} di ${lista.size}", i + 1, lista.size)) }
                    }
                }
            }
            if (isStopped) return@withContext Result.success()
            setProgress(workDataOf("fase" to "volti", "fatte" to 0, "totale" to 0))
            runCatching { nm.notify(NOTIFICA, notifica("Raggruppo i volti…", 0, 0)) }
            Raggruppa.esegui(ctx, completo = true)
            return@withContext Result.success()
        }

        // Elenco foto: galleria + cartelle esterne raggiungibili
        val galleria = ArrayList(leggiGalleria(ctx))
        val video = ArrayList(if (Impostazioni.video(ctx)) leggiVideo(ctx) else emptyList())
        val cartelle = Impostazioni.cartelle(ctx)
        val raggiungibili = HashSet<String>()
        val trovati = HashMap<String, MutableList<Uri>>()
        for (c in cartelle) {
            val base = galleria.size
            leggiCartellaSalvata(ctx, c, if (Impostazioni.video(ctx)) video else null, trovati.getOrPut(c) { mutableListOf() }, inputData.getBoolean("rileggi", false)) { n ->
                setProgressAsync(workDataOf("fase" to "lettura", "fatte" to base + n, "totale" to 0))
            }?.let { galleria += it; raggiungibili += c }
        }
        // indici portatili (scritti dal PC sul disco): le foto già analizzate lì non vengono rianalizzate
        ctx.cacheDir.listFiles()?.filter { it.name.startsWith("indice") }?.forEach { it.delete() }
        val ip = IndiciPigri(db, trovati)
        fun scriviIndici() {
            for (c in raggiungibili) runCatching {
                Portatile.scrivi(ctx, db, c, galleria.filter { it.cartella == c && it.dimensione >= 0 }.associate { it.id to it.dimensione })
            }
        }
        val gia = db.modifiche()
        val esterne = db.fotoEsterne()
        val presenti = galleria.mapTo(HashSet()) { it.id }
        // Rimuove solo ciò che è davvero sparito: le foto di unità scollegate restano nell'indice
        // le foto di una scheda SD tolta restano nell'indice (con nomi e correzioni) finché non la rimetti
        val volumiMontati = runCatching { MediaStore.getExternalVolumeNames(ctx) }.getOrDefault(emptySet())
        db.completaVolumi(galleria)
        val volumi = db.volumi()
        val rimosse = gia.keys.filter { id ->
            val c = esterne[id]
            id !in presenti && if (c == null) volumi[id].let { it == null || it in volumiMontati } else (c in raggiungibili || c !in cartelle)
        }
        // le foto sparite si tolgono solo dopo l'analisi: se sono state spostate, i loro dati servono alle copie nel posto nuovo
        var cambiato = rimosse.isNotEmpty()

        // 1) Completa le foto già analizzate con la versione precedente (solo colori/età/sesso/capelli/abiti)
        val daCompletare = db.daCompletare()
        if (daCompletare.isNotEmpty()) {
            cambiato = true
            Analizzatore(ctx, false).use { an ->
                for ((i, f) in daCompletare.withIndex()) {
                    if (isStopped) break
                    val k = "comp:${f.first}"
                    if (Registro.salta(ctx, k)) { runCatching { db.completa(f.first, null, emptyList()) }; continue }
                    Registro.inizio(ctx, k)
                    runCatching {
                        val bmp = carica(f.second)
                        val box = db.voltiDi(f.first)
                        val attr = box.mapNotNull { v -> an.attributi(bmp, v.l, v.t, v.r, v.b, box.filter { it.id != v.id }.map { floatArrayOf(it.l, it.t, it.r, it.b) })?.let { v.id to it } }
                        db.completa(f.first, an.colori(bmp), attr)
                        bmp.recycle()
                    }.onFailure {
                        // disco esterno scollegato: resta da fare per la prossima volta; foto del telefono illeggibile: chiusa così
                        if (f.second.authority != "com.android.externalstorage.documents") db.completa(f.first, null, emptyList())
                    }
                    Registro.fine(ctx)
                    if (i % 10 == 0 || i == daCompletare.size - 1) {
                        setProgress(workDataOf("fase" to "completamento", "fatte" to i + 1, "totale" to daCompletare.size))
                        runCatching { nm.notify(NOTIFICA, notifica("Aggiornamento ${i + 1} di ${daCompletare.size}", i + 1, daCompletare.size)) }
                    }
                }
            }
        }

        // 2) Analisi completa delle foto nuove o modificate
        val daFare = galleria.filter { gia[it.id] != it.modificata }.sortedByDescending { it.data }
        val tot = daFare.size
        val giaFatte = galleria.size - tot
        if (tot > 0 && !isStopped) {
            cambiato = true
            Analizzatore(ctx, Impostazioni.ocr(ctx)).use { an ->
                var usate = 0; var ritrovate = 0
                for ((i, m) in daFare.withIndex()) {
                    if (isStopped) break
                    val k = "foto:${m.id}"
                    if (Registro.salta(ctx, k)) { runCatching { db.salva(m, null) }; continue }
                    Registro.inizio(ctx, k)
                    val x = m.cartella?.let { c -> ip.di(c)?.let { ix -> m.uri?.let { u -> Portatile.relativo(c, u) }?.let { rel -> runCatching { ix.foto(rel, m.dimensione) }.getOrNull() } } }
                    // stessa foto già analizzata altrove (spostata, copiata, rinominata): si copiano i dati, niente analisi
                    val imp = runCatching { improntaFile(ctx, m.uriEffettivo) }.getOrDefault(0L)
                    val stessa = if (x == null) db.fotoPerImpronta(imp, m.id) else null
                    // spostata dentro il disco o arrivata da un altro dispositivo: cercata nell'indice per impronta
                    val xi = if (x == null && stessa == null && imp != 0L) m.cartella?.let { c -> ip.di(c)?.let { ix -> runCatching { ix.fotoPerImpronta(imp) }.getOrNull() } } else null
                    if (xi != null && runCatching { Portatile.usa(db, m, xi, ip.mappe[m.cartella] ?: emptyMap()) }.isSuccess) {
                        db.salvaImpronta(m.id, imp); Registro.fine(ctx); usate++; continue
                    }
                    if (stessa != null && runCatching { db.copiaAnalisi(stessa, m, imp) }.isSuccess) {
                        Registro.fine(ctx)
                        ritrovate++
                        if (i % 20 == 0 || i == tot - 1) {
                            setProgress(workDataOf("fase" to "analisi", "fatte" to i + 1, "totale" to tot, "prima" to giaFatte))
                            runCatching { nm.notify(NOTIFICA, notifica("Foto ${i + 1} di $tot (già nota, spostata)", i + 1, tot)) }
                        }
                        continue
                    }
                    if (x != null && runCatching { Portatile.usa(db, m, x, ip.mappe[m.cartella] ?: emptyMap()) }.isSuccess) {
                        if (imp != 0L) db.salvaImpronta(m.id, imp)
                        Registro.fine(ctx)
                        usate++
                        if (i % 20 == 0 || i == tot - 1) {
                            setProgress(workDataOf("fase" to "analisi", "fatte" to i + 1, "totale" to tot, "prima" to giaFatte))
                            runCatching { nm.notify(NOTIFICA, notifica("Foto ${i + 1} di $tot (dall'indice del disco)", i + 1, tot)) }
                        }
                        continue
                    }
                    val r = runCatching {
                        val bmp = carica(m.uriEffettivo)
                        an.analizza(bmp).also { bmp.recycle() }
                    }.getOrNull()
                    if (r != null && m.uri != null) r.dataExif = dataExif(ctx, m.uri)
                    db.salva(m, r)
                    if (imp != 0L) db.salvaImpronta(m.id, imp)
                    Registro.fine(ctx)
                    if (i % 5 == 0 || i == tot - 1) {
                        setProgress(workDataOf("fase" to "analisi", "fatte" to i + 1, "totale" to tot, "prima" to giaFatte))
                        runCatching { nm.notify(NOTIFICA, notifica("Foto ${i + 1} di $tot", i + 1, tot)) }
                    }
                }
                ctx.getSharedPreferences("impostazioni", Context.MODE_PRIVATE).edit().putInt("portatile_usate", usate).putInt("ritrovate", ritrovate).apply()
                if (ritrovate > 0) db.riconta()
            }
        }
        if (!isStopped) db.rimuovi(rimosse)
        // impronte delle foto analizzate prima di questa funzione: servono per riconoscerle quando verranno spostate
        if (!isStopped) {
            val collegate = Unita.uuidCollegati(ctx)
            // solo i file raggiungibili ora: quelli dei dischi scollegati si fanno quando li ricolleghi
            val senza = db.senzaImpronta().filter { (_, u) ->
                val s = u.toString()
                !s.startsWith("content://com.android.externalstorage.documents/tree/") ||
                    Uri.decode(s.substringAfter("/tree/").substringBefore('/')).substringBefore(':').let { it in collegate || it == "primary" }
            }
            for ((i, x) in senza.withIndex()) {
                if (isStopped) break
                runCatching { improntaFile(ctx, x.second) }.getOrNull()?.takeIf { it != 0L }?.let { db.salvaImpronta(x.first, it) }
                if (i % 50 == 0 || i == senza.size - 1) setProgress(workDataOf("fase" to "impronte", "fatte" to i + 1, "totale" to senza.size))
            }
        }
        // 3) Video (solo in carica, salvo diversa impostazione)
        if (!isStopped && fasevideo(db, video, raggiungibili, soloInCarica = true, ip)) cambiato = true
        ip.chiudi()
        // 4) Metadati (fotocamera, GPS, località): veloci, anche per le foto già indicizzate
        if (!isStopped && fasemeta(db)) cambiato = true
        if (isStopped) return@withContext Result.success()
        if (!cambiato) { scriviIndici(); return@withContext Result.success() }
        setProgress(workDataOf("fase" to "volti", "fatte" to 0, "totale" to 0))
        runCatching { nm.notify(NOTIFICA, notifica("Raggruppo i volti…", 0, 0)) }
        Raggruppa.esegui(ctx)
        if (!isStopped) {
            setProgress(workDataOf("fase" to "portatile", "fatte" to 0, "totale" to 0))
            scriviIndici()
        }
        Result.success()
    }
}
