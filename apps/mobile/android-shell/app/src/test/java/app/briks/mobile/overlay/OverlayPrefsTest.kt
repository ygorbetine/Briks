package app.briks.mobile.overlay

import android.app.Application
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlayPrefsTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun defaultsAndRemembering() {
        val p = OverlayPrefs(ctx)
        assertFalse(p.enabled); assertTrue(p.showControls); assertTrue(p.collapsed); assertFalse(p.passthrough)
        assertEquals(-1 to -1, p.pos("stream"))
        p.setPos("stream", 120, 340); p.setPos("ctl", 8, 9); p.sizePct = 63; p.alphaPct = 55
        val q = OverlayPrefs(ctx)   // outra instância lê o que ficou salvo
        assertEquals(120 to 340, q.pos("stream")); assertEquals(8 to 9, q.pos("ctl")); assertTrue(q.sizePct == 63 && q.alphaPct == 55)
        q.clearPositions(); assertEquals(-1 to -1, q.pos("stream")); assertTrue(q.sizePct == 63)
    }
    @Test fun valuesAreClamped() {
        val p = OverlayPrefs(ctx); p.alphaPct = 5; p.sizePct = 500
        assertTrue(p.alphaPct == 30 && p.sizePct == 90)
    }
    @Test fun permissionFlowEnablesOnlyWhenGranted() {
        val p = OverlayPrefs(ctx); p.pendingEnable = true
        shadowOf(ctx).grantPermissions(); // sem a permissão de overlay
        assertFalse(OverlayHub.onReturn(ctx)); assertFalse(p.enabled); assertFalse(p.pendingEnable)   // negou: fica desligado (PiP)
        p.pendingEnable = true
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        assertTrue(OverlayHub.onReturn(ctx)); assertTrue(p.enabled)
        assertFalse(OverlayHub.onReturn(ctx))   // sem pendência não muda nada
    }
}
