// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** A GIF the user has on the device. */
class LocalGif(val uri: Uri, val name: String, val mime: String, val modified: Long)

/** The user's own GIF folders (picked with the system folder picker), shown as tabs in the GIF panel. */
object GifFolders {
    private const val TAG = "GifFolders"

    @Serializable
    class Folder(val uri: String, val name: String)

    fun list(context: Context): List<Folder> {
        val raw = context.prefs().getString(Settings.PREF_GIF_FOLDERS, "") ?: ""
        if (raw.isEmpty()) return emptyList()
        return runCatching { Json.decodeFromString<List<Folder>>(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, folders: List<Folder>) =
        context.prefs().edit { putString(Settings.PREF_GIF_FOLDERS, Json.encodeToString(folders)) }

    /** Adds a folder picked with ACTION_OPEN_DOCUMENT_TREE. The name defaults to the folder name. */
    fun add(context: Context, treeUri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure { Log.w(TAG, "could not persist permission", it) }
        val current = list(context)
        if (current.any { it.uri == treeUri.toString() }) return
        save(context, current + Folder(treeUri.toString(), folderName(context, treeUri)))
    }

    fun rename(context: Context, uri: String, newName: String) =
        save(context, list(context).map { if (it.uri == uri) Folder(it.uri, newName) else it })

    fun remove(context: Context, uri: String) {
        save(context, list(context).filter { it.uri != uri })
        runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun folderName(context: Context, treeUri: Uri): String {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        runCatching {
            context.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0)
            }
        }
        return DocumentsContract.getTreeDocumentId(treeUri).substringAfterLast('/').substringAfterLast(':').ifEmpty { "GIFs" }
    }

    /** GIF (and animated WebP) files directly inside the folder, newest first. Blocking. */
    fun listGifs(context: Context, folder: Folder): List<LocalGif> {
        val tree = Uri.parse(folder.uri)
        val out = ArrayList<LocalGif>()
        try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            context.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val mime = c.getString(2) ?: continue
                    val name = c.getString(1) ?: ""
                    val isGif = mime == "image/gif" || (mime == "image/webp" && name.endsWith(".webp", true)) || name.endsWith(".gif", true)
                    if (!isGif) continue
                    out.add(LocalGif(
                        DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name,
                        if (mime == "image/webp") mime else "image/gif", c.getLong(3)
                    ))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "listing ${folder.name} failed", e)
        }
        return out.sortedByDescending { it.modified }
    }

    /** Copies the GIF to the keyboard's shared file area and commits it to the editor. */
    fun send(ime: LatinIME, gif: LocalGif) {
        Thread {
            try {
                val dir = ClipboardDao.clipFilesDir
                dir.mkdirs()
                val ext = if (gif.mime == "image/webp") "webp" else "gif"
                val file = File(dir, "tsb_gif_${gif.uri.toString().hashCode().toUInt()}_${gif.modified}.$ext")
                if (!file.exists()) {
                    ime.contentResolver.openInputStream(gif.uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
                        ?: throw IllegalStateException("could not open ${gif.uri}")
                }
                Handler(Looper.getMainLooper()).post { deliver(ime, gif, file) }
            } catch (e: Exception) {
                Log.w(TAG, "sending gif failed", e)
                Handler(Looper.getMainLooper()).post { KeyboardSwitcher.getInstance().showToast("Couldn't read that GIF", false) }
            }
        }.start()
    }

    private fun deliver(ime: LatinIME, gif: LocalGif, file: File) {
        val ei = ime.currentInputEditorInfo
        val accepts = ei != null && EditorInfoCompat.getContentMimeTypes(ei).any { ClipDescription.compareMimeTypes(gif.mime, it) }
        if (accepts) {
            val uri = FileProvider.getUriForFile(ime, ime.getString(R.string.clipboard_provider_authority), file)
            ime.commitContentUri(InputContentInfoCompat(uri, ClipDescription("GIF", arrayOf(gif.mime)), null))
        } else {
            KeyboardSwitcher.getInstance().showToast("This app doesn't accept GIFs from keyboards", false)
        }
    }
}
