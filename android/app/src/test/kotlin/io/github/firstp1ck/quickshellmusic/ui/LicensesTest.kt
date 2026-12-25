package io.github.firstp1ck.quickshellmusic.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LicensesTest {
    @Test
    fun `the license text names every library in the app and no other`() {
        val shipped = File("gradle.lockfile").readLines()
            .filter { "releaseRuntimeClasspath" in it.substringAfter('=', "").split(',') }
            .map { it.substringBeforeLast(':') }
        val named = File("src/main/res/raw/licenses.txt").readLines().filter { it.matches(Regex("[a-z0-9.]+:[a-z0-9-]+")) }
        assertEquals(shipped.sorted(), named.sorted())
    }
}
