// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.preferences

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.swipe.SwipeGesture
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows the state of the swipe model and imports model.pte and metadata.json. */
@Composable
fun SwipeModelPref(setting: Setting) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(SwipeGesture.statusText(ctx)) }
    var showDialog by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            status = "Copying…"
            val message = withContext(Dispatchers.IO) { SwipeGesture.import(ctx, uris) }
            SwipeGesture.prepare(ctx)
            Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
            status = SwipeGesture.statusText(ctx)
        }
    }
    Preference(
        name = setting.title,
        description = status,
        onClick = { status = SwipeGesture.statusText(ctx); showDialog = true }
    )
    if (showDialog) {
        ConfirmationDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(setting.title) },
            confirmButtonText = stringResource(R.string.neural_model_import),
            onConfirmed = { launcher.launch(arrayOf("*/*")) },
            neutralButtonText = if (SwipeGesture.isInstalled(ctx)) stringResource(R.string.neural_model_remove) else null,
            onNeutral = { SwipeGesture.remove(ctx); status = SwipeGesture.statusText(ctx) },
            content = {
                Column {
                    Text(stringResource(R.string.swipe_model_help))
                }
            }
        )
    }
}
