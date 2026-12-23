package com.techdevourer.anycraft.map

/**
 * A map tile in the open "vector tile" format (github.com/mapbox/vector-tile-spec, version 2): shapes with
 * properties, not a finished picture. Only what the map draws is read; a damaged tile throws.
 */
class VectorTile private constructor(private val layers: Map<String, Layer>) {
    class Layer(val extent: Int, val features: List<Feature>)

    class Feature(
        val shape: Int,
        /** Each part is x0, y0, x1, y1, ... in tile units, 0..extent. */
        val parts: List<IntArray>,
        private val tags: IntArray,
        private val keys: List<String>,
        private val values: List<Any>,
    ) {
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int

        init {
            var x0 = Int.MAX_VALUE
            var y0 = Int.MAX_VALUE
            var x1 = Int.MIN_VALUE
            var y1 = Int.MIN_VALUE
            for (part in parts) for (i in part.indices step 2) {
                x0 = minOf(x0, part[i])
                x1 = maxOf(x1, part[i])
                y0 = minOf(y0, part[i + 1])
                y1 = maxOf(y1, part[i + 1])
            }
            left = x0
            top = y0
            right = x1
            bottom = y1
        }

        private fun find(name: String): Any? {
            for (i in tags.indices step 2) if (keys[tags[i]] == name) return values[tags[i + 1]]
            return null
        }

        fun text(name: String): String? = find(name) as? String
        fun number(name: String): Int? = (find(name) as? Number)?.toInt()
    }

    fun features(layer: String): List<Feature> = layers[layer]?.features.orEmpty()
    fun extent(layer: String): Int = layers[layer]?.extent ?: 4096

    companion object {
        const val POINT = 1
        const val LINE = 2
        const val AREA = 3

        fun parse(bytes: ByteArray, wanted: Set<String>): VectorTile {
            val layers = HashMap<String, Layer>()
            val tile = Reader(bytes, 0, bytes.size)
            while (tile.next()) {
                if (tile.field == 3) readLayer(tile.block(), wanted)?.let { (name, layer) -> layers[name] = layer } else tile.skip()
            }
            return VectorTile(layers)
        }

        private fun readLayer(layer: Reader, wanted: Set<String>): Pair<String, Layer>? {
            var name = ""
            var extent = 4096
            val keys = ArrayList<String>()
            val values = ArrayList<Any>()
            val features = ArrayList<Reader>()
            while (layer.next()) when (layer.field) {
                1 -> {
                    name = layer.text()
                    if (name !in wanted) return null
                }
                2 -> features += layer.block()
                3 -> keys += layer.text()
                4 -> values += readValue(layer.block())
                5 -> extent = layer.varint().toInt()
                else -> layer.skip()
            }
            return name to Layer(extent, features.map { readFeature(it, keys, values) })
        }

        private fun readValue(value: Reader): Any {
            var result: Any = ""
            while (value.next()) when (value.field) {
                1 -> result = value.text()
                2 -> result = Float.fromBits(value.fixed(4).toInt())
                3 -> result = Double.fromBits(value.fixed(8))
                4, 5 -> result = value.varint()
                6 -> result = value.varint().let { (it ushr 1) xor -(it and 1) }
                7 -> result = value.varint()
                else -> value.skip()
            }
            return result
        }

        private fun readFeature(feature: Reader, keys: List<String>, values: List<Any>): Feature {
            var tags = IntArray(0)
            var shape = 0
            var parts = emptyList<IntArray>()
            while (feature.next()) when (feature.field) {
                2 -> tags = feature.block().allVarints()
                3 -> shape = feature.varint().toInt()
                4 -> parts = readShape(feature.block().allVarints())
                else -> feature.skip()
            }
            return Feature(shape, parts, tags, keys, values)
        }

        /** The shape is a list of pen commands: 1 lift and move, 2 draw to, 7 close. */
        private fun readShape(commands: IntArray): List<IntArray> {
            val parts = ArrayList<IntArray>()
            var points = IntArray(16)
            var used = 0
            var x = 0
            var y = 0
            var at = 0
            fun finish() {
                if (used > 0) parts += points.copyOf(used)
                used = 0
            }
            while (at < commands.size) {
                val command = commands[at] and 7
                val count = commands[at++] ushr 3
                if (command == 7) continue // areas are always closed when they are drawn
                repeat(count) {
                    if (command == 1) finish()
                    x += zigzag(commands[at++])
                    y += zigzag(commands[at++])
                    if (used == points.size) points = points.copyOf(used * 2)
                    points[used++] = x
                    points[used++] = y
                }
            }
            finish()
            return parts
        }

        private fun zigzag(n: Int) = (n ushr 1) xor -(n and 1)
    }

    /** Walks through protocol buffer data without copying it. */
    private class Reader(private val bytes: ByteArray, private var at: Int, private val end: Int) {
        var field = 0
            private set
        private var kind = 0

        fun next(): Boolean {
            if (at >= end) return false
            val tag = varint().toInt()
            field = tag ushr 3
            kind = tag and 7
            return true
        }

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = bytes[at++].toInt()
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b >= 0) return result
                shift += 7
            }
        }

        fun fixed(size: Int): Long {
            var result = 0L
            for (i in 0 until size) result = result or ((bytes[at++].toLong() and 0xFF) shl (8 * i))
            return result
        }

        fun block(): Reader {
            val size = varint().toInt()
            require(size >= 0 && size <= end - at)
            return Reader(bytes, at, at + size).also { at += size }
        }

        fun text(): String {
            val block = block()
            return String(bytes, block.at, block.end - block.at, Charsets.UTF_8)
        }

        fun allVarints(): IntArray {
            var count = 0
            for (i in at until end) if (bytes[i] >= 0) count++
            return IntArray(count) { varint().toInt() }
        }

        fun skip() {
            when (kind) {
                0 -> varint()
                1 -> at += 8
                2 -> block()
                5 -> at += 4
                else -> throw IllegalArgumentException("Unknown field type $kind")
            }
        }
    }
}
