package org.fips.node

import org.json.JSONObject

/**
 * What the Settings page sets (`rust/src/settings.rs`, which keeps it and has
 * the last word on what is allowed). The defaults are a new install's, and
 * what Reset goes back to.
 */
data class NodeSettings(
    val helpRoute: Boolean = false,
    val maxPeers: Int = 128,
    val logLevel: String = "info",
) {
    fun json(): String =
        JSONObject().put("help_route", helpRoute).put("max_peers", maxPeers).put("log_level", logLevel).toString()

    /** The node takes these only when it starts; the log level at once. */
    fun needsRestart(before: NodeSettings): Boolean =
        helpRoute != before.helpRoute || maxPeers != before.maxPeers

    companion object {
        fun parse(json: String): NodeSettings {
            val row = runCatching { JSONObject(json) }.getOrDefault(JSONObject())
            val default = NodeSettings()
            return NodeSettings(
                helpRoute = row.optBoolean("help_route", default.helpRoute),
                maxPeers = row.optInt("max_peers", default.maxPeers),
                logLevel = row.optString("log_level", default.logLevel),
            )
        }

        val MAX_PEERS = listOf(8, 16, 32, 64, 128)

        /** Level to words, as on the iPhone. */
        val LOG_LEVELS = listOf(
            "error" to "Errors only",
            "warn" to "Warnings",
            "info" to "Normal (default)",
            "debug" to "Debug",
            "trace" to "Trace",
        )
    }
}
