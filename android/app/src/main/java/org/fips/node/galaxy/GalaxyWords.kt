package org.fips.node.galaxy

import org.fips.node.NodeStatus
import java.util.Locale

/** An app attached to this node. [ports] are the ones it opened: any node on
 *  the mesh may connect to them. */
data class GalaxyApp(val uid: Int, val name: String, val attachedS: Long, val ports: List<Int> = emptyList()) {
    val open get() = ports.isNotEmpty()

    /** "Port 80", and past four how many more, so it fits under the icon. */
    val portLine: String get() = when (ports.size) {
        0 -> "No open port"
        1 -> "Port ${ports[0]}"
        else -> {
            val few = if (ports.size > 4) 3 else 4
            "Ports " + ports.take(few).joinToString(", ") + if (ports.size > few) " +${ports.size - few} more" else ""
        }
    }
}

/** What the page knows beside the map, for its words. */
data class GalaxySide(
    val apps: List<GalaxyApp> = emptyList(),
    /** The VPN is up: the user's devices can open connections to this phone. */
    val vpn: Boolean = false,
    /** Names are hidden, such as for a screenshot. */
    val hidden: Boolean = false,
)

/** Whether a node's card can add it to the user's devices. */
sealed interface Adding {
    /** [addr] is the one it is saved with already, if any. */
    data class Can(val npub: String, val addr: String = "") : Adding
    data object Public : Adding

    /** The node knows no npub for it, and an address can't be turned into one. */
    data object NoKey : Adding

    /** It is this device, or one of the user's already. */
    data object No : Adding

    /** Why the card has no button. */
    val line: String? get() = when (this) {
        Public -> "Public nodes can’t be added."
        NoKey -> "Your device doesn’t know this node’s full address, so it can’t be added from here."
        else -> null
    }

    companion object {
        fun of(n: GalaxyMap.Node, saved: List<NodeStatus.SavedPeer>): Adding = when {
            n.me || n.mine -> No
            n.public -> Public
            n.npub.isNullOrEmpty() -> NoKey
            else -> saved.firstOrNull { it.npub == n.npub }.let { if (it?.device == true) No else Can(n.npub, it?.addr.orEmpty()) }
        }
    }
}

/** The card for what is picked. For a node it always answers in the same
 *  order: can it connect to you, how far, which link, who contacted whom. */
class GalaxyCard(val title: String, val lines: List<Line>, private val kind: String?) {
    enum class Tone { YOURS, MAIN, QUIET }
    data class Line(val text: String, val tone: Tone)

    /** All of it, for a screen reader; with names hidden, what kind of node it is. */
    val spoken get() = (listOfNotNull(kind, title) + lines.map { it.text }).joinToString(", ")
}

object GalaxyWords {
    /** What this page is called. */
    const val PAGE = "Network Map"
    const val PUBLIC_NODE = "Public node"
    const val WAITING = "Reconnecting…"

    /** What a public node is for, and what it can't do. */
    const val PUBLIC_LINE = "Helps your device reach the network. It can’t read your traffic, and it can’t open anything you haven’t shared with everyone."

    fun many(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"

    /** How many links there are, and how many of them are silent since this device changed network. */
    fun links(map: GalaxyMap): String {
        val all = map.nodes.count { it.link != null }
        val off = map.nodes.count { it.waiting }
        return many(all - off, "direct connection") + if (off > 0) ", $off reconnecting" else ""
    }

    /** What the stop shows, in one line. */
    fun stop(stop: Stop, map: GalaxyMap): String = when (stop) {
        Stop.DEVICE -> "This device’s apps"
        Stop.CLOSE -> links(map)
        Stop.FAR -> "${many((map.reached.count { it } - 1).coerceAtLeast(0), "node")} your device knows a path to"
    }

    /** The line under the page's name. */
    fun where(pilot: GalaxyPilot, hidden: Boolean): String {
        val n = pilot.map.node(pilot.picked)
        if (n == null || pilot.stop == Stop.DEVICE) return stop(pilot.stop, pilot.mesh)
        val name = if (!hidden) n.name else if (n.me) "this device" else if (n.mine) "one of your devices" else "one node"
        return if (pilot.level == Level.INSIDE) "Inside $name" else if (hidden) name.replaceFirstChar(Char::uppercase) else name
    }

    /** A link that is silent since this device changed network, or how one of
     *  the user's devices without a direct link is reached; null for any other. */
    fun reach(n: GalaxyMap.Node): String? {
        if (n.waiting) return WAITING
        return when (val r = n.reach) {
            null, Reach.Linked -> null
            is Reach.Away -> (n.hop ?: r.hops)?.let { "${many(it, "hop")} away" } ?: "Can be reached"
            Reach.Checking -> "Checking…"
            Reach.Gone -> "Can’t reach it right now"
        }
    }

    private fun ago(day: Int, today: Int) = when (val n = (today - day).coerceAtLeast(0)) {
        0 -> "Not there now, seen today"
        1 -> "Not there now, seen yesterday"
        else -> "Not there now, seen $n days ago"
    }

    fun ms(ms: Double) = if (ms < 10) String.format(Locale.ENGLISH, "%.1f ms", ms) else "${ms.toLong()} ms"

    /** [inside]: beside an open disc, without the way and the numbers. [note]:
     *  why it can't be added. [today]: [Step.day] now. */
    fun card(n: GalaxyMap.Node, map: GalaxyMap, side: GalaxySide, inside: Boolean = false, note: String? = null, today: Int = 0): GalaxyCard {
        val hidden = side.hidden
        val lines = ArrayList<GalaxyCard.Line>()
        fun say(text: String, tone: GalaxyCard.Tone = GalaxyCard.Tone.MAIN) { lines += GalaxyCard.Line(text, tone) }
        fun quiet(text: String) = say(text, GalaxyCard.Tone.QUIET)
        val away = n.hop?.let { "${many(it, "hop")} away" + if (n.day == null) "" else " when last seen" } ?: "Distance not known"
        val vpn = if (side.vpn) "" else " while the VPN is on"
        val title = if (!hidden) n.name else if (n.me) "This device" else away
        val kind = if (!hidden || n.me) null else if (n.mine) "Your device" else if (n.public) PUBLIC_NODE else "A node"
        if (n.me) {
            if (!hidden) say("This device")
            val mine = map.nodes.count { it.mine }
            quiet(if (mine == 0) "None of your devices are added yet" else "${many(mine, "device")} can connect to it$vpn")
            quiet(links(map))
            return GalaxyCard(title, lines, kind)
        }
        when {
            n.public -> say(PUBLIC_LINE)
            n.mine -> say("Can connect to this device$vpn", GalaxyCard.Tone.YOURS)
            else -> say("Can’t connect to this device" + if (side.apps.any { it.open }) ", except to apps open to the mesh" else "")
        }
        val how = reach(n)
        if (how != null) say(how) else {
            if (!hidden) say(away)
            if (n.cut) quiet("The connection on the way to it is reconnecting")
            say(when {
                n.link == LinkKind.OTHER -> "Direct link"
                n.link != null -> "Direct link over ${n.link.word}"
                n.lost -> "Not connected now"
                else -> "Not directly connected"
            })
        }
        if (n.session && n.ours != null) say(if (n.ours) "Your device contacted it" else "It contacted your device")
        n.day?.let { quiet(ago(it, today)) }
        if (n.shortName != null && !hidden) quiet(n.shortName)
        note?.let(::quiet)
        if (inside) return GalaxyCard(title, lines, kind)
        if (n.root && (hidden || title != "Root")) quiet("The root, the top of the tree")
        var steps = map.way(n.id).drop(1).dropLast(1).mapNotNull { map.node(it)?.name }
        if (hidden && steps.isNotEmpty()) steps = listOf("${many(steps.size, "node")} between")
        if (steps.size > 4) steps = steps.take(2) + "${steps.size - 3} more" + steps.last()
        if (steps.isNotEmpty()) quiet("Way through the tree: ${steps.joinToString(" › ")}. The real route can be shorter.")
        if (n.rttMs != null && !n.waiting && !n.cut) quiet("Round trip ${ms(n.rttMs)}")
        return GalaxyCard(title, lines, kind)
    }

    /** Every node once, in the order it matters to the user, nearest first.
     *  [search] finds a part of a name, a short name, an npub or an address. */
    fun places(map: GalaxyMap, search: String = ""): List<Pair<String, List<GalaxyMap.Node>>> {
        val s = search.trim().lowercase()
        fun String?.has() = this?.lowercase()?.contains(s) == true
        val all = if (s.isEmpty()) map.nodes else map.nodes.filter { it.name.has() || it.shortName.has() || it.npub.has() || !it.me && it.id.contains(s) }
        val parts = all.groupBy { if (it.me) 0 else if (it.mine) 1 else if (it.link != null) 2 else 3 }
        return listOf("This device", "Your devices", "Direct connections", "Everything else").mapIndexedNotNull { i, title ->
            parts[i]?.let { nodes -> title to nodes.sortedBy { it.hop ?: 99 } }
        }
    }

    /** A row of that list: its name, and how far it is or how it is reached. */
    fun row(n: GalaxyMap.Node, hidden: Boolean): Pair<String, String?> {
        val away = n.hop?.let { many(it, "hop") } ?: "Distance not known"
        if (n.me) return (if (hidden) "This device" else n.name) to null
        val title = if (hidden) away else n.name
        reach(n)?.let { return (if (n.mine && hidden) "Your device" else title) to it }
        if (n.day != null) return title to "Seen earlier"
        return title to if (hidden) n.link?.word ?: "Not directly connected" else away
    }

    /** What a card's Copy button copies: null with names hidden, or when it isn't known. */
    fun npub(n: GalaxyMap.Node, hidden: Boolean): String? = n.npub?.takeIf { !hidden && it.isNotEmpty() }
}
