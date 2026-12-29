package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

class VoiceMixTest {
    private val rate = 48000

    /** Un tono en unos canales, con ese volumen (dB de pico), y lo que sale en dB, ya estabilizado. */
    private fun level(channels: Int, db: Double, vararg on: Int): Double {
        val mix = VoiceMix(channels, rate)
        val amp = Math.pow(10.0, db / 20) * 32767
        var sum = 0.0
        var n = 0
        for (i in 0 until rate * 2) {
            val v = (amp * sin(2 * PI * 440 * i / rate)).toInt()
            var c = 0
            mix.next { if (c++ in on) v else 0 }
            if (i > rate) {
                sum += (mix.left / 32768.0).let { it * it }
                n++
            }
        }
        return 10 * log10(sum / n + 1e-12) + 3
    }

    @Test fun `una voz floja sube`() = assertTrue(level(6, -35.0, 2) > -27)

    @Test fun `un golpe fuerte baja`() = assertTrue(level(6, -6.0, 0, 1) < -10)

    @Test fun `la voz gana al ambiente igual de fuerte`() {
        assertTrue(level(6, -40.0, 2) - level(6, -40.0, 0, 1) > 14)
        assertTrue(level(6, -40.0, 2) - level(6, -40.0, 4, 5) > 18)
    }

    @Test fun `entre lo flojo y lo fuerte queda menos distancia`() =
        assertTrue(level(6, -10.0, 2) - level(6, -40.0, 2) < 18)

    @Test fun `en estereo sale por los dos lados`() = assertTrue(level(2, -35.0, 0, 1) > -30)

    @Test fun `con cualquier numero de canales suena y no se rompe`() {
        for (channels in 1..8) {
            val mix = VoiceMix(channels, rate)
            var peak = 0
            for (i in 0 until rate) {
                val v = if (i < rate / 2) 0 else if (i / 50 % 2 == 0) 32767 else -32768
                mix.next { v }
                peak = maxOf(peak, abs(mix.left.toInt()), abs(mix.right.toInt()))
            }
            assertTrue("$channels: $peak", peak in 3000..29500)
        }
    }

    @Test fun `el silencio sigue en silencio`() {
        val mix = VoiceMix(6, rate)
        repeat(rate) { mix.next { 0 }; assertEquals(0, mix.left.toInt()) }
    }
}
