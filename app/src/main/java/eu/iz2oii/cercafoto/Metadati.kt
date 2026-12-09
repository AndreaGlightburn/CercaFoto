package eu.iz2oii.cercafoto

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Locale

/** Metadati su Android: lettura completa, fotocamera/posizione per l'indice, modifica dei principali (JPEG, PNG, WebP) */
object Metadati {
    /** [data] = data di scatto dai metadati (EXIF DateTimeOriginal/Digitized o data del video), null se assente */
    class Meta(val fotocamera: String, val lat: Double?, val lon: Double?, val data: Long? = null)

    data class Modificabili(
        val data: String = "", val lat: String = "", val lon: String = "",
        val descrizione: String = "", val autore: String = "", val copyright: String = "",
    )

    private val fmtVista get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ITALY)
    private val fmtExif get() = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)

    /** per leggere il GPS delle foto della galleria serve l'originale (permesso "posizione nei contenuti multimediali") */
    private fun originale(uri: Uri, cartella: String?) = if (cartella == null && uri.scheme == "content")
        runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri) else uri

    fun nomeFotocamera(marca: String?, modello: String?): String {
        val ma = marca?.trim().orEmpty().replaceFirstChar { it.uppercase() }; val mo = modello?.trim().orEmpty()
        if (mo.isEmpty()) return ma
        if (ma.isEmpty() || mo.lowercase().startsWith(ma.lowercase().substringBefore(' '))) return mo
        return "$ma $mo"
    }

    private fun <T> exif(ctx: Context, uri: Uri, cartella: String?, f: (ExifInterface) -> T): T? = runCatching {
        ctx.contentResolver.openInputStream(originale(uri, cartella))?.use { f(ExifInterface(it)) }
    }.recoverCatching { ctx.contentResolver.openInputStream(uri)?.use { f(ExifInterface(it)) } }.getOrNull()

    fun meta(ctx: Context, uri: Uri, cartella: String?): Meta = exif(ctx, uri, cartella) { e ->
        val ll = e.latLong?.takeIf { !(it[0] == 0.0 && it[1] == 0.0) }
        val data = (e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED))
            ?.let { runCatching { fmtExif.parse(it)?.time }.getOrNull() }?.takeIf { it > 0L && it < System.currentTimeMillis() + 86_400_000L }
        Meta(nomeFotocamera(e.getAttribute(ExifInterface.TAG_MAKE), e.getAttribute(ExifInterface.TAG_MODEL)), ll?.get(0), ll?.get(1), data)
    } ?: Meta("", null, null)

    /** posizione registrata nel video ("+45.3982+008.9168/") */
    fun metaVideo(ctx: Context, uri: Uri): Meta = runCatching {
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, uri)
            val loc = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_LOCATION)
            val m = loc?.let { Regex("""([+-]\d{1,2}\.\d+)([+-]\d{1,3}\.\d+)""").find(it) }
            // data del video: "20231105T143012.000Z"
            val d = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DATE)?.let { t ->
                runCatching { SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(t.take(15))?.time }.getOrNull()
            }?.takeIf { it > 315_532_800_000L && it < System.currentTimeMillis() + 86_400_000L }   // dopo il 1980 (molti video hanno 1904)
            Meta("", m?.groupValues?.get(1)?.toDouble(), m?.groupValues?.get(2)?.toDouble(), d)
        } finally { runCatching { mmr.release() } }
    }.getOrDefault(Meta("", null, null))

    /** Tutti i campi EXIF presenti, divisi tra scatto/fotocamera e GPS */
    fun completi(ctx: Context, uri: Uri, cartella: String?): List<Pair<String, List<Pair<String, String>>>> = exif(ctx, uri, cartella) { e ->
        val tag = ExifInterface::class.java.fields
            .filter { it.name.startsWith("TAG_") && it.type == String::class.java && java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .mapNotNull { fld -> (fld.get(null) as? String)?.let { nome -> e.getAttribute(nome)?.takeIf { it.isNotBlank() }?.let { nome to it.trim() } } }
            .distinctBy { it.first }.sortedBy { it.first }
        val gps = tag.filter { it.first.startsWith("GPS") }
        val altri = tag.filter { !it.first.startsWith("GPS") }
        listOfNotNull(("EXIF" to altri).takeIf { altri.isNotEmpty() }, ("GPS" to gps).takeIf { gps.isNotEmpty() })
    } ?: emptyList()

    fun modificabile(f: FotoIdx) = !f.isVideo && f.nome.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp")

    fun leggi(ctx: Context, f: FotoIdx): Modificabili = exif(ctx, f.uri, f.cartella) { e ->
        val d = (e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME))
            ?.let { runCatching { fmtVista.format(fmtExif.parse(it)!!) }.getOrNull() } ?: ""
        val ll = e.latLong
        Modificabili(d, ll?.let { "%.6f".format(Locale.US, it[0]) } ?: "", ll?.let { "%.6f".format(Locale.US, it[1]) } ?: "",
            e.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.trim() ?: "", e.getAttribute(ExifInterface.TAG_ARTIST)?.trim() ?: "",
            e.getAttribute(ExifInterface.TAG_COPYRIGHT)?.trim() ?: "")
    } ?: Modificabili()

    fun verifica(m: Modificabili): String? {
        if (m.data.isNotBlank() && runCatching { fmtVista.apply { isLenient = false }.parse(m.data.trim()) }.isFailure) return "Data non valida: usa aaaa-mm-gg hh:mm:ss"
        val la = m.lat.replace(',', '.').trim(); val lo = m.lon.replace(',', '.').trim()
        if (la.isEmpty() != lo.isEmpty()) return "Servono sia latitudine sia longitudine (o nessuna delle due)"
        if (la.isNotEmpty()) {
            val a = la.toDoubleOrNull(); val b = lo.toDoubleOrNull()
            if (a == null || b == null || a !in -90.0..90.0 || b !in -180.0..180.0) return "Coordinate non valide (es. 45.398200 e 8.916800)"
        }
        return null
    }

    /** Scrive nel file (serve il permesso di scrittura: per la galleria lo concede l'utente con la richiesta di sistema) */
    fun scrivi(ctx: Context, f: FotoIdx, m: Modificabili): Long? {
        verifica(m)?.let { error(it) }
        var nuovaData: Long? = null
        val uri = originale(f.uri, f.cartella)
        (runCatching { ctx.contentResolver.openFileDescriptor(uri, "rw") }.getOrNull() ?: ctx.contentResolver.openFileDescriptor(f.uri, "rw"))!!.use { pfd ->
            val e = ExifInterface(pfd.fileDescriptor)
            if (m.data.isNotBlank()) {
                val d = fmtVista.parse(m.data.trim())!!
                nuovaData = d.time
                val s = fmtExif.format(d)
                e.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, s); e.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, s)
            } else { e.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, null); e.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, null) }
            e.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, m.descrizione.trim().ifEmpty { null })
            e.setAttribute(ExifInterface.TAG_ARTIST, m.autore.trim().ifEmpty { null })
            e.setAttribute(ExifInterface.TAG_COPYRIGHT, m.copyright.trim().ifEmpty { null })
            val la = m.lat.replace(',', '.').trim().toDoubleOrNull(); val lo = m.lon.replace(',', '.').trim().toDoubleOrNull()
            if (la != null && lo != null) e.setLatLong(la, lo)
            else for (t in listOf(ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
                    ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
                    ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD))
                e.setAttribute(t, null)
            e.saveAttributes()
        }
        return nuovaData
    }

    /** nuova data di modifica del file (secondi), per non far rianalizzare la foto */
    fun modificata(ctx: Context, f: FotoIdx): Long? = runCatching {
        if (f.cartella == null) ctx.contentResolver.query(f.uri, arrayOf(MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        } else ctx.contentResolver.query(f.uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) / 1000 else null
        }
    }.getOrNull()
}
