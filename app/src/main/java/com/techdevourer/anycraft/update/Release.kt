package com.techdevourer.anycraft.update

import com.techdevourer.anycraft.map.TileSource
import org.json.JSONObject

/** The newest version, as described by the version.json file that tools/release.sh publishes with it. */
data class Release(
    val version: String,
    val number: Int,
    val apk: String,
    val size: Long,
    val sha256: String,
    val notes: String,
    val map: TileSource?,
) {
    companion object {
        private const val BIGGEST_APK = 200_000_000L

        /** Returns null when the file is damaged or not what it should be. */
        fun parse(text: String): Release? = runCatching {
            val json = JSONObject(text)
            Release(
                version = json.getString("version"),
                number = json.getInt("number"),
                apk = json.getString("apk"),
                size = json.getLong("size"),
                sha256 = json.getString("sha256").lowercase(),
                notes = json.optString("notes").trim(),
                map = TileSource(json.optString("mapTiles"), json.optString("mapCredit")).takeIf { it.usable },
            )
        }.getOrNull()?.takeIf {
            it.apk.startsWith("https://") && it.size in 1..BIGGEST_APK && it.sha256.matches(Regex("[0-9a-f]{64}"))
        }
    }
}
