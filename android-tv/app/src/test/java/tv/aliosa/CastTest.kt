package tv.aliosa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastTest {
    @Test fun `los mensajes van y vuelven`() {
        val short = CastMessage("a", "b", "c", "{}")
        assertArrayEquals(byteArrayOf(8, 0, 18, 1, 97, 26, 1, 98, 34, 1, 99, 40, 0, 50, 2, 123, 125), short.encode())
        for (m in listOf(short, CastMessage("sender-1", "receiver-0", "urn:x", "ñ".repeat(20_000)))) assertEquals(m, CastMessage.decode(m.encode()))
    }

    @Test fun `la clave de Jellyfin no sale del movil`() {
        assertEquals("/videos/1/master.m3u8?a=1&b=2", CastServer.clean("/videos/1/master.m3u8?a=1&ApiKey=x1&b=2"))
        assertEquals("main.m3u8?b=2\nx?", CastServer.clean("main.m3u8?api_key=x1&b=2\nx?ApiKey=9"))
    }

    @Test fun `trozos de un archivo`() {
        assertEquals(0L to 99L, CastServer.part(null, 100))
        assertEquals(10L to 99L, CastServer.part("bytes=10-", 100))
        assertEquals(10L to 20L, CastServer.part("bytes=10-20", 100))
        assertEquals(95L to 99L, CastServer.part("bytes=-5", 100))
        assertNull(CastServer.part("bytes=100-", 100))
    }

    @Test fun `quitarlo cuando la conexion ya se habia cortado no cierra la app`() {
        val link = CastLink("127.0.0.1", 1, {}, {})
        link.close() // lo que hace al perderse la conexión
        link.stop() // lo que hace después Cast.finish
        link.pause()
    }

    @Test fun `hexadecimal`() = assertEquals("00017f80ff", byteArrayOf(0, 1, 127, -128, -1).hex())
}
