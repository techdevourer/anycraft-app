package com.techdevourer.anycraft.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techdevourer.anycraft.map.GeoPoint
import com.techdevourer.anycraft.map.NameWriter
import com.techdevourer.anycraft.map.PhoneLocation
import com.techdevourer.anycraft.map.Tile
import com.techdevourer.anycraft.map.TileSource
import com.techdevourer.anycraft.map.TileStore
import com.techdevourer.anycraft.map.ageText
import com.techdevourer.anycraft.map.compassName
import com.techdevourer.anycraft.map.distanceText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private const val WORLD_AT_ZOOM_0 = 256 // pixels
private const val CLOSEST_ZOOM = 19.0

/** What the map shows of the craft. The position can be an old one, when the craft was lost. */
data class CraftOnMap(
    val position: GeoPoint,
    val ageSeconds: Long,
    val live: Boolean,
    val heading: Int?,
    val speedKmh: Int?,
)

data class PhoneOnMap(val position: GeoPoint, val accuracyM: Float)

/** The visible part of the map: its middle on the 0..1 world square, and the zoom level. */
private class MapView {
    var x by mutableDoubleStateOf(0.5)
    var y by mutableDoubleStateOf(0.4)
    var zoom by mutableDoubleStateOf(2.0)
    var size by mutableStateOf(IntSize.Zero)

    val worldPixels: Double get() = WORLD_AT_ZOOM_0 * 2.0.pow(zoom)

    fun show(point: GeoPoint, atLeastZoom: Double) {
        x = point.worldX
        y = point.worldY
        zoom = max(zoom, atLeastZoom)
    }

    fun showBoth(a: GeoPoint, b: GeoPoint) {
        x = (a.worldX + b.worldX) / 2
        y = (a.worldY + b.worldY) / 2
        val spanX = max(abs(a.worldX - b.worldX), 1e-9)
        val spanY = max(abs(a.worldY - b.worldY), 1e-9)
        val fit = min(size.width * 0.6 / spanX, size.height * 0.4 / spanY) / WORLD_AT_ZOOM_0
        zoom = log2(fit).coerceIn(MIN_ZOOM, CLOSE_ZOOM)
    }

    /** Zooms while the place under [focus] stays where it is. */
    fun zoomBy(factor: Double, focus: Offset) {
        val dx = focus.x - size.width / 2.0
        val dy = focus.y - size.height / 2.0
        val before = worldPixels
        zoom = (zoom + log2(factor)).coerceIn(MIN_ZOOM, CLOSEST_ZOOM)
        val change = 1 / before - 1 / worldPixels
        moveTo(x + dx * change, y + dy * change)
    }

    fun drag(by: Offset) = moveTo(x - by.x / worldPixels, y - by.y / worldPixels)

    private fun moveTo(newX: Double, newY: Double) {
        x = newX - floor(newX)
        y = newY.coerceIn(0.0, 1.0)
    }

    fun toScreen(point: GeoPoint): Offset {
        var dx = point.worldX - x
        dx -= Math.rint(dx) // the short way around the world
        return Offset(
            (size.width / 2.0 + dx * worldPixels).toFloat(),
            (size.height / 2.0 + (point.worldY - y) * worldPixels).toFloat(),
        )
    }

    companion object {
        const val MIN_ZOOM = 2.0
        const val CLOSE_ZOOM = 18.0
    }
}

@Composable
fun MapScreen(
    craft: CraftOnMap?,
    phone: PhoneOnMap?,
    locationAllowed: Boolean,
    /** Shown when the craft's position is not known, for example "Waiting for satellites". */
    craftProblem: String?,
    tiles: TileStore,
    onPermission: () -> Unit,
    onClose: () -> Unit,
) {
    val view = remember { MapView() }
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val writer = remember(density) { NameWriter(density) }
    var placed by remember { mutableStateOf(false) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onPermission() }

    fun showEverything() {
        when {
            craft != null && phone != null -> view.showBoth(craft.position, phone.position)
            craft != null -> view.show(craft.position, 17.0)
            phone != null -> view.show(phone.position, 16.0)
        }
    }

    LaunchedEffect(Unit) { if (!locationAllowed) askPermission.launch(PhoneLocation.PERMISSIONS) }
    // Move there by itself once, as soon as there is something to show. After that the map belongs to the user.
    LaunchedEffect(craft != null, phone != null, view.size) {
        if (!placed && view.size != IntSize.Zero && (craft != null || phone != null)) {
            showEverything()
            placed = craft != null && phone != null
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFFDDDDDD))) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { view.size = it }
                .pointerInput(Unit) {
                    detectTransformGestures { focus, move, zoom, _ ->
                        placed = true
                        view.drag(move)
                        if (zoom != 1f) view.zoomBy(zoom.toDouble(), focus)
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { view.zoomBy(2.0, it) }) },
        ) {
            tiles.version.intValue // draw again when a tile arrives
            drawTiles(view, tiles)
            if (tiles.source.vector) drawNames(view, tiles, writer)
            val craftAt = craft?.let { view.toScreen(it.position) }
            val phoneAt = phone?.let { view.toScreen(it.position) }
            if (craftAt != null && phoneAt != null) drawLine(
                Color(0xCC5B21B6), phoneAt, craftAt, 3.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx())),
            )
            if (phoneAt != null) drawPhone(phoneAt, metersToPixels(view, phone))
            if (craftAt != null) drawCraft(craftAt, craft)
        }

        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AnyCraftTitle(
                    24.sp,
                    Modifier.background(Color(0xE608070C), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                )
                ButtonRow {
                    RainbowButton("CRAFT", enabled = craft != null) { craft?.let { view.show(it.position, 17.0) } }
                    RainbowButton("ME", enabled = phone != null || !locationAllowed) {
                        if (phone != null) view.show(phone.position, 17.0) else askPermission.launch(PhoneLocation.PERMISSIONS)
                    }
                    RainbowButton("BOTH", enabled = craft != null && phone != null) { showEverything() }
                    RainbowButton("GOOGLE MAPS", enabled = craft != null) { craft?.let { openGoogleMaps(context, it.position) } }
                    RainbowButton("BACK", onClick = onClose)
                }
            }
            if (tiles.offline.value) Plate("No map. Is the phone's internet on?", Modifier.padding(top = 8.dp), color = Palette.warn)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    toCraft(craft, phone)?.let { Plate(it, big = true) }
                    Plate(craftText(craft, craftProblem), color = if (craft?.live == true) Palette.text else Palette.warn)
                    if (!locationAllowed) Plate("Press ME to allow this phone's location", color = Palette.warn)
                    else if (phone == null) Plate("Looking for this phone's location. Is location switched on?", color = Palette.warn)
                }
                Plate(
                    tiles.source.credit,
                    Modifier.clickable { openLink(context, OSM_COPYRIGHT) },
                )
            }
        }
    }
}

private fun toCraft(craft: CraftOnMap?, phone: PhoneOnMap?): String? {
    if (craft == null || phone == null) return null
    val distance = phone.position.distanceTo(craft.position)
    if (distance < 3) return "The craft is right here"
    val direction = phone.position.bearingTo(craft.position)
    return "Craft: ${distanceText(distance)} to the ${compassName(direction)} (${direction.roundToInt() % 360}°)"
}

private fun craftText(craft: CraftOnMap?, problem: String?): String {
    if (craft == null) return problem ?: "The craft's position is not known yet"
    val place = String.format(Locale.US, "%.5f, %.5f", craft.position.latitude, craft.position.longitude)
    if (!craft.live) return "Last seen ${ageText(craft.ageSeconds)} ago at $place"
    return listOfNotNull(
        craft.speedKmh?.let { "$it km/h" },
        craft.heading?.let { "facing ${compassName(it.toDouble())} $it°" },
        place,
    ).joinToString("  ")
}

private fun DrawScope.drawTiles(view: MapView, tiles: TileStore) {
    visibleTiles(view, tiles.source) { tile, at, size -> drawTile(tiles, tile, at, size) }
}

private fun DrawScope.drawNames(view: MapView, tiles: TileStore, writer: NameWriter) {
    val parts = LinkedHashSet<Tile>()
    visibleTiles(view, tiles.source) { tile, _, _ -> parts += tiles.onServer(tile) }
    val names = parts.flatMap(tiles::names).sortedBy { it.order }
    writer.write(
        drawContext.canvas.nativeCanvas, names, view.zoom, size.width, size.height,
        x = { (size.width / 2 + (it - view.x) * view.worldPixels).toFloat() },
        y = { (size.height / 2 + (it - view.y) * view.worldPixels).toFloat() },
    )
}

private inline fun DrawScope.visibleTiles(view: MapView, source: TileSource, use: (Tile, IntOffset, IntSize) -> Unit) {
    val level = (view.zoom - log2(source.tileSize.toDouble() / WORLD_AT_ZOOM_0)).roundToInt().coerceAtLeast(0)
    val count = 1 shl level
    val tileSize = view.worldPixels / count
    val left = view.x * count - size.width / 2 / tileSize
    val top = view.y * count - size.height / 2 / tileSize
    for (row in floor(top).toInt()..floor(top + size.height / tileSize).toInt()) {
        if (row !in 0 until count) continue
        for (column in floor(left).toInt()..floor(left + size.width / tileSize).toInt()) {
            val from = IntOffset(((column - left) * tileSize).roundToInt(), ((row - top) * tileSize).roundToInt())
            val to = IntOffset(((column + 1 - left) * tileSize).roundToInt(), ((row + 1 - top) * tileSize).roundToInt())
            use(Tile(level, Math.floorMod(column, count), row), from, IntSize(to.x - from.x, to.y - from.y))
        }
    }
}

/** Draws the tile, or the matching part of a coarser one that is already here while it loads. */
private fun DrawScope.drawTile(tiles: TileStore, tile: Tile, at: IntOffset, size: IntSize) {
    tiles.get(tile)?.let {
        drawImage(it, dstOffset = at, dstSize = size, filterQuality = FilterQuality.Medium)
        return
    }
    for (up in 1..min(4, tile.zoom)) {
        val coarse = tiles.cached(Tile(tile.zoom - up, tile.x shr up, tile.y shr up)) ?: continue
        val part = coarse.width shr up
        val mask = (1 shl up) - 1
        drawImage(
            coarse, IntOffset((tile.x and mask) * part, (tile.y and mask) * part), IntSize(part, part), at, size,
            filterQuality = FilterQuality.Medium,
        )
        return
    }
}

private fun metersToPixels(view: MapView, phone: PhoneOnMap): Float {
    val metersAround = 40_075_017.0 * cos(phone.position.latitude * Math.PI / 180)
    return (phone.accuracyM / metersAround * view.worldPixels).toFloat()
}

private fun DrawScope.drawPhone(at: Offset, accuracy: Float) {
    val blue = Color(0xFF1D6BFF)
    drawCircle(blue.copy(alpha = 0.18f), max(accuracy, 0f), at)
    drawCircle(Color.White, 10.dp.toPx(), at)
    drawCircle(blue, 7.dp.toPx(), at)
}

private fun DrawScope.drawCraft(at: Offset, craft: CraftOnMap) {
    val radius = 17.dp.toPx()
    drawCircle(Color(0xFF08070C), radius, at, alpha = if (craft.live) 1f else 0.7f)
    drawCircle(Brush.sweepGradient(Palette.rainbow, at), radius, at, style = Stroke(3.dp.toPx()))
    val heading = craft.heading
    if (heading == null) {
        drawCircle(Color.White, radius * 0.35f, at)
        return
    }
    rotate(heading.toFloat(), at) {
        drawPath(
            Path().apply {
                moveTo(at.x, at.y - radius * 0.7f)
                lineTo(at.x + radius * 0.5f, at.y + radius * 0.5f)
                lineTo(at.x, at.y + radius * 0.22f)
                lineTo(at.x - radius * 0.5f, at.y + radius * 0.5f)
                close()
            },
            Color.White,
        )
    }
}

/** Walking directions to the craft, in the Google Maps app or the browser. */
private fun openGoogleMaps(context: Context, to: GeoPoint) = openLink(
    context,
    String.format(
        Locale.US, "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f&travelmode=walking", to.latitude, to.longitude,
    ),
)
