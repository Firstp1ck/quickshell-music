import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppVersionTest {
    @Test
    fun `version codes follow the published rule`() {
        val expected = mapOf(
            "0.2.0" to 200,
            "1.12.3" to 11203,
            "0.99.99" to 9999,
            "1.0.0" to 10000,
            "209999.99.99" to 2099999999,
        )
        assertEquals(expected, expected.mapValues { AppVersion.of(it.key).code })
    }

    @Test
    fun `other versions fail`() {
        val rejected = listOf(
            "0.100.0", "0.1.100", "1.2", "1.2.3.4", "01.2.3", "1.02.3", "1.2.3-rc1", "v1.2.3", " 1.2.3",
            "1.2.3\n", "", "0.0.0", "210000.0.0", "99999999999.0.0",
        )
        for (version in rejected) {
            assertThrows(version, IllegalArgumentException::class.java) { AppVersion.of(version) }
        }
    }

    @Test
    fun `the version comes from the one assignment in version_py`() {
        assertEquals("0.2.0", AppVersion.parse("# comment\n__version__ = \"0.2.0\"\n").name)
        for (source in listOf("", "version = \"0.2.0\"", "__version__ = \"1.0.0\"\n__version__ = \"2.0.0\"\n")) {
            assertThrows(source, IllegalArgumentException::class.java) { AppVersion.parse(source) }
        }
    }
}
