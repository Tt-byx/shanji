package com.shanji.app

import com.shanji.app.AppLockSession.Action
import org.junit.Assert.*
import org.junit.Test

class AppLockSessionTest {
    @Test fun optInNeedsDeviceVerification() {
        val s = AppLockSession(false)
        assertFalse(s.locked)
        assertNull(s.begin(Action.DISABLE))
        assertNull(s.begin(Action.UNLOCK))
        val cancelled = requireNotNull(s.begin(Action.ENABLE))
        assertFalse(s.complete(cancelled, false, true))
        assertFalse(s.enabled)
        val missingLock = requireNotNull(s.begin(Action.ENABLE))
        assertFalse(s.complete(missingLock, true, false))
        assertFalse(s.enabled)
        s.background()
        assertFalse(s.locked)
    }

    @Test fun returningFromBackgroundAndRecreationRequireFreshVerification() {
        val s = AppLockSession(false)
        assertTrue(s.complete(requireNotNull(s.begin(Action.ENABLE)), true, true))
        assertFalse(s.locked)
        assertTrue(AppLockSession(s.enabled).locked)
        s.background()
        assertTrue(s.locked)
        assertNull(s.begin(Action.DISABLE))
        val bad = requireNotNull(s.begin(Action.UNLOCK))
        assertFalse(s.complete(bad, false, true))
        assertTrue(s.locked)
        val good = requireNotNull(s.begin(Action.UNLOCK))
        s.background() // confirm-device-credential UI can stop the app
        assertTrue(s.complete(good, true, true))
        assertFalse(s.locked)
        s.background()
        assertTrue(s.locked)
        assertFalse(s.complete(good, true, true))
        assertTrue(s.locked)
    }

    @Test fun previousWindowOrCancelledChallengeCannotUnlock() {
        val oldWindow = AppLockSession(true)
        val stale = requireNotNull(oldWindow.begin(Action.UNLOCK))
        oldWindow.cancel()
        val s = AppLockSession(true)
        val a = requireNotNull(s.begin(Action.UNLOCK))
        assertNull(s.begin(Action.UNLOCK))
        assertFalse(s.complete(stale, true, true))
        assertSame(a, s.current)
        s.cancel()
        assertFalse(s.complete(a, true, true))
        assertTrue(s.locked)
        assertFalse(s.complete(requireNotNull(s.begin(Action.UNLOCK)), true, false))
        assertTrue(s.locked)
        assertTrue(s.enabled)
    }

    @Test fun disablingRequiresFreshSuccessfulCheck() {
        val s = AppLockSession(true)
        assertTrue(s.complete(requireNotNull(s.begin(Action.UNLOCK)), true, true))
        val cancelled = requireNotNull(s.begin(Action.DISABLE))
        s.background()
        assertFalse(s.complete(cancelled, false, true))
        assertTrue(s.enabled)
        assertTrue(s.locked)
        assertTrue(s.complete(requireNotNull(s.begin(Action.UNLOCK)), true, true))
        assertTrue(s.complete(requireNotNull(s.begin(Action.DISABLE)), true, true))
        s.background()
        assertFalse(s.enabled)
        assertFalse(s.locked)
    }
}
