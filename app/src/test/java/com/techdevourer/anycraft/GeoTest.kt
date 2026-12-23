package com.techdevourer.anycraft

import com.techdevourer.anycraft.map.GeoPoint
import com.techdevourer.anycraft.map.ageText
import com.techdevourer.anycraft.map.compassName
import com.techdevourer.anycraft.map.distanceText
import org.junit.Assert.assertEquals
import org.junit.Test

class GeoTest {
    private val paris = GeoPoint(48.8566, 2.3522)
    private val london = GeoPoint(51.5074, -0.1278)

    @Test fun distanceAndDirection() {
        assertEquals(343_556.0, paris.distanceTo(london), 500.0)
        assertEquals(330.0, paris.bearingTo(london), 0.5)
        assertEquals(148.1, london.bearingTo(paris), 0.5)
        // One thousandth of a degree north is 111 m everywhere.
        assertEquals(111.2, paris.distanceTo(paris.copy(latitude = 48.8576)), 0.1)
        assertEquals(0.0, paris.distanceTo(paris), 0.0)
        // Across the date line the short way counts.
        assertEquals(90.0, GeoPoint(0.0, 179.9).bearingTo(GeoPoint(0.0, -179.9)), 0.001)
    }

    @Test fun worldSquareMatchesTheMapTiles() {
        // Tile 12/2074/1409 holds the middle of Paris.
        assertEquals(2074, (paris.worldX * 4096).toInt())
        assertEquals(1409, (paris.worldY * 4096).toInt())
        val back = GeoPoint.fromWorld(paris.worldX, paris.worldY)
        assertEquals(paris.latitude, back.latitude, 1e-9)
        assertEquals(paris.longitude, back.longitude, 1e-9)
    }

    @Test fun names() {
        assertEquals(listOf("N", "N", "NE", "SE", "W", "N"), listOf(0.0, 22.0, 23.0, 157.0, 270.0, 359.0).map(::compassName))
        assertEquals(listOf("7 m", "999 m", "1.2 km", "343 km"), listOf(7.2, 999.0, 1234.0, 343_000.0).map(::distanceText))
        assertEquals(listOf("5 s", "2 min", "3 h", "2 days"), listOf(5L, 130L, 11_000L, 180_000L).map(::ageText))
    }
}
