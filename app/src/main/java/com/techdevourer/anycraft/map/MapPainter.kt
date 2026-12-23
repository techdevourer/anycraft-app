package com.techdevourer.anycraft.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.max
import kotlin.math.pow

/** Paints vector tiles in the OpenMapTiles layout (openmaptiles.org/schema) as map pictures, without the names. */
class MapPainter(private val density: Float) {
    private class Road(val width: Float, val fill: Int, val edge: Int, val dashed: Boolean = false)

    /**
     * Paints [tile]. The shapes come from [data], which is the same tile, or a bigger one around it when the
     * server has no more detail.
     */
    fun paint(tile: Tile, data: VectorTile, dataTile: Tile): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.RGB_565)
        Sheet(Canvas(bitmap), tile, data, tile.zoom - dataTile.zoom).paint()
        return bitmap
    }

    private inner class Sheet(private val canvas: Canvas, private val tile: Tile, private val data: VectorTile, private val deeper: Int) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        private var scale = 1f
        private var shiftX = 0f
        private var shiftY = 0f

        fun paint() {
            canvas.drawColor(LAND)
            areas("landcover") { LANDCOVER[it.text("class")] }
            areas("landuse") { LANDUSE[it.text("class")] }
            areas("park") { PARK }
            areas("water") { WATER }
            for (river in visible("waterway")) {
                stroke(river, WATER, if (river.text("class") == "river") roadWidth(9f) else roadWidth(3f))
            }
            areas("aeroway") { AIRPORT }
            visible("aeroway").filter { it.shape == VectorTile.LINE }.forEach { stroke(it, AIRPORT_LINE, roadWidth(16f)) }
            buildings()
            roads()
            borders()
        }

        /** The features of a layer that touch this tile. */
        private fun visible(layer: String): List<VectorTile.Feature> {
            val extent = data.extent(layer)
            val parts = 1 shl deeper
            scale = SIZE.toFloat() * parts / extent
            shiftX = -SIZE.toFloat() * (tile.x and (parts - 1))
            shiftY = -SIZE.toFloat() * (tile.y and (parts - 1))
            val margin = 24 * density / scale
            val left = -shiftX / scale - margin
            val top = -shiftY / scale - margin
            val size = SIZE / scale + 2 * margin
            return data.features(layer).filter {
                it.right >= left && it.left <= left + size && it.bottom >= top && it.top <= top + size
            }
        }

        private fun path(feature: VectorTile.Feature, closed: Boolean): Path {
            val path = Path()
            for (part in feature.parts) {
                path.moveTo(part[0] * scale + shiftX, part[1] * scale + shiftY)
                for (i in 2 until part.size step 2) path.lineTo(part[i] * scale + shiftX, part[i + 1] * scale + shiftY)
                if (closed) path.close()
            }
            return path
        }

        private fun areas(layer: String, color: (VectorTile.Feature) -> Int?) {
            for (feature in visible(layer)) {
                if (feature.shape != VectorTile.AREA) continue
                fill.color = color(feature) ?: continue
                canvas.drawPath(path(feature, closed = true), fill)
            }
        }

        private fun stroke(feature: VectorTile.Feature, color: Int, width: Float, dash: Float = 0f) {
            if (feature.shape != VectorTile.LINE) return
            line.color = color
            line.strokeWidth = width
            line.strokeCap = if (dash > 0) Paint.Cap.BUTT else Paint.Cap.ROUND
            line.pathEffect = if (dash > 0) DashPathEffect(floatArrayOf(dash, dash * 0.7f), 0f) else null
            canvas.drawPath(path(feature, closed = false), line)
        }

        /** Widths are given in dp for zoom level 18 and shrink towards the overview. */
        private fun roadWidth(at18: Float) = max(at18 * 1.5f.pow(tile.zoom + 1 - 18), 0.7f) * density

        private fun buildings() {
            for (building in visible("building")) {
                if (building.shape != VectorTile.AREA) continue
                val outline = path(building, closed = true)
                fill.color = BUILDING
                canvas.drawPath(outline, fill)
                line.color = BUILDING_EDGE
                line.strokeWidth = 0.7f * density
                line.pathEffect = null
                canvas.drawPath(outline, line)
            }
        }

        private fun roads() {
            areas("transportation") { FOOTWAY_AREA }
            val roads = visible("transportation")
                .filter { it.shape == VectorTile.LINE && it.text("class") in ROADS }
                // Small roads first. Bridges come last because they pass over the others.
                .sortedBy { ROAD_ORDER.getValue(it.text("class")!!) + if (it.text("brunnel") == "bridge") 100 else 0 }
            // All edges first, so that crossings stay open.
            for (road in roads) {
                val style = ROADS.getValue(road.text("class")!!)
                if (style.edge != 0) stroke(road, style.edge, roadWidth(width(road, style)) + 1.6f * density)
            }
            for (road in roads) {
                val style = ROADS.getValue(road.text("class")!!)
                val tunnel = road.text("brunnel") == "tunnel"
                val width = roadWidth(width(road, style))
                val color = if (tunnel) blend(style.fill, LAND) else style.fill
                stroke(road, color, width, dash = if (style.dashed) 4 * density else 0f)
            }
        }

        private fun width(road: VectorTile.Feature, style: Road) = if (road.number("ramp") == 1) style.width * 0.6f else style.width

        private fun borders() {
            for (border in visible("boundary")) {
                if ((border.number("admin_level") ?: 9) > 4 || border.number("maritime") == 1) continue
                stroke(border, BORDER, 1.2f * density, dash = 6 * density)
            }
        }
    }

    companion object {
        const val SIZE = 512

        /** The layers that are drawn, here or as names. */
        val LAYERS = setOf(
            "landcover", "landuse", "park", "water", "waterway", "aeroway", "building", "transportation", "boundary",
            "transportation_name", "place", "water_name", "poi", "mountain_peak",
        )

        private const val LAND = 0xFFF4F0E8.toInt()
        private const val WATER = 0xFF9DCBF0.toInt()
        private const val PARK = 0xFFCDE6B8.toInt()
        private const val AIRPORT = 0xFFE4E2EA.toInt()
        private const val AIRPORT_LINE = 0xFFC9C6D3.toInt()
        private const val BUILDING = 0xFFDCD2C6.toInt()
        private const val BUILDING_EDGE = 0xFFC4B7A7.toInt()
        private const val FOOTWAY_AREA = 0xFFEDE8EE.toInt()
        private const val BORDER = 0xFF9A7BA8.toInt()

        private val LANDCOVER = mapOf(
            "wood" to 0xFFB9DBA4.toInt(), "grass" to 0xFFD6EBC1.toInt(), "farmland" to 0xFFEDF0D3.toInt(),
            "sand" to 0xFFF6EAC0.toInt(), "rock" to 0xFFE0DCD5.toInt(), "ice" to 0xFFEAF5FA.toInt(),
            "wetland" to 0xFFCFE6DC.toInt(),
        )
        private val LANDUSE = mapOf(
            "residential" to 0xFFECE7DE.toInt(), "suburb" to 0xFFECE7DE.toInt(), "neighbourhood" to 0xFFECE7DE.toInt(),
            "commercial" to 0xFFF0E3E3.toInt(), "retail" to 0xFFF6DFDB.toInt(), "industrial" to 0xFFE9E3EC.toInt(),
            "railway" to 0xFFE6E2E8.toInt(), "school" to 0xFFF3ECCB.toInt(), "university" to 0xFFF3ECCB.toInt(),
            "college" to 0xFFF3ECCB.toInt(), "kindergarten" to 0xFFF3ECCB.toInt(), "hospital" to 0xFFF9E2E0.toInt(),
            "cemetery" to 0xFFC6DBBE.toInt(), "stadium" to 0xFFC2E5CC.toInt(), "pitch" to 0xFFAEDFC0.toInt(),
            "playground" to 0xFFC2E5CC.toInt(), "track" to 0xFFE8CDB4.toInt(), "military" to 0xFFEFDCD6.toInt(),
            "quarry" to 0xFFD9D5CF.toInt(),
        )

        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val EDGE = 0xFFC9C0B4.toInt()

        /** Listed from the least to the most important. */
        private val ROADS = linkedMapOf(
            "path" to Road(1.6f, 0xFFB4793F.toInt(), 0, dashed = true),
            "track" to Road(2.4f, 0xFFA98246.toInt(), 0, dashed = true),
            "pier" to Road(4f, 0xFFF4F0E8.toInt(), EDGE),
            "service" to Road(6f, WHITE, EDGE),
            "minor" to Road(11f, WHITE, EDGE),
            "busway" to Road(11f, WHITE, EDGE),
            "raceway" to Road(11f, 0xFFF7C6D9.toInt(), EDGE),
            "transit" to Road(1.8f, 0xFF8D8896.toInt(), 0),
            "rail" to Road(2.2f, 0xFF6F6A78.toInt(), 0),
            "tertiary" to Road(14f, 0xFFFFFFFF.toInt(), 0xFFB5AA9B.toInt()),
            "secondary" to Road(16f, 0xFFFFF3B0.toInt(), 0xFFCDB45C.toInt()),
            "primary" to Road(18f, 0xFFFFDF94.toInt(), 0xFFD29F3E.toInt()),
            "trunk" to Road(20f, 0xFFFFC38A.toInt(), 0xFFCF7F3A.toInt()),
            "motorway" to Road(22f, 0xFFF79A8E.toInt(), 0xFFC4514A.toInt()),
        )
        private val ROAD_ORDER = ROADS.keys.withIndex().associate { it.value to it.index }

        private fun blend(a: Int, b: Int): Int = 0xFF000000.toInt() or
            ((((a shr 16 and 0xFF) + (b shr 16 and 0xFF)) / 2) shl 16) or
            ((((a shr 8 and 0xFF) + (b shr 8 and 0xFF)) / 2) shl 8) or
            (((a and 0xFF) + (b and 0xFF)) / 2)
    }
}
