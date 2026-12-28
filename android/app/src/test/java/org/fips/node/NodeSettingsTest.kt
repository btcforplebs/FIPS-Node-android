package org.fips.node

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeSettingsTest {
    @Test
    fun `nothing saved is a new install, which routes for nobody`() {
        for (json in listOf("", "{}", "nonsense")) assertEquals(NodeSettings(), NodeSettings.parse(json))
        assertFalse(NodeSettings().helpRoute)
    }

    @Test
    fun `it comes back as it went in`() {
        val settings = NodeSettings(helpRoute = true, maxPeers = 8, logLevel = "debug")
        assertEquals(settings, NodeSettings.parse(settings.json()))
    }

    @Test
    fun `the log level alone doesn't drop the links`() {
        val now = NodeSettings()
        assertFalse(now.copy(logLevel = "trace").needsRestart(now))
        assertTrue(now.copy(helpRoute = true).needsRestart(now))
        assertTrue(now.copy(maxPeers = 8).needsRestart(now))
    }
}
