package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round 1.0.19: the store's install-route rule. The daemon's
 * silent install is claimed only when it succeeded; every
 * daemon failure routes the verified file to Android's
 * system installer, so installing a store app never depends
 * on Sovereign's own root being live.
 */
class VerifiedInstallRouteTest {

    @Test
    fun daemonSuccessKeepsTheDaemonResult() {
        assertEquals(
            VerifiedInstallRoute.DAEMON_RESULT,
            verifiedInstallRoute(daemonSucceeded = true)
        )
    }

    @Test
    fun daemonFailureFallsBackToTheSystemInstaller() {
        assertEquals(
            VerifiedInstallRoute.SYSTEM_INSTALLER,
            verifiedInstallRoute(daemonSucceeded = false)
        )
    }
}
