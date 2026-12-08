package com.battlezone.royale

import org.junit.Assert.assertEquals
import org.junit.Test

class GameConfigTest {
    @Test
    fun versionAndPackage_areConsistent() {
        assertEquals("com.battlezone.royale", BuildConfig.APPLICATION_ID)
        assertEquals("1.0.8", BuildConfig.VERSION_NAME)
        assertEquals(9, BuildConfig.VERSION_CODE)
    }
}
