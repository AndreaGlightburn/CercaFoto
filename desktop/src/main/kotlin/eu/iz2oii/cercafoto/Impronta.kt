package eu.iz2oii.cercafoto

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Impronta del file (uguale a quella calcolata dall'app Android): SHA-1 di dimensione + primi e ultimi 16 KB, primi 8 byte.
 * Riconosce la stessa foto spostata, copiata o rinominata; si leggono solo 32 KB.
 */
object Impronta {
    fun di(f: File): Long {
        RandomAccessFile(f, "r").use { r ->
            val n = r.length()
            if (n <= 0L) return 0L
            val md = MessageDigest.getInstance("SHA-1")
            md.update(ByteBuffer.allocate(8).putLong(n).array())
            val b = ByteArray(16384)
            fun leggi(pos: Long) { r.seek(pos); var k = 0; while (k < b.size) { val x = r.read(b, k, b.size - k); if (x <= 0) break; k += x }; md.update(b, 0, k) }
            leggi(0L)
            if (n > 16384L) leggi(maxOf(16384L, n - 16384L))
            val h = md.digest()
            var x = 0L; for (i in 0 until 8) x = (x shl 8) or (h[i].toLong() and 0xff)
            return if (x == 0L) 1L else x
        }
    }
}
