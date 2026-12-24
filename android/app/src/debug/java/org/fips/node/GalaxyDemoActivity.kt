package org.fips.node

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.fips.node.galaxy.GalaxyApp
import org.fips.node.galaxy.Stop
import org.fips.node.ui.FipsTheme
import org.fips.node.ui.GalaxyActions
import org.fips.node.ui.GalaxyNode
import org.fips.node.ui.GalaxyScreen
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * The Network Map over a made-up mesh, for looking at it without a node.
 * Nothing in it is a real node, npub or address, and nothing is asked, added
 * or kept. Extras: `--es apps none` for no apps, `--ez alone true` for a node
 * with no links, `--ez off true`, `--ei nodes 5000` for that many more nodes,
 * `--ez changes true` for a mesh that differs a little at every read, `--ez
 * silent true` for two links lost in a change of network, `--es stop far` or
 * `device`, and `--es pick b` for a node to pick.
 */
class GalaxyDemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val apps = if (intent.getStringExtra("apps") == "none") emptyList() else listOf(
            GalaxyApp(1, "Vault app", 7_500, listOf(4870)),
            GalaxyApp(2, "Signer app", 620),
            GalaxyApp(3, "Notes app", 42),
        )
        val extra = intent.getIntExtra("nodes", 0)
        val silent = intent.getBooleanExtra("silent", false)
        // Made up front, so that making them isn't in what is measured.
        val meshes = when {
            intent.getBooleanExtra("off", false) -> listOf("""{"running":false}""")
            intent.getBooleanExtra("alone", false) -> listOf(alone())
            intent.getBooleanExtra("changes", false) -> List(8) { mesh(extra, it, silent) }
            else -> listOf(mesh(extra, silent = silent))
        }
        val reads = AtomicInteger()
        val node = GalaxyNode(
            read = { meshes[reads.getAndIncrement() % meshes.size] },
            probeStart = { if (it.endsWith("tablet")) 1 else 2 },
            probePoll = { if (it == 1L) "missed" else "reached 4" },
            publicNodes = { 707 },
            changes = { if (silent) listOf(System.currentTimeMillis() - 20_000) else emptyList() },
            file = null,
        )
        val actions = GalaxyActions(
            freeName = { _, name -> name },
            add = { _, _, _ -> "This is a made-up node" },
            icon = { null },
            back = ::finish,
        )
        setContent {
            FipsTheme {
                GalaxyScreen(NodeStatus(phase = NodeStatus.Phase.ON), apps, vpnUp = true, node = node, actions = actions) {
                    intent.getStringExtra("stop")?.let { show(Stop.valueOf(it.uppercase())) }
                    intent.getStringExtra("pick")?.let { goTo(it) }
                }
            }
        }
    }

    private fun alone() = JSONObject()
        .put("running", true).put("node", "phone")
        .put("tree", JSONObject().put("root", "phone").put("mine", JSONArray(listOf("phone"))))
        .toString()

    /** [turn] above 0: the same mesh with 1 node in 50 replaced, other ones each
     *  turn, and two links changed. Its size stays. */
    private fun mesh(extra: Int, turn: Int = 0, silent: Boolean = false): String {
        val random = Random(20261222)
        val parent = HashMap<String, String>()
        var count = 0
        fun node(up: String, id: String = "demo%028d".format(++count)) = id.also { parent[it] = up }
        fun grow(up: String, depth: Int) {
            repeat((listOf(0, 4, 2, 1, 1)[depth] * (0.35 + random.nextDouble() * 1.1)).toInt()) {
                val kid = node(up)
                if (depth < 4) grow(kid, depth + 1)
            }
        }
        val root = "root"
        val a = node(root, "a")
        val b = node(root, "b")
        node(a, "phone")
        val tops = List(5) { node(root) }
        val laptop = node("phone", "laptop")
        val shed = node(b, "shed")
        val tablet = "tablet"
        val desktop = node(tops[0], "desktop")
        val cabin = node(shed, "cabin")
        (listOf(a, b) + tops).forEach { grow(it, 1) }
        listOf(shed, desktop).forEach { grow(it, 3) }
        val all = parent.keys.sorted().toMutableList()
        repeat(extra) { all += node(all[random.nextInt(all.size / 3)]) }
        val far = parent.keys.first { it.startsWith("demo") && parent[parent[it]] == b }
        if (turn > 0) {
            val ups = parent.values.toSet()
            val ends = parent.keys.filter { it.startsWith("demo") && it !in ups && it != far }.sorted()
            val stay = ups.filter { it.startsWith("demo") }.sorted()
            val change = Random(turn)
            ends.shuffled(change).take((parent.size / 50).coerceAtLeast(1)).forEach {
                parent.remove(it)
                node(stay[change.nextInt(stay.size)], "demo%02d%026d".format(turn, ++count))
            }
        }
        val odd = turn % 2 == 1
        val now = System.currentTimeMillis()

        fun way(id: String) = generateSequence(id) { parent[it] }.toList()
        fun npub(id: String) = "npub1demo" + "0".repeat(48) + id
        fun link(id: String, kind: String, rtt: Double, heard: Boolean = true) =
            JSONObject().put("node", id).put("npub", npub(id)).put("kind", kind).put("rtt_ms", rtt).put("last_seen_ms", now - if (heard) 1_000 else 60_000)
        fun saved(id: String) = JSONObject().put("node", id).put("npub", npub(id)).put("alias", id).put("device", true)
        fun named(id: String) = JSONObject().put("node", id).put("npub", npub(id))
        return JSONObject()
            .put("running", true)
            .put("node", "phone").put("npub", npub("phone"))
            .put("tree", JSONObject().put("root", root).put("mine", JSONArray(way("phone"))).put("peers", JSONArray(listOf(JSONArray(way(a)), JSONArray(way(b))))))
            // One step each: the rest of every way is in another's.
            .put("routes", JSONArray(parent.keys.sorted().map { JSONArray(way(it).take(2)) }))
            .put("links", JSONArray(listOf(
                link(a, "udp", 41.0, !silent), link(b, if (odd) "udp" else "tcp", 87.0 + turn, !silent),
                link(shed, "aware", 6.0), link(laptop, "lan", 3.4), link(desktop, if (odd) "lan" else "ble", 31.0 + turn),
            )))
            .put("sessions", JSONArray(listOf(
                named(cabin).put("rtt_ms", 142.0).put("ours", true),
                named(far).put("rtt_ms", 214.0).put("ours", false),
            )))
            .put("npubs", JSONArray(tops.map(::named)))
            .put("public", JSONArray(listOf(named(a), named(b))))
            .put("saved", JSONArray(listOf(saved(laptop), saved(desktop), saved(cabin), saved(tablet))))
            .put("more", 12)
            .toString()
    }
}
