package kr.sfm.color

import kr.sfm.color.color.ChannelFit
import kr.sfm.color.color.ColorMath
import kr.sfm.color.color.KsColorName
import kr.sfm.color.color.Lab
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorMathTest {
    @Test
    fun ciede2000MatchesSharmaReference() {
        val ref = Lab(50.0, 0.0, -82.7485)
        assertEquals(2.0425, ColorMath.deltaE2000(Lab(50.0, 2.6772, -79.7751), ref), 1e-3)
        assertEquals(2.8615, ColorMath.deltaE2000(Lab(50.0, 3.1571, -77.2803), ref), 1e-3)
        assertEquals(3.4412, ColorMath.deltaE2000(Lab(50.0, 2.8361, -74.0200), ref), 1e-3)
        assertEquals(27.1492, ColorMath.deltaE2000(Lab(50.0, 2.5, 0.0), Lab(73.0, 25.0, -18.0)), 1e-3)
    }

    @Test
    fun whiteAndGrayRoundTrip() {
        val white = ColorMath.srgb8ToLab(255, 255, 255)
        assertEquals(100.0, white.l, 0.05)
        assertEquals(0.0, white.chroma, 0.05)
        val gray = ColorMath.srgb8ToLab(119, 119, 119)
        val back = ColorMath.labToSrgb8(gray)
        assertEquals(119, back[0])
        assertEquals(119, back[2])
        assertEquals(0.18, ColorMath.lToY(49.5), 0.003)
    }

    @Test
    fun namesForKnownChips() {
        assertEquals("어두운 남색", KsColorName.of(ColorMath.srgb8ToLab(0x1E, 0x2A, 0x4A)))
        assertEquals("검정", KsColorName.of(ColorMath.srgb8ToLab(0, 0, 0)))
        assertEquals("하양", KsColorName.of(ColorMath.srgb8ToLab(255, 255, 255)))
        assertEquals("선명한 빨강", KsColorName.of(ColorMath.srgb8ToLab(255, 0, 0)))
        assertEquals("진한 갈색", KsColorName.of(ColorMath.srgb8ToLab(151, 72, 6)))
    }

    @Test
    fun threePointFitIsExactForLinearData() {
        val fit = ChannelFit.fit(listOf(0.02, 0.10, 0.50), listOf(0.03, 0.15, 0.75))
        assertEquals(0.03, fit.apply(0.02), 0.001)
        assertEquals(0.75, fit.apply(0.50), 0.001)
    }
}
