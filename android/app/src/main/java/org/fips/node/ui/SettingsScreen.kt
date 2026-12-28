package org.fips.node.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fips.node.NodeSettings

/**
 * Settings, in the iPhone app's order and words. [onSave] saves and restarts
 * a running node where it has to; it returns null, or why it was refused.
 */
@Composable
fun SettingsScreen(read: () -> NodeSettings, onSave: (NodeSettings) -> String?, onBack: () -> Unit) =
    Page("Settings", onBack) {
        var now by remember { mutableStateOf(read()) }
        var problem by remember { mutableStateOf<String?>(null) }
        var resetting by rememberSaveable { mutableStateOf(false) }
        fun save(next: NodeSettings) {
            problem = onSave(next)
            now = read()
        }

        problem?.let { Panel { Text("Not saved: $it", color = Look.amber, fontSize = 13.sp) } }
        Panel {
            SettingRow("Help route for others", HELP_ROUTE, risky = true) {
                Switch(
                    checked = now.helpRoute,
                    onCheckedChange = { save(now.copy(helpRoute = it)) },
                    modifier = Modifier.semantics { contentDescription = "Help route for others" },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Look.page,
                        checkedTrackColor = Look.cyan,
                        uncheckedTrackColor = Look.page,
                        uncheckedBorderColor = Look.border,
                    ),
                )
            }
            Line()
            SettingRow("Most peers at once", MAX_PEERS) {
                Choice(
                    "Most peers at once", now.maxPeers,
                    (NodeSettings.MAX_PEERS + now.maxPeers).distinct().sorted()
                        .map { it to if (it == NodeSettings().maxPeers) "$it (default)" else "$it" },
                ) { save(now.copy(maxPeers = it)) }
            }
            Line()
            SettingRow("Log detail", LOG_DETAIL) {
                Choice("Log detail", now.logLevel, NodeSettings.LOG_LEVELS) { save(now.copy(logLevel = it)) }
            }
            Line()
            SettingRow("Reset settings", RESET, risky = true) {
                TextButton(onClick = { resetting = true }) { Text("Reset…", color = Look.amber) }
            }
        }
        Quiet("A change to the first two restarts the node, which drops its links for a few seconds.")

        if (resetting) {
            AlertDialog(
                onDismissRequest = { resetting = false },
                containerColor = Look.panel,
                title = { Text("Reset settings?", color = Look.text) },
                text = { Text(RESET, color = Look.textQuiet) },
                confirmButton = {
                    TextButton(onClick = { resetting = false; save(NodeSettings()) }) { Text("Reset", color = Look.red) }
                },
                dismissButton = {
                    TextButton(onClick = { resetting = false }) { Text("Cancel", color = Look.textQuiet) }
                },
            )
        }
    }

private const val HELP_ROUTE =
    "Lets other people's traffic pass through this phone on its way across the mesh. Uses more battery and data, " +
        "and other people's traffic passes through this phone. While it is off, a device linked only to this phone " +
        "can't reach the rest of the mesh."
private const val MAX_PEERS =
    "How many nodes this phone links to at the same time. Fewer uses less battery and data."
private const val LOG_DETAIL =
    "How much the node writes to its log. Use Debug or Trace only while chasing a problem: they write a lot."
private const val RESET =
    "Puts every setting on this page back to how a new install has it. Your devices and this phone's npub stay."

/** One row: title, what it does under the ⓘ, and its control on the right. */
@Composable
private fun SettingRow(title: String, info: String, risky: Boolean = false, control: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (risky) {
                Icon(Glyphs.Warning, contentDescription = "Careful", tint = Look.amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
            }
            // Title and ⓘ take what the control leaves, so every control ends at the right edge.
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Look.text, modifier = Modifier.weight(1f, fill = false))
                IconButton(onClick = { open = !open }) {
                    Icon(Glyphs.Info, contentDescription = "About $title", tint = Look.cyan, modifier = Modifier.size(18.dp))
                }
            }
            control()
        }
        if (open) Text(info, color = if (risky) Look.amber else Look.textQuiet, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun Line() = HorizontalDivider(color = Look.border, thickness = 0.5.dp)

/** The value now; a tap opens the others. */
@Composable
private fun <T> Choice(title: String, value: T, choices: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val words = choices.firstOrNull { it.first == value }?.second ?: "$value"
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "$title, $words" }) {
            Text(words, color = Look.cyan, fontSize = 14.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (choice, label) ->
                DropdownMenuItem(
                    text = { Text(label, color = Look.text) },
                    trailingIcon = {
                        if (choice == value) Icon(Glyphs.Check, contentDescription = "Chosen", tint = Look.cyan, modifier = Modifier.size(18.dp))
                    },
                    onClick = { open = false; onPick(choice) },
                )
            }
        }
    }
}
