package org.fips.node.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.fips.node.NodeStatus
import org.fips.node.galaxy.Adding
import org.fips.node.galaxy.GalaxyCard
import org.fips.node.galaxy.GalaxyMap
import org.fips.node.galaxy.GalaxySide
import org.fips.node.galaxy.GalaxyWords
import org.fips.node.galaxy.Level
import org.fips.node.galaxy.LinkKind
import org.fips.node.galaxy.Step
import org.fips.node.galaxy.Stop

/** Quiet text that still reads over the map (4.5:1 and up on a panel). */
internal val GalaxyQuiet = Color(0xFFA2A2AA)
private val CardShape = RoundedCornerShape(16.dp)

/** The title, the card, the key's switches and the stops, over the map. */
@Composable
internal fun BoxScope.GalaxyControls(
    model: GalaxyModel,
    status: NodeStatus,
    side: GalaxySide,
    off: Set<String>,
    crowdLine: String?,
    listOpen: Boolean,
    parts: MutableMap<GalaxyPart, GalaxyBox>,
    onHide: () -> Unit,
    onList: (Boolean) -> Unit,
    onKey: () -> Unit,
    onOff: (Set<String>) -> Unit,
    onAdd: (GalaxyNew) -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
) {
    val view = model.view
    val ready = view.map.running
    val screen = LocalConfiguration.current
    val phone = screen.screenWidthDp < 600
    // With large text a phone's card is tall: the switches under it would leave it no room.
    val large = phone && screen.fontScale >= 1.3f

    // The page's own colour under the title, so a line never runs through a word.
    Shade(Modifier.align(Alignment.TopCenter).height(120.dp), top = true)
    if (ready) Shade(Modifier.align(Alignment.BottomCenter).height(170.dp), top = false)
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().part(GalaxyPart.HEAD, parts).padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) { Icon(Glyphs.Back, contentDescription = "Back", tint = Look.cyan) }
            Column(Modifier.weight(1f)) {
                Text(GalaxyWords.PAGE, color = Look.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                if (ready) Text(GalaxyWords.where(model.pilot, side.hidden), color = GalaxyQuiet, fontSize = 13.sp, lineHeight = 16.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (ready) {
                Round(if (side.hidden) Glyphs.EyeOff else Glyphs.Eye, if (side.hidden) "Show names" else "Hide names", lit = side.hidden, onClick = onHide)
                if (large) Round(Glyphs.Search, "Go to") { onList(!listOpen) } else Pill("Go to", Glyphs.Search) { onList(!listOpen) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!ready) {
                if (model.asked || !status.on) Text(
                    if (status.changing) "The node is starting…" else "The node is off. Turn it on to see the mesh.",
                    color = GalaxyQuiet, fontSize = 15.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                )
                return@Box
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                view.picked?.let { n ->
                    val foot = parts[GalaxyPart.FOOT]?.top ?: (screen.screenHeightDp - 88.0)
                    val room = if (phone) model.pilot.stage.cardRoom(view.inside, foot - 10) else 420.0
                    // The weight: what is under the card always keeps its place.
                    Card(model, view, n, status, side, Modifier.weight(1f, fill = false).widthIn(max = if (phone) 560.dp else 360.dp).heightIn(max = room.dp).part(GalaxyPart.CARD, parts), onAdd)
                }
                // The stops are last, so they stay in one place.
                Column(
                    Modifier.fillMaxWidth().part(GalaxyPart.FOOT, parts).padding(bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (view.picked == null && view.stop == Stop.FAR && crowdLine != null) {
                        Text(crowdLine, color = GalaxyQuiet, fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center)
                    }
                    if (!view.inside && !(view.picked != null && large)) Strip(view.map, off, onKey, onOff)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Round(Glyphs.Home, "Home", onClick = onHome)
                        Stops(view.stop, Modifier.widthIn(max = 340.dp).weight(1f, fill = false)) { onList(false); model.act { show(it) } }
                    }
                }
            }
            if (listOpen) GoTo(view.mesh, side.hidden, Modifier.align(Alignment.TopEnd)) { id ->
                onList(false)
                model.act { goTo(id) }
            }
        }
    }
}

@Composable
private fun Shade(modifier: Modifier, top: Boolean) {
    val stops = arrayOf(0f to Look.page, 0.55f to Look.page.copy(alpha = 0.85f), 1f to Color.Transparent)
    Box(modifier.fillMaxWidth().background(
        if (top) Brush.verticalGradient(*stops) else Brush.verticalGradient(*stops.map { (at, c) -> 1 - at to c }.reversed().toTypedArray()),
    ))
}

// ---- the card ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Card(
    model: GalaxyModel, view: GalaxyView, n: GalaxyMap.Node, status: NodeStatus, side: GalaxySide, modifier: Modifier, onAdd: (GalaxyNew) -> Unit,
) {
    val add = Adding.of(n, status.savedPeers)
    val card = GalaxyWords.card(n, view.mesh, side, view.inside, add.line, Step.day(System.currentTimeMillis()))
    val color = Color(GalaxyInk.of(n))
    val short = n.npub?.let(NodeStatus::short)?.takeIf { !side.hidden && it != card.title }
    // Beside the name there is no room for it then.
    val large = LocalConfiguration.current.fontScale >= 1.3f
    @Composable
    fun actions() {
        val look = !view.inside && !n.me && n.pos != null
        val path = look && (view.scene != Stop.FAR || view.level == Level.NODE) && view.mesh.node(n.id)?.pos != null
        val npub = GalaxyWords.npub(n, side.hidden)
        val can = add as? Adding.Can
        if (!look && can == null && npub == null) return
        FlowRow(Modifier.padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The filled one is always first.
            if (can != null) Action("Add", strong = true, label = "Add to your devices") { onAdd(GalaxyNew(can, card.title, side.hidden)) }
            if (can != null && npub != null) CopyNpub(npub)
            if (look) Action("Look inside", strong = can == null) { model.act { lookInside(n.id) } }
            if (path) Action("Whole path", strong = false) { model.act { path(n.id) } }
            if (can == null && npub != null) CopyNpub(npub)
        }
    }
    Box(modifier.fillMaxWidth().background(Look.panel.copy(alpha = 0.96f), CardShape).border(1.dp, Look.border, CardShape)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.padding(end = 36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (n.mine) Yours() else Box(Modifier.size(9.dp).background(color, CircleShape))
                Text(card.title, color = Look.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).semantics { heading(); contentDescription = card.spoken })
                if (!large) short?.let { Npub(it) }
            }
            if (large) short?.let { Npub(it) }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                card.lines.forEach {
                    Text(
                        it.text, fontSize = 13.5.sp, lineHeight = 18.sp,
                        fontWeight = if (it.tone == GalaxyCard.Tone.YOURS) FontWeight.SemiBold else null,
                        color = when (it.tone) {
                            GalaxyCard.Tone.YOURS -> Color(GalaxyInk.MINE)
                            GalaxyCard.Tone.MAIN -> Look.text
                            GalaxyCard.Tone.QUIET -> GalaxyQuiet
                        },
                    )
                }
                if (view.inside) actions()
                if (view.inside && n.me) Links(view.mesh, side.hidden) { id -> model.act { goTo(id) } }
            }
            if (!view.inside) actions()
        }
        IconButton(onClick = { model.act { close() } }, modifier = Modifier.align(Alignment.TopEnd)) {
            Icon(Glyphs.Close, contentDescription = "Close card", tint = GalaxyQuiet, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun Npub(short: String) =
    Text(short, color = GalaxyQuiet, fontFamily = Look.mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** This device's own links, by name: a press picks the node. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Links(map: GalaxyMap, hidden: Boolean, onPick: (String) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    map.close.nodes.forEach { n ->
        val link = n.link ?: return@forEach
        Row(
            Modifier.widthIn(min = 140.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "Show it on the map") { onPick(n.id) }
                .heightIn(min = 48.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LineMark(Color(GalaxyInk.of(link)), Modifier.alpha(if (n.waiting) 0.3f else 1f))
            Column {
                if (!hidden) Text(n.name, color = Look.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
                Text(if (n.waiting) GalaxyWords.WAITING else link.word, color = GalaxyQuiet, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/** Copies a node's whole npub, and says so for a moment. */
@Composable
private fun CopyNpub(npub: String) {
    val context = LocalContext.current
    var copies by remember(npub) { mutableIntStateOf(0) }
    var copied by remember(npub) { mutableStateOf(false) }
    LaunchedEffect(copies) { if (copies > 0) { copied = true; delay(1_500); copied = false } }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        // As wide as before, so the other buttons stay where they are.
        Action("Copy npub", strong = false, shown = if (copied) "Copied" else null) { copyText(context, "npub", npub); copies++ }
    }
}

@Composable
private fun Action(text: String, strong: Boolean, label: String = text, shown: String? = null, onClick: () -> Unit) {
    val ink = if (strong) Look.page else Look.text
    Box(
        Modifier.clip(CircleShape).background(if (strong) Look.cyan else Color.Transparent)
            .border(1.dp, if (strong) Look.cyan else Look.border, CircleShape)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp)
            .semantics { contentDescription = shown ?: label },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.alpha(if (shown == null) 1f else 0f))
        shown?.let { Text(it, color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
    }
}

// ---- the stops and the key's switches ----

@Composable
private fun Stops(at: Stop, modifier: Modifier, onStop: (Stop) -> Unit) {
    Row(modifier.background(Look.panel, CircleShape).border(1.dp, Look.border, CircleShape).padding(horizontal = 3.dp)) {
        Stop.entries.forEach { s ->
            val on = s == at
            Box(
                Modifier.weight(1f).clip(CircleShape).selectable(on, role = Role.Tab) { onStop(s) }.heightIn(min = 48.dp).padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp).background(if (on) Look.cyanBright else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                    Text(s.word, color = if (on) Look.page else Look.text, fontSize = 15.sp, maxLines = 1,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

/** The lines there are, each a switch, and the way to the whole key. */
@Composable
private fun Strip(map: GalaxyMap, off: Set<String>, onKey: () -> Unit, onOff: (Set<String>) -> Unit) {
    val links = remember(map) { map.nodes.filter { !it.waiting }.mapNotNull { it.link }.toSet() }
    val tree = remember(map) { map.joined.any { it.link == null } }
    fun flip(key: String) = onOff(if (key in off) off - key else off + key)
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onKey).heightIn(min = 48.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Glyphs.Info, contentDescription = null, tint = Look.cyan, modifier = Modifier.size(16.dp))
            Text("Key", color = Look.cyan, fontSize = 13.sp)
        }
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Yours()
            Text("Yours", color = Look.text, fontSize = 13.sp)
        }
        LinkKind.entries.filter { it in links || it.name in off }.forEach { kind ->
            Switch(kind.word, Color(GalaxyInk.of(kind)), false, kind.name !in off) { flip(kind.name) }
        }
        if (tree) Switch("Between other nodes", Color(GalaxyInk.TREE), true, GalaxyPainter.TREE !in off) { flip(GalaxyPainter.TREE) }
    }
}

@Composable
private fun Switch(word: String, color: Color, thin: Boolean, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).toggleable(on, role = Role.Switch) { onClick() }
            .semantics { contentDescription = "$word lines"; stateDescription = if (on) "Shown" else "Hidden" }
            .heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        LineMark(color, Modifier.alpha(if (on) 1f else 0.3f), thin)
        Text(word, color = if (on) Look.text else GalaxyQuiet, fontSize = 13.sp, maxLines = 1, textDecoration = if (on) null else TextDecoration.LineThrough)
    }
}

@Composable
internal fun LineMark(color: Color, modifier: Modifier = Modifier, thin: Boolean = false) =
    Box(modifier.width(20.dp).height(if (thin) 1.2.dp else 3.2.dp).background(color, CircleShape))

/** The mark of the user's devices: a gold dot in a gold ring. */
@Composable
internal fun Yours() = Box(Modifier.size(14.dp).border(1.5.dp, Color(GalaxyInk.MINE), CircleShape), contentAlignment = Alignment.Center) {
    Box(Modifier.size(7.dp).background(Color(GalaxyInk.MINE), CircleShape))
}

@Composable
private fun Round(icon: ImageVector, label: String, lit: Boolean = false, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).background(if (lit) Look.cyanBright else Look.panel, CircleShape)
            .border(1.dp, if (lit) Look.cyanBright else Look.border, CircleShape),
    ) { Icon(icon, contentDescription = label, tint = if (lit) Look.page else Look.text, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun Pill(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(Look.panel).border(1.dp, Look.border, CircleShape)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Look.text, modifier = Modifier.size(17.dp))
        Text(text, color = Look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

// ---- go to ----

/** Every node as a list: the way round the map without a gesture. */
@Composable
private fun GoTo(map: GalaxyMap, hidden: Boolean, modifier: Modifier, onPick: (String) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val places = remember(map, search) { GalaxyWords.places(map, search) }
    Column(
        modifier.imePadding().padding(horizontal = 12.dp).width(310.dp).heightIn(max = 520.dp)
            .background(Look.panel, CardShape).border(1.dp, Look.border, CardShape),
    ) {
        Row(Modifier.padding(horizontal = 14.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Glyphs.Search, contentDescription = null, tint = GalaxyQuiet, modifier = Modifier.size(18.dp))
            BasicTextField(
                search, { search = it }, singleLine = true, cursorBrush = SolidColor(Look.cyan),
                textStyle = TextStyle(color = Look.text, fontSize = 15.sp),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Name or npub" },
                decorationBox = { field ->
                    if (search.isEmpty()) Text("Name or npub", color = GalaxyQuiet, fontSize = 15.sp)
                    field()
                },
            )
        }
        HorizontalDivider(color = Look.border)
        LazyColumn(contentPadding = PaddingValues(8.dp)) {
            if (places.isEmpty()) item { Text("No node found", color = GalaxyQuiet, fontSize = 15.sp, modifier = Modifier.padding(12.dp)) }
            places.forEach { (title, nodes) ->
                item(key = title) {
                    Text(title, color = GalaxyQuiet, fontSize = 13.sp,
                        modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 2.dp).semantics { heading() })
                }
                items(nodes, key = { it.id }) { n ->
                    val (name, more) = GalaxyWords.row(n, hidden)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onPick(n.id) }
                            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(name, color = Look.text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (!hidden && n.shortName != null) Text(n.shortName, color = GalaxyQuiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        more?.let { Text(it, color = GalaxyQuiet, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}
