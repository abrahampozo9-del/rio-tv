package tv.aliosa

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.Collections

class CastAheadTest {
    private val asked = Collections.synchronizedList(mutableListOf<String>())
    private val folder = Files.createTempDirectory("cast").toFile()
    private val ahead = CastAhead(folder) { path ->
        asked += path
        object : HttpURLConnection(URL("http://pc")) {
            override fun connect() {}
            override fun disconnect() {}
            override fun usingProxy() = false
            override fun getResponseCode() = if ("/7.ts" in path) 500 else 200
            override fun getHeaderField(name: String?) = null
            override fun getInputStream() = ByteArrayInputStream(path.toByteArray())
        }
    }
    private fun piece(n: Int) = "/videos/m/hls1/main/$n.ts?x=1"

    @After fun close() = ahead.close()

    private fun start() = ahead.list("/videos/m/main.m3u8?y=2", (0..99).joinToString("\n") { "#EXTINF:3,\nhls1/main/$it.ts?x=1" })

    @Test fun `trae los siguientes y cada uno es el suyo`() {
        start()
        assertNull(ahead.take(piece(0)))
        for (n in 1..5) assertEquals(piece(n), ahead.take(piece(n))!!.readText())
        assertTrue(folder.list()!!.size <= 22)
        val all = asked.toList() // aún puede estar trayendo otros
        assertEquals(all.distinct(), all)
    }

    @Test fun `al saltar olvida lo de antes`() {
        start()
        ahead.take(piece(0))
        assertNull(ahead.take(piece(60)))
        assertEquals(piece(61), ahead.take(piece(61))!!.readText())
        assertTrue(folder.list()!!.size <= 22)
    }

    @Test fun `si uno falla se va a por el`() {
        start()
        ahead.take(piece(6))
        assertNull(ahead.take(piece(7)))
        assertEquals(piece(8), ahead.take(piece(8))!!.readText())
    }

    @Test fun `la lista de calidades no cuenta`() {
        ahead.list("/videos/m/master.m3u8", "#EXTM3U\nmain.m3u8?x=1")
        assertNull(ahead.take("/videos/m/main.m3u8?x=1"))
        assertTrue(asked.isEmpty())
    }
}
