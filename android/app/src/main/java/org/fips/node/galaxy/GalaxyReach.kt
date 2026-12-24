package org.fips.node.galaxy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How one of the user's devices is reached now. */
sealed interface Reach {
    /** A direct link is up. */
    data object Linked : Reach

    /** It answered through the mesh. How far, when the check could tell. */
    data class Away(val hops: Int?) : Reach

    /** No answer yet, and none missed yet. */
    data object Checking : Reach

    /** It didn't answer, more than once. */
    data object Gone : Reach
}

/** What one check of a device found. */
sealed interface Answer {
    data class Reached(val hops: Int?) : Answer
    data object Missed : Answer

    /** Nothing came back over a session that was open already: the node can't
     *  tell a device that is gone from one that reports later. */
    data object Unsure : Answer

    /** The check itself didn't run: the node is restarting, or all places are taken. */
    data object None : Answer

    companion object {
        /** From `mesh::answer` in the core; null while it still runs. */
        fun of(word: String): Answer? = when (word.substringBefore(' ')) {
            "running" -> null
            "reached" -> Reached(word.substringAfter(' ', "").toIntOrNull())
            "missed" -> Missed
            "unsure" -> Unsure
            else -> None
        }
    }
}

/**
 * Checks of the user's devices while the map is on screen: which are due, and
 * what each answer changes. A device with a direct link needs none.
 */
class GalaxyChecks {
    private class One {
        var reach: Reach = Reach.Checking
        var started: Long? = null
        var running = false

        /** Asked again at once: one miss changes nothing. */
        var again = false
        var missed = 0
        var unsure = 0
    }

    private val all = HashMap<String, One>()

    val reach: Map<String, Reach> get() = all.mapValues { it.value.reach }

    /** The devices to check now, marked as being checked. All by npub. */
    fun due(own: Set<String>, linked: Set<String>, now: Long): List<String> {
        val ask = own - linked
        // A link that comes up says it all; when it goes, the device is asked anew.
        all.entries.removeAll { (n, o) -> n !in ask && !(o.running && n in own) }
        for (n in linked) all[n]?.run { reach = Reach.Checking; missed = 0; unsure = 0 }
        val free = MOST - all.values.count { it.running }
        if (free <= 0) return emptyList()
        // The one that waited longest first.
        return ask.filter { n ->
            val o = all[n]
            val at = o?.started ?: return@filter true
            !o.running && (o.again || now - at >= EVERY_MS || now < at)
        }.sortedWith(compareBy({ all[it]?.started ?: Long.MIN_VALUE }, { it })).take(free).onEach { n ->
            all.getOrPut(n) { One() }.run { started = now; running = true; again = false }
        }
    }

    /** Nothing is asked any more; till the next check, what was known stands. */
    fun pause() = all.values.forEach { it.running = false; it.started = null }

    fun got(npub: String, a: Answer) {
        val o = all[npub] ?: return
        o.running = false
        when (a) {
            is Answer.Reached -> { o.reach = Reach.Away(a.hops); o.missed = 0; o.unsure = 0 }
            Answer.Missed -> {
                o.missed++
                // Tried once more before it counts; till then what was known stands.
                if (o.missed + o.unsure > 1) o.reach = Reach.Gone else o.again = true
            }
            Answer.Unsure -> {
                o.unsure++
                if (o.unsure >= UNSURES) o.reach = Reach.Gone else if (o.unsure == 1 && o.missed == 0) o.again = true
            }
            Answer.None -> Unit
        }
    }

    companion object {
        const val EVERY_MS = 30_000L

        /** At once, as many as the node takes. */
        const val MOST = 4

        /** Answers in a row that leave it open, before the device counts as gone. */
        const val UNSURES = 4
    }
}

/** Runs [checks] through the node. The core lets only the user's devices through. */
class GalaxyChecker(
    /** [org.fips.node.FipsNative.probeStart] and `probePoll`; both wait on the node. */
    private val start: (String) -> Long,
    private val poll: (Long) -> String,
    private val scope: CoroutineScope,
    private val changed: () -> Unit,
) {
    private val checks = GalaxyChecks()
    private val jobs = HashMap<String, Job>()

    val reach get() = checks.reach

    fun tick(own: Set<String>, linked: Set<String>, now: Long) {
        for (npub in checks.due(own, linked, now)) jobs[npub] = scope.launch {
            val answer = ask(npub)
            jobs -= npub
            checks.got(npub, answer)
            changed()
        }
    }

    private suspend fun ask(npub: String): Answer {
        val id = withContext(Dispatchers.IO) { start(npub) }
        if (id < 0) return Answer.None
        repeat(LONGEST_S) {
            delay(1_000)
            Answer.of(withContext(Dispatchers.IO) { poll(id) })?.let { return it }
        }
        return Answer.None
    }

    fun pause() {
        jobs.values.toList().forEach { it.cancel() }
        jobs.clear()
        checks.pause()
    }

    private companion object {
        /** The node gives a check about half a minute at most. */
        const val LONGEST_S = 45
    }
}
