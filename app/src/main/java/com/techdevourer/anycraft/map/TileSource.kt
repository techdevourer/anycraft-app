package com.techdevourer.anycraft.map

import com.techdevourer.anycraft.BuildConfig

/**
 * Where the map comes from, and whom to credit for it. The address can point to vector tiles in the
 * OpenMapTiles layout (.pbf), or to ready-made pictures.
 */
data class TileSource(private val address: String, val credit: String) {
    val usable: Boolean
        get() = address.startsWith("https://") && listOf("{z}", "{x}", "{y}").all { it in address } && credit.isNotBlank()

    val vector: Boolean get() = ".pbf" in address

    /** How wide one tile is shown on the screen, in pixels, when the map is not between two zoom levels. */
    val tileSize: Int get() = if (vector) MapPainter.SIZE else 256

    /** The most detailed level that the server has. */
    val lastLevel: Int get() = if (vector) 14 else 19

    fun address(tile: Tile): String = address
        .replace("{z}", tile.zoom.toString())
        .replace("{x}", tile.x.toString())
        .replace("{y}", tile.y.toString())

    companion object {
        /** Used until the newest release names another one. */
        val BUILT_IN = TileSource(BuildConfig.MAP_TILES, BuildConfig.MAP_CREDIT)
    }
}
