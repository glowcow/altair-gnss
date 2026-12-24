package dev.glowcow.altairgnss.maps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection

/**
 * Tiles of OpenStreetMap's standard map, kept on the phone once downloaded: the tile server asks
 * its users to cache and to say who they are. [agent] is that name.
 */
class TileStore(private val dir: File, private val agent: String) {

    /** The tile from the cache, else from the network; null when it cannot be had. */
    suspend fun tile(zoom: Int, x: Int, y: Int): Bitmap? = withContext(Dispatchers.IO) {
        val side = 1 shl zoom
        if (y !in 0 until side) return@withContext null
        val column = x.mod(side)
        val file = File(dir, "$zoom/$column/$y.png")
        if (file.isFile) {
            BitmapFactory.decodeFile(file.path)?.let { picture ->
                // When it was last used, for the oldest to go first.
                file.setLastModified(System.currentTimeMillis())
                return@withContext picture
            }
            file.delete()
        }
        runCatching { download(zoom, column, y, file) }
        if (downloads.getAndIncrement() % TRIM_EVERY == 0) trim()
        if (file.isFile) BitmapFactory.decodeFile(file.path) else null
    }

    private val downloads = AtomicInteger()

    /** Brings the cache back under its limit, the tiles unused the longest first. */
    private fun trim() {
        val files = dir.walkTopDown().filter { it.isFile }.map { Triple(it, it.lastModified(), it.length()) }.toList()
        var total = files.sumOf { it.third }
        if (total <= MAX_BYTES) return
        for ((file, _, length) in files.sortedBy { it.second }) {
            if (total <= MAX_BYTES * 4 / 5) return
            if (file.delete()) total -= length
        }
    }

    private fun download(zoom: Int, x: Int, y: Int, into: File) {
        val connection = URL("https://tile.openstreetmap.org/$zoom/$x/$y.png").openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", agent)
            if (connection.responseCode != 200) error("HTTP ${connection.responseCode}")
            into.parentFile?.mkdirs()
            // Two pages may ask for one tile at once, so each writes a file of its own.
            val part = File.createTempFile("$y-", ".part", into.parentFile)
            try {
                connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                if (!part.renameTo(into)) error("cannot store the tile")
            } finally {
                part.delete()
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Bytes the cache takes. */
    suspend fun size(): Long = withContext(Dispatchers.IO) { dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    suspend fun clear() = withContext(Dispatchers.IO) {
        dir.deleteRecursively()
        Unit
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val MAX_BYTES = 200L * 1024 * 1024
        const val TRIM_EVERY = 64
    }
}
