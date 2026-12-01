// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.preferences

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import helium314.keyboard.keyboard.emoji.GifFolders
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.dialogs.TextInputDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Choose the folders for the keyboard's GIF panel. Every subfolder that contains GIFs becomes a tab,
 * named like the folder. Tab names can be changed.
 */
@Composable
fun GifFoldersPreference(setting: Setting) {
    val context = LocalContext.current
    var folders by remember { mutableStateOf(GifFolders.list(context)) }
    var tabs by remember { mutableStateOf<List<GifFolders.Tab>?>(null) }
    var version by remember { mutableIntStateOf(0) } // changes whenever folders or names change, triggers a rescan
    var showDialog by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<GifFolders.Tab?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            GifFolders.add(context, uri)
            folders = GifFolders.list(context)
            version++
        }
    }
    LaunchedEffect(showDialog, version) {
        if (!showDialog) return@LaunchedEffect
        tabs = null
        tabs = withContext(Dispatchers.IO) { GifFolders.discoverTabs(context) }
    }
    Preference(
        name = setting.title,
        onClick = { folders = GifFolders.list(context); version++; showDialog = true },
        description = if (folders.isEmpty()) "None added" else folders.joinToString { it.name }
    )
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(setting.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Chosen folders (subfolders are included automatically)", style = MaterialTheme.typography.labelLarge)
                    if (folders.isEmpty()) Text("None yet.", modifier = Modifier.padding(vertical = 8.dp))
                    folders.forEach { folder ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(folder.name, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                            TextButton(onClick = {
                                GifFolders.remove(context, folder.uri)
                                folders = GifFolders.list(context)
                                version++
                            }) { Text("Remove") }
                        }
                    }
                    Text("Tabs found (tap to rename)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                    val found = tabs
                    when {
                        found == null -> Text("Scanning…", modifier = Modifier.padding(vertical = 8.dp))
                        found.isEmpty() -> Text("No GIFs found yet.", modifier = Modifier.padding(vertical = 8.dp))
                        else -> found.forEach { tab ->
                            Text(
                                "${tab.name} (${tab.gifs.size})",
                                modifier = Modifier.fillMaxWidth().clickable { renaming = tab }.padding(vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker.launch(null) }) { Text("Add folder") } },
            dismissButton = { TextButton(onClick = { showDialog = false }) { Text("Close") } }
        )
    }
    renaming?.let { tab ->
        TextInputDialog(
            onDismissRequest = { renaming = null },
            onConfirmed = {
                GifFolders.renameTab(context, tab.id, it)
                renaming = null
                version++
            },
            initialText = tab.name,
            title = { Text("Tab name") },
            description = { Text("Leave empty to use the folder name (${tab.defaultName})") },
            checkTextValid = { true }
        )
    }
}
