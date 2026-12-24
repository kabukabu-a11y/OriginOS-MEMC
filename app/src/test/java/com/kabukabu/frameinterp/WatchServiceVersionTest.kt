package com.kabukabu.frameinterp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchServiceVersionTest {

    @Test
    fun equalVersionsAndPrefixes() {
        assertEquals(0, WatchService.compareVersion("1.18.1", "1.18.1"))
        assertEquals(0, WatchService.compareVersion("v1.18.1", "1.18.1"))
        assertEquals(0, WatchService.compareVersion("1.2", "1.2.0"))
        assertEquals(0, WatchService.compareVersion("1.0.0-", "1.0.0"))
        assertEquals(0, WatchService.compareVersion("", ""))
    }

    @Test
    fun coreNumericOrdering() {
        assertTrue(WatchService.compareVersion("1.11.2", "1.12.0") < 0)
        assertTrue(WatchService.compareVersion("1.12.0", "1.11.2") > 0)
        assertTrue(WatchService.compareVersion("1.9.0", "1.10.0") < 0)
        assertTrue(WatchService.compareVersion("2.0.0", "1.99.99") > 0)
        assertTrue(WatchService.compareVersion("1.12.0-beta1", "1.11.2") > 0)
        assertTrue(WatchService.compareVersion("1.11.2", "1.12.0-beta1") < 0)
    }

    @Test
    fun prereleaseOrdering() {
        assertTrue(WatchService.compareVersion("1.11.0-beta1", "1.11.0") < 0)
        assertTrue(WatchService.compareVersion("1.11.0", "1.11.0-beta1") > 0)
        assertTrue(WatchService.compareVersion("1.11.0-alpha", "1.11.0-beta") < 0)
        assertTrue(WatchService.compareVersion("1.11.0-beta2", "1.11.0-beta10") < 0)
        assertTrue(WatchService.compareVersion("1.11.0-beta10", "1.11.0-beta2") > 0)
        assertTrue(WatchService.compareVersion("1.11.0-beta.1", "1.11.0-beta.2") < 0)
        assertEquals(0, WatchService.compareVersion("1.11.0-beta1", "1.11.0-beta1"))
    }

    @Test
    fun numericTokensSortBeforeAlphaTokens() {
        assertTrue(WatchService.compareVersion("1.0.0-1", "1.0.0-alpha") < 0)
        assertTrue(WatchService.compareVersion("1.0.0-alpha", "1.0.0-1") > 0)
        assertTrue(WatchService.compareVersion("1.0.0-alpha.1", "1.0.0-alpha.beta") < 0)
    }

    @Test
    fun buildMetadataIsIgnored() {
        assertEquals(0, WatchService.compareVersion("1.11.0", "1.11.0+build123"))
        assertEquals(0, WatchService.compareVersion("1.11.0+abc", "1.11.0+xyz"))
        assertEquals(0, WatchService.compareVersion("1.11.0-beta1+b1", "1.11.0-beta1+b2"))
        assertTrue(WatchService.compareVersion("1.11.0-beta1+b1", "1.11.0-beta2+b1") < 0)
    }

    @Test
    fun comparisonIsAntisymmetric() {
        val pairs = listOf(
            "1.11.0-beta1" to "1.11.0",
            "1.11.0-beta2" to "1.11.0-beta10",
            "1.11.2" to "1.12.0-beta1",
            "1.0.0-1" to "1.0.0-alpha"
        )
        for ((a, b) in pairs) {
            assertEquals("$a vs $b", WatchService.compareVersion(a, b), -WatchService.compareVersion(b, a))
        }
    }
}
