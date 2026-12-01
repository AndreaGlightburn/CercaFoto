package eu.iz2oii.cercafoto

import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import org.apache.commons.imaging.Imaging
import org.apache.commons.imaging.formats.jpeg.JpegImageMetadata
import org.apache.commons.imaging.formats.jpeg.exif.ExifRewriter
import org.apache.commons.imaging.formats.tiff.constants.ExifTagConstants
import org.apache.commons.imaging.formats.tiff.constants.TiffDirectoryConstants
import org.apache.commons.imaging.formats.tiff.constants.TiffTagConstants
import org.apache.commons.imaging.formats.tiff.write.TiffOutputSet
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Lettura e modifica dei metadati principali (solo JPEG, senza ricomprimere l'immagine) */
object Metadati {
    data class Modificabili(
        val data: String = "",          // "aaaa-mm-gg hh:mm:ss" (ora locale)
        val lat: String = "", val lon: String = "",
        val descrizione: String = "", val autore: String = "", val copyright: String = "",
    )

    private val fmtVista get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ITALY)
    private val fmtExif get() = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)

    /** toglie la posizione: removeDirectory se la libreria lo offre, altrimenti svuota la cartella GPS */
    private fun togliGps(os: TiffOutputSet) {
        val tolto = runCatching { os.javaClass.getMethod("removeDirectory", Int::class.javaPrimitiveType).invoke(os, TiffDirectoryConstants.DIRECTORY_TYPE_GPS) }.isSuccess
        if (tolto) return
        val d = runCatching { os.javaClass.methods.first { it.name.equals("getGpsDirectory", true) && it.parameterCount == 0 }.invoke(os) as? org.apache.commons.imaging.formats.tiff.write.TiffOutputDirectory }.getOrNull() ?: return
        for (t in d.fields.map { it.tag }) d.removeField(t)
    }

    fun modificabile(f: File) = f.extension.lowercase() in setOf("jpg", "jpeg") && f.canWrite()

    fun leggi(f: File): Modificabili = runCatching {
        val m = ImageMetadataReader.readMetadata(f)
        val d0 = m.getFirstDirectoryOfType(ExifIFD0Directory::class.java)
        val sub = m.getFirstDirectoryOfType(ExifSubIFDDirectory::class.java)
        val g = m.getFirstDirectoryOfType(GpsDirectory::class.java)?.geoLocation?.takeIf { !it.isZero }
        Modificabili(
            sub?.getDateOriginal(TimeZone.getDefault())?.let { fmtVista.format(it) } ?: "",
            g?.let { "%.6f".format(Locale.US, it.latitude) } ?: "", g?.let { "%.6f".format(Locale.US, it.longitude) } ?: "",
            d0?.getString(ExifIFD0Directory.TAG_IMAGE_DESCRIPTION)?.trim() ?: "",
            d0?.getString(ExifIFD0Directory.TAG_ARTIST)?.trim() ?: "",
            d0?.getString(ExifIFD0Directory.TAG_COPYRIGHT)?.trim() ?: "",
        )
    }.getOrDefault(Modificabili())

    /** Controlla i valori; ritorna un messaggio d'errore o null */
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

    /** Scrive i metadati nel file (copia temporanea poi sostituzione); ritorna la nuova data di scatto in ms, se impostata */
    fun scrivi(f: File, m: Modificabili): Long? {
        verifica(m)?.let { error(it) }
        val meta = Imaging.getMetadata(f) as? JpegImageMetadata
        val os = meta?.exif?.outputSet ?: TiffOutputSet()
        val root = os.getOrCreateRootDirectory()
        val exif = os.getOrCreateExifDirectory()
        var nuovaData: Long? = null
        // data di scatto
        exif.removeField(ExifTagConstants.EXIF_TAG_DATE_TIME_ORIGINAL)
        exif.removeField(ExifTagConstants.EXIF_TAG_DATE_TIME_DIGITIZED)
        if (m.data.isNotBlank()) {
            val d = fmtVista.parse(m.data.trim())
            nuovaData = d.time
            val s = fmtExif.format(d)
            exif.add(ExifTagConstants.EXIF_TAG_DATE_TIME_ORIGINAL, s)
            exif.add(ExifTagConstants.EXIF_TAG_DATE_TIME_DIGITIZED, s)
        }
        // testi
        for ((tag, v) in listOf(TiffTagConstants.TIFF_TAG_IMAGE_DESCRIPTION to m.descrizione, TiffTagConstants.TIFF_TAG_ARTIST to m.autore,
            TiffTagConstants.TIFF_TAG_COPYRIGHT to m.copyright)) {
            root.removeField(tag)
            if (v.isNotBlank()) root.add(tag, v.trim())
        }
        // posizione
        val la = m.lat.replace(',', '.').trim().toDoubleOrNull(); val lo = m.lon.replace(',', '.').trim().toDoubleOrNull()
        togliGps(os)
        if (la != null && lo != null) os.setGpsInDegrees(lo, la)
        val tmp = File(f.parentFile, ".${f.name}.cercafoto.tmp")
        tmp.outputStream().buffered().use { ExifRewriter().updateExifMetadataLossless(f, it, os) }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return nuovaData
    }
}
