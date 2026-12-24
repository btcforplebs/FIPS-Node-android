package org.fips.node.galaxy

/** When this device changed network, epoch ms, oldest first. Fed by
 *  [org.fips.node.core.NetworkWatch] for as long as the process has a node. */
class NetworkChanges {
    @Volatile
    var times: List<Long> = emptyList()
        private set
    private var last: String? = null

    /** The network in use, as words. Android says the same one again and again:
     *  only another one is a change, and the first is where it starts. */
    @Synchronized
    fun saw(network: String, now: Long) {
        if (last != null && last != network) times = (times + now).takeLast(MOST)
        last = network
    }

    private companion object {
        /** The node drops a silent link long before this many changes. */
        const val MOST = 50
    }
}

/**
 * Which direct links went silent when this device changed network. One can be
 * dead for half a minute before the node drops it; till something arrives over
 * it again it has no line, and its card says "Reconnecting…".
 */
object GalaxySilence {
    /** How long a link may be silent after a change. A healthy one with nothing
     *  to carry is still heard every 5 s (the other side's report). Worst case
     *  one is lost in the change, and the next is up to 5 s, a tick and a read
     *  later: under 8 s. */
    const val WAIT_MS = 8_000L

    /** What still came in over the old network as it went away proves nothing:
     *  a link last heard this soon after a change is watched too. */
    const val LATE_MS = 2_000L

    /** The nodes whose links are silent, from when each was last [heard],
     *  0 for one the node doesn't know. All epoch ms. */
    fun quiet(heard: Map<String, Long>, changes: List<Long>, now: Long): Set<String> = heard.filterValues { at ->
        val change = if (at > 0) changes.firstOrNull { it > at - LATE_MS } else null
        change != null && now - maxOf(at, change) >= WAIT_MS
    }.keys
}
