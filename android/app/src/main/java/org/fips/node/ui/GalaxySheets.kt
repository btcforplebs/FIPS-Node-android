package org.fips.node.ui

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.graphics.drawable.toBitmap
import org.fips.node.Nickname
import org.fips.node.NodeStatus
import org.fips.node.galaxy.Adding
import org.fips.node.galaxy.GalaxyApp
import org.fips.node.galaxy.GalaxyMap
import org.fips.node.galaxy.GalaxySide
import org.fips.node.galaxy.GalaxyWords
import org.fips.node.galaxy.LinkKind
import org.fips.node.galaxy.smooth

/** The node being added, as it was when its button was pressed. */
internal class GalaxyNew(can: Adding.Can, val title: String, hidden: Boolean) {
    val npub = can.npub

    /** The address it is saved with already, if any: adding must not lose it. */
    val addr = can.addr

    /** Null with names hidden, or when it is the title. */
    val short = NodeStatus.short(npub).takeIf { !hidden && it != title }
}

/** Adds one node to the user's devices, as "Add a device" on Peers does. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalaxyAddSheet(new: GalaxyNew, freeName: (String, String) -> String?, onAdd: (addr: String, name: String) -> String?, onClose: () -> Unit) {
    var nickname by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Look.page) {
        Column(Modifier.imePadding().padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Add to your devices", color = Look.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    Text(new.title, color = Look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    new.short?.let { Text(it, color = GalaxyQuiet, fontFamily = Look.mono, fontSize = 12.sp, maxLines = 1) }
                }
                Quiet("To connect from this device to it, add this device on it too.")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NicknameField(nickname, { freeName(new.npub, it) }) { nickname = it; problem = null }
                }
                Quiet("Adding restarts the node, which drops its links for a few seconds.")
            }
            // Always in sight, with the reason when it didn't work.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Glyphs.Warning, contentDescription = "Warning", tint = Look.amber, modifier = Modifier.padding(top = 1.dp).size(18.dp))
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("Are you sure?") }
                        append(" This lets it open connections to this device. Only add devices you know.")
                    },
                    color = Look.amber, fontSize = 13.sp, lineHeight = 18.sp,
                )
            }
            problem?.let { Text(it, color = Look.red, fontSize = 13.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onClose, colors = ButtonDefaults.outlinedButtonColors(contentColor = Look.text), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
                Button(
                    onClick = {
                        problem = onAdd(new.addr, Nickname.make(nickname).orEmpty())
                        if (problem == null) onClose()
                    },
                    enabled = nickname.isBlank() || Nickname.make(nickname) != null,
                    colors = ButtonDefaults.buttonColors(containerColor = Look.cyan, contentColor = Look.page),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Add") }
            }
        }
    }
}

/** What every line and dot means, how many there are, and what is kept. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalaxyKey(mesh: GalaxyMap, public: Int?, onForget: () -> Unit, onClose: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    val nodes = mesh.nodes
    val there = nodes.filter { it.hop != null }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Look.page) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Key", color = Look.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            Panel("Your device’s direct connections") {
                LinkKind.entries.forEach { kind ->
                    val n = nodes.count { it.link == kind && !it.waiting }
                    if (kind != LinkKind.OTHER || n > 0) KeyRow(kind.word, n) { LineMark(Color(GalaxyInk.of(kind))) }
                }
                Quiet("A line always means connected. The colour says what the connection runs over. After your device changes network, a connection that hasn’t answered yet says “Reconnecting…” and has no line.")
            }
            Panel("Other connections") {
                KeyRow("Between other nodes", mesh.joined.count { it.link == null }) { LineMark(Color(GalaxyInk.TREE), thin = true) }
                Quiet("A thin line joins a node to its parent in the mesh, as your node learned it. What it runs over isn’t known.")
            }
            Panel("Dots") {
                KeyRow("This device") { Dot(GalaxyInk.YOU, 14) }
                KeyRow("Your devices", nodes.count { it.mine }) { Yours() }
                KeyRow("The root, the top of the tree") {
                    Box(Modifier.size(13.dp).border(1.4.dp, Color(GalaxyInk.ROOT), CircleShape), contentAlignment = Alignment.Center) { Dot(GalaxyInk.ROOT, 7) }
                }
                KeyRow("Other nodes", there.count { !it.me && !it.mine && it.link == null && it.day == null }) { Dot(GalaxyInk.FAR, 8) }
                KeyRow("Seen in the last 7 days, not there now", there.count { it.day != null }) { Box(Modifier.alpha(GalaxyInk.PAST.toFloat())) { Dot(GalaxyInk.FAR, 8) } }
                Quiet(
                    "A dot with no line isn’t directly connected to anything your device knows of. In Far, each ring is one hop further from your device. Where a dot is on its ring is not a real place." +
                        if (mesh.left > 0) " Your node knows ${mesh.left} more that aren’t on the map." else "",
                )
            }
            Panel("Worldwide") {
                KeyRow("Public nodes online", public) { Icon(Glyphs.Globe, contentDescription = null, tint = GalaxyQuiet, modifier = Modifier.size(18.dp)) }
                Quiet("Nodes that put themselves on the public list in the last hour. They aren’t your connections and aren’t on the map. The list is read from three relays when Far opens, at most every 30 minutes, and not while Data Saver is on.")
            }
            Panel("On this phone") {
                Quiet("Network Map remembers for 7 days which nodes it saw and how they were joined, on this phone only. It never keeps names, IP addresses, sessions or who you looked up.")
                TextButton(onClick = { asking = true }) { Text("Forget seen nodes", color = Look.red) }
            }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        containerColor = Look.panel,
        title = { Text("Forget seen nodes?", color = Look.text) },
        text = { Text("Only what your node knows now stays on the map.", color = GalaxyQuiet) },
        confirmButton = { TextButton(onClick = { asking = false; onForget(); onClose() }) { Text("Forget", color = Look.red) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel", color = GalaxyQuiet) } },
    )
}

@Composable
private fun Dot(color: Int, size: Int) = Box(Modifier.size(size.dp).background(Color(color), CircleShape))

@Composable
private fun KeyRow(title: String, count: Int? = null, sign: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 28.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) { sign() }
        Text(title, color = Look.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        count?.let { Text("$it", color = GalaxyQuiet, fontSize = 15.sp) }
    }
}

/** What is inside the node in focus, over its disc: this device's apps, or a closed door. */
@Composable
internal fun GalaxyInside(model: GalaxyModel, open: () -> Float, side: GalaxySide, icon: (Int) -> Drawable?) {
    val pilot = model.pilot
    val focus = model.view.focus
    val node = model.view.map.node(focus) ?: return
    val density = LocalDensity.current
    val r = pilot.stage.disc
    // A disc can't grow or scroll.
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))) {
        Box(
            Modifier.size((r * 2).dp).graphicsLayer {
                model.beat
                val i = pilot.map.place(focus)
                val at = i?.let(pilot::spot)?.let { pilot.lens().point(it) }
                if (at == null) { alpha = 0f; return@graphicsLayer }
                val scale = (pilot.stage.radius(node, at) / r).toFloat()
                alpha = smooth(open().toDouble(), 0.5, 1.0).toFloat()
                scaleX = scale
                scaleY = scale
                translationX = ((at.x - r) * density.density).toFloat()
                translationY = ((at.y - r) * density.density).toFloat()
            },
        ) {
            val ink = if (node.me) Look.page else Look.text
            val vpn = "Apps using the VPN aren’t listed: the node can’t tell which they are."
            when {
                !node.me -> Message(
                    "Apps not known from here", if (node.mine) "Open Network Map on that device to see them." else "Nodes don’t share their apps.",
                    ink, Modifier.align(Alignment.Center),
                )
                side.apps.isEmpty() -> Message(
                    "No app is attached", if (side.vpn) vpn else "FIPS apps show up here while they use this node.", ink, Modifier.align(Alignment.Center),
                )
                else -> {
                    // Apps open to the mesh sit on the edge; the others, and those it has no room for, are inside.
                    val edge = side.apps.filter { it.open }.take(1)
                    val rest = (side.apps - edge.toSet()).sortedBy { !it.open }
                    val shown = rest.take(if (edge.isEmpty()) 4 else 2)
                    edge.forEach { AppTile(it, side.hidden, Color.White, ink, icon, Modifier.align(Alignment.TopCenter).offset(y = (-23).dp)) }
                    Column(Modifier.align(Alignment.Center).offset(y = if (edge.isEmpty()) 0.dp else (r * 0.24).dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        shown.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { row.forEach { AppTile(it, side.hidden, Color(GalaxyInk.APP), ink, icon) } }
                        }
                    }
                    val left = rest.size - shown.size
                    Text(
                        if (left > 0) "+$left more in Apps using this node" else if (side.vpn) "Apps using the VPN aren’t listed" else "Attached now",
                        color = ink, fontSize = 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = (r * 0.12).dp).widthIn(max = (r * 1.05).dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppTile(app: GalaxyApp, hidden: Boolean, plate: Color, ink: Color, icon: (Int) -> Drawable?, modifier: Modifier = Modifier) {
    Column(modifier.width(132.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val picture = remember(app.uid) { runCatching { icon(app.uid)?.toBitmap(144, 144)?.asImageBitmap() }.getOrNull() }
        val shape = RoundedCornerShape(13.dp)
        Box(Modifier.size(46.dp).background(plate, shape).border(2.dp, Look.page, shape).clip(shape)) {
            // An icon gives the app away, so it hides with the name.
            if (!hidden && picture != null) Image(picture, contentDescription = null, modifier = Modifier.size(46.dp))
        }
        if (!hidden) Text(app.name, color = ink, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        @Composable
        fun small(text: String) = Text(text, color = ink, fontSize = 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center)
        small("for ${Format.duration(app.attachedS)}")
        if (app.open) small("Open to the mesh")
        if (!hidden) small(app.portLine)
    }
}

@Composable
private fun Message(title: String, text: String, ink: Color, modifier: Modifier) {
    Column(modifier.padding(horizontal = 44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(text, color = ink, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
}
