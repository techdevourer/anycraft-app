package com.techdevourer.anycraft.map

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.hypot

/** A name on the map. [points] are x, y on the 0..1 world square: one point, or the line of a street. */
class MapName(val text: String, val style: Style, val order: Int, val fromZoom: Double, val points: DoubleArray) {
    enum class Style(val size: Float, val color: Int, val bold: Boolean = false) {
        CITY(17f, 0xFF2B2630.toInt(), true), TOWN(14f, 0xFF3A3440.toInt(), true), VILLAGE(12.5f, 0xFF4A4350.toInt(), true),
        WATER(12f, 0xFF2F6DA3.toInt()), STREET(11f, 0xFF4B4650.toInt()), PEAK(11f, 0xFF6B5433.toInt()), PLACE(10.5f, 0xFF6A5570.toInt()),
    }

    val left = points.filterIndexed { i, _ -> i % 2 == 0 }.min()
    val right = points.filterIndexed { i, _ -> i % 2 == 0 }.max()
    val top = points.filterIndexed { i, _ -> i % 2 == 1 }.min()
    val bottom = points.filterIndexed { i, _ -> i % 2 == 1 }.max()

    companion object {
        /** Collects the names in a tile, the most important first. */
        fun collect(data: VectorTile, tile: Tile): List<MapName> {
            val names = ArrayList<MapName>()
            fun add(layer: String, choose: (VectorTile.Feature) -> Triple<Style, Int, Double>?) {
                val across = data.extent(layer).toDouble() * (1 shl tile.zoom)
                val startX = tile.x.toDouble() / (1 shl tile.zoom)
                val startY = tile.y.toDouble() / (1 shl tile.zoom)
                for (feature in data.features(layer)) {
                    val text = feature.text("name")?.takeIf { it.isNotBlank() } ?: continue
                    val (style, order, fromZoom) = choose(feature) ?: continue
                    for (part in feature.parts) {
                        names += MapName(text, style, order, fromZoom, DoubleArray(part.size) { i ->
                            (if (i % 2 == 0) startX else startY) + part[i] / across
                        })
                    }
                }
            }
            add("place") { place ->
                val rank = place.number("rank") ?: 20
                when (place.text("class")) {
                    "continent", "country" -> Triple(Style.CITY, 0, 0.0)
                    "state", "province" -> Triple(Style.VILLAGE, 40, 5.0)
                    "city" -> Triple(Style.CITY, 10 + rank, 0.0)
                    "town" -> Triple(Style.TOWN, 40 + rank, 0.0)
                    "village" -> Triple(Style.VILLAGE, 70 + rank, 0.0)
                    else -> Triple(Style.VILLAGE, 100 + rank, 13.0)
                }
            }
            add("water_name") { Triple(Style.WATER, 60, 0.0) }
            add("mountain_peak") { Triple(Style.PEAK, 150 + (it.number("rank") ?: 9), 12.0) }
            add("transportation_name") { road ->
                when (road.text("class")) {
                    "ferry" -> null
                    "motorway", "trunk", "primary" -> Triple(Style.STREET, 200, 12.0)
                    "secondary", "tertiary" -> Triple(Style.STREET, 210, 13.5)
                    "path", "track", "service" -> Triple(Style.STREET, 240, 16.0)
                    else -> Triple(Style.STREET, 220, 14.5)
                }
            }
            add("poi") { poi ->
                val rank = poi.number("rank") ?: 99
                Triple(Style.PLACE, 300 + rank, if (rank <= 6) 16.0 else if (rank <= 25) 17.0 else 18.0)
            }
            return names.sortedBy { it.order }
        }
    }
}

/** Writes names over the map, the most important first, and leaves out those that would cover another one. */
class NameWriter(private val density: Float) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val taken = ArrayList<RectF>()
    private val written = HashMap<String, MutableList<Pair<Float, Float>>>()
    private val line = Path()
    private val piece = Path()
    private val measure = PathMeasure()
    private val spot = FloatArray(2)

    /** [x] and [y] turn a place on the 0..1 world square into a place on the screen. */
    fun write(canvas: Canvas, names: List<MapName>, zoom: Double, width: Float, height: Float, x: (Double) -> Float, y: (Double) -> Float) {
        taken.clear()
        written.clear()
        for (name in names) {
            if (zoom < name.fromZoom) continue
            if (x(name.right) < 0 || x(name.left) > width || y(name.bottom) < 0 || y(name.top) > height) continue
            ink.textSize = name.style.size * density
            ink.typeface = if (name.style.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (name.points.size == 2) writeAt(canvas, name, x(name.points[0]), y(name.points[1]))
            else writeAlong(canvas, name, width, height, x, y)
        }
    }

    private fun writeAt(canvas: Canvas, name: MapName, x: Float, y: Float) {
        val lines = wrap(name.text)
        val lineHeight = ink.textSize * 1.15f
        val half = lines.maxOf(ink::measureText) / 2
        val top = y - lineHeight * lines.size / 2
        if (!take(name, x, y, RectF(x - half, top, x + half, top + lineHeight * lines.size))) return
        lines.forEachIndexed { i, text ->
            paintTwice(name) { canvas.drawText(text, x, top + lineHeight * (i + 0.8f), ink) }
        }
    }

    /** Long names of places go on two or three lines. */
    private fun wrap(text: String): List<String> {
        val lines = ArrayList<String>()
        for (word in text.split(" ")) {
            val last = lines.lastOrNull()
            if (last != null && last.length + word.length < 16) lines[lines.lastIndex] = "$last $word" else lines += word
        }
        return lines
    }

    /** Street names follow the street, and long streets get their name more than once. */
    private fun writeAlong(canvas: Canvas, name: MapName, width: Float, height: Float, x: (Double) -> Float, y: (Double) -> Float) {
        val points = name.points
        val last = points.size - 2
        val backwards = x(points[last]) < x(points[0]) // the text must not be upside down
        line.rewind()
        for (i in 0..last step 2) {
            val at = if (backwards) last - i else i
            if (i == 0) line.moveTo(x(points[at]), y(points[at + 1])) else line.lineTo(x(points[at]), y(points[at + 1]))
        }
        measure.setPath(line, false)
        val length = measure.length
        val textWidth = ink.measureText(name.text)
        if (length < textWidth * 1.1f) return
        val times = maxOf(1, (length / (textWidth + 220 * density)).toInt()).coerceAtMost(60)
        for (n in 0 until times) {
            val middle = length * (n + 0.5f) / times
            measure.getPosTan(middle, spot, null)
            val atX = spot[0]
            val atY = spot[1]
            if (atX < 0 || atX > width || atY < 0 || atY > height) continue
            measure.getPosTan(middle - textWidth / 2, spot, null)
            val startX = spot[0]
            val startY = spot[1]
            measure.getPosTan(middle + textWidth / 2, spot, null)
            // Around a sharp bend the letters would fall over each other.
            if (hypot(spot[0] - startX, spot[1] - startY) < textWidth * 0.9f) continue
            val space = ink.textSize * 0.6f
            val box = RectF(
                minOf(startX, spot[0]) - space, minOf(startY, spot[1]) - space,
                maxOf(startX, spot[0]) + space, maxOf(startY, spot[1]) + space,
            )
            if (!take(name, atX, atY, box)) continue
            piece.rewind()
            measure.getSegment(middle - textWidth * 0.55f, middle + textWidth * 0.55f, piece, true)
            paintTwice(name) { canvas.drawTextOnPath(name.text, piece, 0f, ink.textSize * 0.35f, ink) }
        }
    }

    /** Reserves the box, unless something is there or the same name is close by (streets come in many pieces). */
    private fun take(name: MapName, x: Float, y: Float, box: RectF): Boolean {
        val same = written.getOrPut(name.text) { ArrayList() }
        if (same.any { (otherX, otherY) -> hypot(x - otherX, y - otherY) < 200 * density }) return false
        if (taken.any { RectF.intersects(it, box) }) return false
        same += x to y
        taken += box
        return true
    }

    private inline fun paintTwice(name: MapName, draw: () -> Unit) {
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 2.6f * density
        ink.strokeJoin = Paint.Join.ROUND
        ink.color = 0xE6FFFFFF.toInt()
        draw()
        ink.style = Paint.Style.FILL
        ink.color = name.style.color
        draw()
    }
}
