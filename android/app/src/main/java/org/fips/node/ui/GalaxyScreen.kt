package org.fips.node.ui

import android.content.Context
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fips.node.NodeStatus
import org.fips.node.galaxy.Adding
import org.fips.node.galaxy.GalaxyApp
import org.fips.node.galaxy.GalaxyChecker
import org.fips.node.galaxy.GalaxyCrowd
import org.fips.node.galaxy.GalaxyKeeper
import org.fips.node.galaxy.GalaxyMap
import org.fips.node.galaxy.GalaxyPilot
import org.fips.node.galaxy.GalaxySide
import org.fips.node.galaxy.GalaxySilence
import org.fips.node.galaxy.GalaxyWords
import org.fips.node.galaxy.Level
import org.fips.node.galaxy.MeshRead
import org.fips.node.galaxy.Stop
import java.io.File
import kotlin.math.hypot

/** What the map asks of the node. Everything here may block. */
class GalaxyNode(
    /** [org.fips.node.FipsNative.mesh], and the calls named after the others. */
    val read: () -> String,
    val probeStart: (String) -> Long,
    val probePoll: (Long) -> String,
    val publicNodes: () -> Int,
    /** When this phone changed network, epoch ms. */
    val changes: () -> List<Long>,
    /** Where the map keeps what it saw; null for nowhere. */
    val file: File?,
)

/** What the page can change, and what it takes from the app. */
class GalaxyActions(
    val freeName: (npub: String, name: String) -> String?,
    /** Null, or why the device was not added. */
    val add: (npub: String, addr: String, name: String) -> String?,
    val icon: (uid: Int) -> Drawable?,
    val back: () -> Unit,
)

/** What the controls show of the pilot. A new one only when it differs, so a
 *  finger that turns the map moves nothing but the map. */
internal class GalaxyView(pilot: GalaxyPilot) {
    val map = pilot.map
    val mesh = pilot.mesh
    val stop = pilot.stop
    val scene = pilot.scene
    val level = pilot.level
    val focus = pilot.focus
    val picked = pilot.picked?.let(map::node)
    val inside get() = level == Level.INSIDE

    fun same(o: GalaxyView) = map === o.map && mesh === o.mesh && stop == o.stop && scene == o.scene &&
        level == o.level && focus == o.focus && picked == o.picked
}

/**
 * The page's state: the pilot, and the loops that feed it. The pilot isn't
 * Compose state: [beat] redraws the map for each frame that moves, and [view]
 * the controls when what they show has changed.
 */
internal class GalaxyModel(private val node: GalaxyNode, private val scope: CoroutineScope, calm: Boolean) {
    val pilot = GalaxyPilot(calm)
    private val keeper = GalaxyKeeper(node.file, System.currentTimeMillis())
    private val checker = GalaxyChecker(node.probeStart, node.probePoll, scope) { scope.launch { show() } }
    private val showing = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var seen = GalaxyMap()
    private var quiet = emptySet<String>()

    var beat by mutableIntStateOf(0)
    var view by mutableStateOf(GalaxyView(pilot))
        private set

    /** The node said at least once whether it is on. */
    var asked by mutableStateOf(false)
        private set

    /** Till then a node that is off is one that restarts: the map stands. */
    var restartUntil = 0L

    fun act(what: GalaxyPilot.() -> Unit) {
        // Bring its clock up to now first: it stands still between moves.
        pilot.tick(SystemClock.uptimeMillis())
        pilot.what()
        GalaxyView(pilot).let { if (!it.same(view)) view = it }
        wake.trySend(Unit)
    }

    fun redraw() { wake.trySend(Unit) }

    suspend fun frames() {
        for (go in wake) do { val more = withFrameMillis { pilot.tick(it) }; beat++ } while (more)
    }

    private suspend fun show(): Unit = showing.withLock {
        val (map, reach, off) = Triple(seen, checker.reach, quiet)
        val new = withContext(Dispatchers.Default) { map.say(reach).hush(off).ready() }
        act { set(new) }
    }

    /** Reads the node while the page is on screen. */
    suspend fun watch(first: GalaxyPilot.() -> Unit, changing: () -> Boolean) {
        try {
            while (true) {
                val at = System.currentTimeMillis()
                val said = withContext(Dispatchers.IO) { MeshRead.parse(node.read()) }
                val off = said.answered && !said.running
                val read = if (off && (changing() || at < restartUntil)) MeshRead(error = "restarting") else said
                val had = seen.running
                seen = withContext(Dispatchers.Default) { keeper.take(read, at) }
                if (read.whole) quiet = GalaxySilence.quiet(read.heard, node.changes(), at) else if (read.answered && !read.running) quiet = emptySet()
                if (read.running) {
                    fun npubs(of: List<String>) = of.mapNotNull { read.npubs[it] }.toSet()
                    checker.tick(read.saved.filter { it.device }.map { it.npub }.toSet(), npubs(read.links.map { it.node }), at)
                } else checker.pause()
                show()
                if (!had && seen.running) act(first)
                asked = asked || read.answered
                // A silent link is drawn again soon after it is heard.
                delay(if (quiet.isEmpty()) READ_MS else READ_MS / 2)
            }
        } finally {
            checker.pause()
            // Also when the page has gone, and its scope with it.
            withContext(NonCancellable + Dispatchers.IO) { keeper.save() }
        }
    }

    suspend fun forget() {
        seen = withContext(Dispatchers.IO) { keeper.forget() }
        show()
    }

    private companion object {
        const val READ_MS = 2_000L
    }
}

/**
 * The Network Map: the mesh as a network diagram, this device in the middle.
 * Device shows its apps, Close its direct links and the user's devices, Far
 * every node it knows a path to. A line means connected, and nothing else is a
 * line. It only reads, but for the checks of the user's devices and Add.
 */
@Composable
fun GalaxyScreen(
    status: NodeStatus,
    apps: List<GalaxyApp>,
    vpnUp: Boolean,
    node: GalaxyNode,
    actions: GalaxyActions,
    /** Done once the map is up. For the demo. */
    first: GalaxyPilot.() -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val model = remember {
        GalaxyModel(node, scope, calm = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f)
    }
    val crowd = remember { galaxyCrowd(context, node) }
    var crowdLine by remember { mutableStateOf<String?>(null) }
    val painter = remember(density) { GalaxyPainter(density.density, density.fontScale) }

    var hidden by rememberSaveable { mutableStateOf(false) }
    var listOpen by rememberSaveable { mutableStateOf(false) }
    var keyOpen by rememberSaveable { mutableStateOf(false) }
    var off by remember { mutableStateOf(emptySet<String>()) }
    var adding by remember { mutableStateOf<GalaxyNew?>(null) }
    var inside by remember { mutableFloatStateOf(0f) }
    val within by remember { derivedStateOf { inside > 0.4f } }

    /** The title, the card and the buttons as they are now, dp. */
    val parts = remember { mutableStateMapOf<GalaxyPart, GalaxyBox>() }
    val view = model.view
    val ready = view.map.running
    val side = GalaxySide(apps, vpnUp, hidden)

    val changing by rememberUpdatedState(status.changing)
    LaunchedEffect(Unit) { model.frames() }
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.watch(first) { changing } } }
    LaunchedEffect(hidden, off, apps) { model.redraw() }
    LaunchedEffect(ready) { if (!ready) listOpen = false }
    val far = ready && view.stop == Stop.FAR
    LaunchedEffect(far) {
        if (far) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                if (!sparing(context)) withContext(Dispatchers.IO) { crowd.look(System.currentTimeMillis()) }
                crowdLine = crowd.line
                delay(2_000)
            }
        }
    }

    fun back() {
        if (listOpen) { listOpen = false; return }
        var left = true
        if (ready) model.act { left = !stepOut() }
        if (left) actions.back()
    }
    BackHandler { back() }

    Box(Modifier.fillMaxSize().background(Look.page)) {
        if (ready) {
            Canvas(
                Modifier.fillMaxSize()
                    .semantics {
                        contentDescription = "Mesh map. ${GalaxyWords.stop(view.stop, view.mesh)}. “Go to” has every node as a list."
                        customActions = listOf(
                            CustomAccessibilityAction("Zoom in") { model.act { zoom(true) }; true },
                            CustomAccessibilityAction("Zoom out") { model.act { zoom(false) }; true },
                        )
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val speed = VelocityTracker().apply { addPointerInputChange(down) }
                            var moved = false
                            var pinched = false
                            var held: String? = null
                            var pan = 0f
                            while (true) {
                                val event = awaitPointerEvent()
                                val fingers = event.changes.count { it.pressed }
                                event.changes.firstOrNull { it.id == down.id }?.let(speed::addPointerInputChange)
                                if (fingers == 0) break
                                val by = event.calculatePan()
                                pan += hypot(by.x, by.y)
                                if (fingers > 1) {
                                    val at = event.calculateCentroid(useCurrent = false)
                                    if (at.isValid()) {
                                        val x = (at.x / this.density).toDouble()
                                        val y = (at.y / this.density).toDouble()
                                        if (!pinched) held = model.pilot.anchor(x, y)
                                        val zoom = event.calculateZoom()
                                        if (zoom != 1f && zoom > 0f) model.act { zoom(1.0 / zoom, x, y, held) }
                                    }
                                    moved = true
                                    pinched = true
                                } else if (!pinched) {
                                    if (pan > viewConfiguration.touchSlop) moved = true
                                    if (moved) model.act { turn((by.x / density.density).toDouble(), (by.y / density.density).toDouble()) }
                                }
                                if (moved) event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                            if (!moved) {
                                val at = down.position / this.density
                                if (listOpen) listOpen = false else model.act { tap(at.x.toDouble(), at.y.toDouble()) }
                            } else if (!pinched) {
                                val v = speed.calculateVelocity()
                                model.act { fling((v.x / density.density).toDouble(), (v.y / density.density).toDouble()) }
                            }
                        }
                    },
            ) {
                model.beat
                model.pilot.resize((size.width / this.density).toDouble(), (size.height / this.density).toDouble())
                drawIntoCanvas {
                    inside = painter.draw(it.nativeCanvas, model.pilot, apps, off, hidden, parts.values).toFloat()
                }
            }
            if (within) GalaxyInside(model, { inside }, side, actions.icon)
        }
        GalaxyControls(
            model = model, status = status, side = side, off = off, crowdLine = crowdLine, listOpen = listOpen, parts = parts,
            onHide = { hidden = !hidden }, onList = { listOpen = it }, onKey = { keyOpen = true }, onOff = { off = it },
            onAdd = { listOpen = false; adding = it }, onBack = ::back, onHome = actions.back,
        )
    }
    // What is shown keeps clear of the title, the card and the buttons.
    val free = GalaxyPart.free(parts, with(density) { LocalContext.current.resources.displayMetrics.widthPixels.toDp().value })
    LaunchedEffect(free, ready) { if (free != null && ready) model.act { room(free) } }

    if (keyOpen) GalaxyKey(view.mesh, crowd.count, onForget = { scope.launch { model.forget() } }) { keyOpen = false }
    adding?.let { new ->
        GalaxyAddSheet(new, actions.freeName, onAdd = { addr, name ->
            actions.add(new.npub, addr, name).also { if (it == null) model.restartUntil = System.currentTimeMillis() + 15_000 }
        }) { adding = null }
    }
}


/** Data Saver is on and the network is a metered one: the public list waits. */
private fun sparing(context: Context): Boolean {
    val net = context.getSystemService(ConnectivityManager::class.java) ?: return false
    return net.isActiveNetworkMetered && net.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
}

private fun galaxyCrowd(context: Context, node: GalaxyNode): GalaxyCrowd {
    val kept = if (node.file == null) null else context.getSharedPreferences("network_map", Context.MODE_PRIVATE)
    return GalaxyCrowd(
        read = node.publicNodes,
        load = { kept?.let { it.getInt("public", 0) to it.getLong("public_at", 0) } },
        store = { n, at -> kept?.edit()?.putInt("public", n)?.putLong("public_at", at)?.apply() },
    )
}

internal typealias GalaxyBox = org.fips.node.galaxy.Box

/** The page's own parts over the map. */
internal enum class GalaxyPart {
    HEAD, CARD, FOOT;

    companion object {
        /** What they leave free of a map [width] dp wide. */
        fun free(p: Map<GalaxyPart, GalaxyBox>, width: Float): GalaxyBox? {
            val head = p[HEAD] ?: return null
            val foot = p[FOOT] ?: return null
            val card = p[CARD]
            val phone = width < 600
            val end = if (phone && card != null) minOf(foot.top, card.top) else foot.top
            return GalaxyBox(if (phone || card == null) 0.0 else card.right, head.bottom + 6, width.toDouble(), end - 6)
        }
    }
}

/** Says where this part is for as long as it is there. */
@Composable
internal fun Modifier.part(key: GalaxyPart, into: MutableMap<GalaxyPart, GalaxyBox>): Modifier {
    val density = LocalDensity.current.density
    DisposableEffect(key) { onDispose { into.remove(key) } }
    return onGloballyPositioned {
        val b = it.boundsInRoot()
        val box = GalaxyBox((b.left / density).toDouble(), (b.top / density).toDouble(), (b.right / density).toDouble(), (b.bottom / density).toDouble())
        if (into[key] != box) into[key] = box
    }
}
