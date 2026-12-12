package com.elgamal.wifimanager.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterVersionTest {
    @Test fun newerVersions() {
        assertTrue(Updater.isNewer("1.1.19", "1.1.18"))
        assertTrue(Updater.isNewer("v1.2.0", "1.1.99"))
        assertTrue(Updater.isNewer("1.1.10", "1.1.9"))
        assertFalse(Updater.isNewer("1.1.18", "1.1.18"))
        assertFalse(Updater.isNewer("1.1.17", "1.1.18"))
    }
}
