package com.techdevourer.anycraft

import com.techdevourer.anycraft.update.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseTest {
    private val sha = "0123456789abcdef".repeat(4)
    private fun file(
        apk: String = "https://example.com/AnyCraft.apk", size: Long = 9_000_000, sha256: String = sha,
        map: String = "https://example.com/{z}/{x}/{y}.pbf",
    ) = """{"version":"2.4.1","number":20401,"apk":"$apk","size":$size,"sha256":"$sha256","notes":" Faster \"map\" ",
        "mapTiles":"$map","mapCredit":"Somebody","signer":"later versions may add more"}"""

    @Test fun versionFileIsRead() {
        val release = Release.parse(file())!!
        assertEquals("2.4.1", release.version)
        assertEquals(20401, release.number)
        assertEquals("Faster \"map\"", release.notes)
        assertEquals("Somebody", release.map!!.credit)
    }

    @Test fun badVersionFilesAreIgnored() {
        assertNull(Release.parse("<html>Not found</html>"))
        assertNull(Release.parse("{}"))
        assertNull(Release.parse(file(apk = "http://example.com/AnyCraft.apk")))
        assertNull(Release.parse(file(size = 0)))
        assertNull(Release.parse(file(size = 900_000_000)))
        assertNull(Release.parse(file(sha256 = "short")))
        // A wrong map address must not stop updates.
        assertNull(Release.parse(file(map = "ftp://nowhere"))!!.map)
    }
}
