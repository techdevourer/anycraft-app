package com.techdevourer.anycraft.map

import android.content.Context
import android.graphics.BitmapFactory
import android.net.http.HttpResponseCache
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.techdevourer.anycraft.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class Tile(val zoom: Int, val x: Int, val y: Int)

/**
 * Loads the map from the internet and keeps it on the phone as long as the server allows. As map servers
 * ask for, it names the app in every request, and never loads areas that nobody is looking at.
 */
class TileStore(context: Context, start: TileSource = TileSource.BUILT_IN) {
    private val painter = MapPainter(context.resources.displayMetrics.density)
    private val pictures = object : LruCache<Tile, ImageBitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: Tile, value: ImageBitmap) = value.width * value.height * 2
    }
    private val shapes = LruCache<Tile, VectorTile>(12)
    private val names = LruCache<Tile, List<MapName>>(40)
    private val waiting = ConcurrentHashMap.newKeySet<Tile>()
    private val retryAt = ConcurrentHashMap<Tile, Long>()

    /** Newest request first: after a quick swipe the visible part matters most. */
    private val newestFirst = object : LinkedBlockingDeque<Runnable>() {
        override fun offer(task: Runnable) = offerFirst(task)
    }
    private val workers = ThreadPoolExecutor(2, 2, 5, TimeUnit.SECONDS, newestFirst).apply { allowCoreThreadTimeOut(true) }

    var source by mutableStateOf(start)
        private set

    /** Changes whenever a tile arrives, so a drawing that reads it is drawn again. */
    val version = mutableIntStateOf(0)

    /** The last download failed, most likely because the phone has no internet. */
    val offline = mutableStateOf(false)

    init {
        if (HttpResponseCache.getInstalled() == null) runCatching {
            HttpResponseCache.install(File(context.cacheDir, "map"), DISK_BYTES)
        }
    }

    fun use(new: TileSource) {
        if (new == source) return
        source = new
        cancelWaiting()
        retryAt.clear()
        pictures.evictAll()
        shapes.evictAll()
        names.evictAll()
        version.intValue++
    }

    fun cached(tile: Tile): ImageBitmap? = pictures[tile]

    /** The names in the part of the map around [tile]. Picture tiles have theirs in the picture. */
    fun names(tile: Tile): List<MapName> = names[onServer(tile)].orEmpty()

    /** The tile that the server has for this place: itself, or the bigger one around it. */
    fun onServer(tile: Tile): Tile {
        val up = (tile.zoom - source.lastLevel).coerceAtLeast(0)
        return Tile(tile.zoom - up, tile.x shr up, tile.y shr up)
    }

    /** Returns the tile, or null after asking for it. */
    fun get(tile: Tile): ImageBitmap? {
        pictures[tile]?.let { return it }
        if ((retryAt[tile] ?: 0) <= SystemClock.elapsedRealtime() && waiting.add(tile)) {
            workers.execute { load(tile, source) }
        }
        return null
    }

    /** Forgets requests that have not started, for example after zooming away. */
    fun cancelWaiting() {
        newestFirst.clear()
        waiting.clear()
    }

    private fun load(tile: Tile, from: TileSource) {
        val picture = runCatching {
            if (from.vector) paint(tile, from) else download(from.address(tile)).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }.getOrNull()?.asImageBitmap()
        waiting.remove(tile)
        if (from != source) return // the map server was changed in the meantime
        if (picture != null) {
            pictures.put(tile, picture)
            retryAt.remove(tile)
        } else {
            retryAt[tile] = SystemClock.elapsedRealtime() + RETRY_MS
        }
        offline.value = picture == null
        version.intValue++
    }

    private fun paint(tile: Tile, from: TileSource) = onServer(tile).let { painter.paint(tile, shapes(it, from), it) }

    private val shapesLock = Any()

    /** Up close, many tiles are painted from the same download, so it is kept and only made once. */
    private fun shapes(tile: Tile, from: TileSource): VectorTile {
        shapes[tile]?.let { return it }
        synchronized(shapesLock) {
            shapes[tile]?.let { return it }
            return VectorTile.parse(download(from.address(tile)), MapPainter.LAYERS).also {
                if (from == source) {
                    names.put(tile, MapName.collect(it, tile))
                    shapes.put(tile, it)
                }
            }
        }
    }

    private fun download(address: String): ByteArray {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        return when (val code = connection.responseCode) {
            // Reading to the end is what lets Android's cache keep the tile.
            HttpURLConnection.HTTP_OK -> connection.inputStream.use { it.readBytes() }
            HttpURLConnection.HTTP_NO_CONTENT -> ByteArray(0) // an empty part of the map
            else -> {
                connection.disconnect()
                throw IOException("HTTP $code")
            }
        }
    }

    private companion object {
        const val USER_AGENT = "AnyCraft-Android/${BuildConfig.VERSION_NAME}"
        const val MEMORY_BYTES = 48 * 1024 * 1024
        const val DISK_BYTES = 60L * 1024 * 1024
        const val RETRY_MS = 8000L
    }
}
