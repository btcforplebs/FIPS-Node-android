package org.fips.node.galaxy

import org.json.JSONArray
import org.json.JSONObject

/** What carries a direct link, by the word the map shows. */
enum class LinkKind(val word: String) {
    UDP("UDP"),
    TCP("TCP"),
    BLUETOOTH("Bluetooth"),
    AWARE("Wi-Fi Aware"),
    LAN("LAN"),
    USB("USB"),
    OTHER("Another link"),
    ;

    companion object {
        fun of(kind: String?) = when (kind) {
            "udp" -> UDP
            "tcp" -> TCP
            "ble" -> BLUETOOTH
            "aware" -> AWARE
            "lan" -> LAN
            "usb" -> USB
            else -> OTHER
        }
    }
}

/** The mesh as this node knows it, parsed from [org.fips.node.FipsNative.mesh].
 *  Nodes are named by their node address, hex. */
data class MeshRead(
    val running: Boolean = false,
    /** Why a part of the read is missing, or all of it. */
    val error: String? = null,
    /** This node's address and npub. */
    val me: String? = null,
    val npub: String? = null,
    val links: List<Link> = emptyList(),
    val root: String? = null,
    /** Our own place in the tree and each linked peer's: from the node up to
     *  the root. */
    val tree: List<List<String>> = emptyList(),
    /** Ways up the tree to other nodes. Each stops where the rest of it is in
     *  [tree] or in one before it. */
    val routes: List<List<String>> = emptyList(),
    val sessions: List<Session> = emptyList(),
    val npubs: Map<String, String> = emptyMap(),
    /** The public nodes this app comes with. */
    val public: Set<String> = emptySet(),
    val saved: List<Saved> = emptyList(),
    /** Nodes it knows of beyond the ones in this read. */
    val more: Int = 0,
) {
    data class Link(val node: String, val kind: LinkKind, val rttMs: Double?)

    /** [ours]: this node opened it; null when it isn't said. */
    data class Session(val node: String, val rttMs: Double?, val ours: Boolean?)

    /** A saved peer. [device]: it may open connections to this phone. */
    data class Saved(val node: String, val npub: String, val alias: String?, val device: Boolean)

    /** When each linked node was last heard, epoch ms. Not a part of what
     *  makes two reads differ: it moves all the time. */
    var heard: Map<String, Long> = emptyMap()
        private set

    /** The node said whether it is on. */
    val answered get() = running || error == null
    val whole get() = running && error == null

    companion object {
        fun parse(json: String): MeshRead = runCatching {
            val o = JSONObject(json)
            if (!o.optBoolean("running")) return MeshRead(error = o.text("error"))
            val npubs = HashMap<String, String>()
            fun rows(key: String): List<JSONObject> = o.optJSONArray(key).objects().filter { row ->
                val node = row.text("node")
                if (node != null) row.text("npub")?.let { npubs[node] = it }
                node != null
            }
            rows("npubs")
            val tree = o.optJSONObject("tree")
            val root = tree?.text("root")
            if (root != null) tree.text("root_npub")?.let { npubs[root] = it }
            val links = rows("links")
            MeshRead(
                running = true,
                error = o.text("error"),
                me = o.text("node"),
                npub = o.text("npub"),
                links = links.map { Link(it.getString("node"), LinkKind.of(it.text("kind")), it.number("rtt_ms")) },
                root = root,
                tree = buildList {
                    tree?.optJSONArray("mine")?.let { add(it.strings()) }
                    tree?.optJSONArray("peers").arrays().forEach { add(it.strings()) }
                }.filter { it.isNotEmpty() },
                routes = o.optJSONArray("routes").arrays().map { it.strings() },
                sessions = rows("sessions").map {
                    Session(it.getString("node"), it.number("rtt_ms"), if (it.isNull("ours")) null else it.optBoolean("ours"))
                },
                public = rows("public").map { it.getString("node") }.toSet(),
                saved = rows("saved").map {
                    Saved(it.getString("node"), it.optString("npub"), it.text("alias"), it.optBoolean("device"))
                },
                npubs = npubs,
                more = o.optInt("more"),
            ).also { read -> read.heard = links.associate { it.getString("node") to it.optLong("last_seen_ms") } }
        }.getOrElse { MeshRead(error = "unreadable map: ${it.message}") }

        private fun JSONObject.text(key: String): String? =
            if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

        private fun JSONObject.number(key: String): Double? = if (isNull(key)) null else optDouble(key)

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else List(length()) { getJSONObject(it) }

        private fun JSONArray?.arrays(): List<JSONArray> =
            if (this == null) emptyList() else List(length()) { getJSONArray(it) }

        private fun JSONArray.strings(): List<String> = List(length()) { getString(it) }
    }
}
