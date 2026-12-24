package org.fips.node.galaxy

/**
 * How many public nodes are up worldwide, for one quiet line in Far. Read from
 * three relays, seldom: the list is most of a megabyte.
 */
class GalaxyCrowd(
    /** [org.fips.node.FipsNative.publicNodes]: below 1 when no relay answered. Takes seconds. */
    private val read: () -> Int,
    /** The last count and when it was read, kept so that opening the app again reads no sooner. */
    private val load: () -> Pair<Int, Long>?,
    private val store: (Int, Long) -> Unit,
) {
    @Volatile
    var count: Int? = null
        private set
    private var tried: Long? = null
    private var failed = false

    /** Read it if it is time. Off the main thread. */
    @Synchronized
    fun look(now: Long) {
        if (tried == null) load()?.let { (n, at) -> if (n > 0 && now - at in 0 until EVERY_MS) { tried = at; count = n } }
        tried?.let { if (now - it in 0 until (if (failed) RETRY_MS else EVERY_MS)) return }
        val n = read()
        tried = now
        failed = n <= 0
        count = n.takeIf { it > 0 }
        if (n > 0) store(n, now)
    }

    /** They are others' nodes: it must not read as this device's own connections. */
    val line get() = count?.let { "About $it public node${if (it == 1) "" else "s"} worldwide, not your connections" }

    companion object {
        const val EVERY_MS = 30 * 60_000L
        const val RETRY_MS = 2 * 60_000L
    }
}
