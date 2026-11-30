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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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

/** Manage the folders shown as tabs in the keyboard's GIF panel: add (system folder picker), rename, remove. */
@Composable
fun GifFoldersPreference(setting: Setting) {
    val context = LocalContext.current
    var folders by remember { mutableStateOf(GifFolders.list(context)) }
    var showDialog by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<GifFolders.Folder?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            GifFolders.add(context, uri)
            folders = GifFolders.list(context)
        }
    }
    Preference(
        name = setting.title,
        onClick = { folders = GifFolders.list(context); showDialog = true },
        description = if (folders.isEmpty()) "None added" else folders.joinToString { it.name }
    )
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(setting.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Each folder becomes a tab in the GIF panel. Tap a name to rename it.", style = MaterialTheme.typography.bodySmall)
                    if (folders.isEmpty()) Text("No folders yet.", modifier = Modifier.padding(vertical = 8.dp))
                    folders.forEach { folder ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                folder.name,
                                modifier = Modifier.weight(1f).clickable { renaming = folder }.padding(vertical = 10.dp),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            TextButton(onClick = {
                                GifFolders.remove(context, folder.uri)
                                folders = GifFolders.list(context)
                            }) { Text("Remove") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker.launch(null) }) { Text("Add folder") } },
            dismissButton = { TextButton(onClick = { showDialog = false }) { Text("Close") } }
        )
    }
    renaming?.let { folder ->
        TextInputDialog(
            onDismissRequest = { renaming = null },
            onConfirmed = {
                GifFolders.rename(context, folder.uri, it.trim())
                folders = GifFolders.list(context)
                renaming = null
            },
            initialText = folder.name,
            title = { Text("Tab name") }
        )
    }
}
