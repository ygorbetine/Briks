package app.briks.mobile.overlay

import org.junit.Assert.*
import org.junit.Test

class OverlayGeometryTest {
    @Test fun clampKeepsWindowInsideScreen() {
        assertEquals(0, OverlayGeometry.clamp(-50, 100, 1080))
        assertEquals(980, OverlayGeometry.clamp(2000, 100, 1080))
        assertEquals(300, OverlayGeometry.clamp(300, 100, 1080))
        assertEquals(0, OverlayGeometry.clamp(10, 2000, 1080))   // janela maior que a tela
    }
    @Test fun restoreUsesSavedOrDefault() {
        assertEquals(40, OverlayGeometry.restore(-1, 40, 100, 1080))
        assertEquals(500, OverlayGeometry.restore(500, 40, 100, 1080))
        assertEquals(980, OverlayGeometry.restore(5000, 40, 100, 1080))   // tela girou/menor: reencaixa
    }
    @Test fun streamWidthFromPercentIsBounded() {
        assertEquals(540, OverlayGeometry.streamWidth(1080, 50, 300))
        assertEquals(1080 * 25 / 100, OverlayGeometry.streamWidth(1080, 1, 100))
        assertEquals(1080 * 90 / 100, OverlayGeometry.streamWidth(1080, 999, 100))
        assertEquals(300, OverlayGeometry.streamWidth(1080, 25, 300))
    }
    @Test fun pinchGrowsShrinksAndStopsAtLimits() {
        assertEquals(600, OverlayGeometry.pinch(400, 1.5f, 200, 1080))
        assertEquals(200, OverlayGeometry.pinch(400, 0.1f, 200, 1080))
        assertEquals(1080, OverlayGeometry.pinch(900, 3f, 200, 1080))
        assertEquals(50, OverlayGeometry.pctOf(540, 1080))
        assertEquals(90, OverlayGeometry.pctOf(1080, 1080))
    }
    @Test fun heightFollowsAspect() {
        assertEquals(540, OverlayGeometry.streamHeight(960, 16f / 9f))
        assertEquals(540, OverlayGeometry.streamHeight(960, 0f))   // sem proporção: 16:9
    }
    @Test fun passthroughCapsOpacityAt80() {
        assertEquals(0.9f, OverlayGeometry.effectiveAlpha(90, false), 0.001f)
        assertEquals(0.8f, OverlayGeometry.effectiveAlpha(90, true), 0.001f)
        assertEquals(0.5f, OverlayGeometry.effectiveAlpha(50, true), 0.001f)
        assertEquals(0.3f, OverlayGeometry.effectiveAlpha(0, false), 0.001f)
    }
    @Test fun facesAndOverflow() {
        assertEquals(2 to 0, OverlayGeometry.faces(2))
        assertEquals(5 to 3, OverlayGeometry.faces(8))
    }
}
