package com.techdevourer.anycraft

import com.techdevourer.anycraft.map.MapName
import com.techdevourer.anycraft.map.MapPainter
import com.techdevourer.anycraft.map.Tile
import com.techdevourer.anycraft.map.TileSource
import com.techdevourer.anycraft.map.VectorTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTest {
    /** A real tile of Monaco: map data © OpenStreetMap contributors, layout © OpenMapTiles. */
    private val monaco = javaClass.getResource("/monaco.pbf")!!.readBytes()

    @Test fun realTileIsRead() {
        val tile = VectorTile.parse(monaco, MapPainter.LAYERS)
        val roads = tile.features("transportation")
        assertTrue(roads.any { it.shape == VectorTile.LINE && it.text("class") == "primary" })
        assertTrue(tile.features("water").all { it.shape == VectorTile.AREA })
        assertEquals(4096, tile.extent("water"))
        for (road in roads) assertTrue(road.left in -400..road.right && road.right <= 4500 && road.top in -400..road.bottom)
    }

    @Test fun placesAreWhereTheyShouldBe() {
        val at = Tile(12, 2132, 1493)
        val monaco = MapName.collect(VectorTile.parse(monaco, MapPainter.LAYERS), at).first { it.text == "Monaco" }
        val longitude = monaco.points[0] * 360 - 180
        assertEquals(7.42, longitude, 0.02)
        assertTrue(monaco.points[1] * 4096 in 1493.0..1494.0)
    }

    @Test fun damagedTileThrows() {
        assertThrows(RuntimeException::class.java) { VectorTile.parse(monaco.copyOf(monaco.size - 7), MapPainter.LAYERS) }
        assertTrue(VectorTile.parse(ByteArray(0), MapPainter.LAYERS).features("water").isEmpty())
    }

    @Test fun mapServerAddressIsChecked() {
        assertTrue(TileSource.BUILT_IN.usable)
        assertFalse(TileSource("http://example.com/{z}/{x}/{y}.png", "x").usable)
        assertFalse(TileSource("https://example.com/{z}/{x}.png", "x").usable)
        assertFalse(TileSource("https://example.com/{z}/{x}/{y}.png", "").usable)
        assertEquals("https://example.com/3/4/5.png", TileSource("https://example.com/{z}/{x}/{y}.png", "x").address(Tile(3, 4, 5)))
    }
}
