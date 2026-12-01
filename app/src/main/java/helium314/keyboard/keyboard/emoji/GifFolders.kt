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

    /** Custom tab names, keyed by the folder's document uri. */
    private fun customNames(context: Context): Map<String, String> {
        val raw = context.prefs().getString(Settings.PREF_GIF_TAB_NAMES, "") ?: ""
        if (raw.isEmpty()) return emptyMap()
        return runCatching { Json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    /** Renames a tab. A blank name goes back to the folder's own name. */
    fun renameTab(context: Context, tabId: String, newName: String) {
        val names = customNames(context).toMutableMap()
        if (newName.isBlank()) names.remove(tabId) else names[tabId] = newName.trim()
        context.prefs().edit { putString(Settings.PREF_GIF_TAB_NAMES, Json.encodeToString(names)) }
    }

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

    /** A folder (somewhere below a chosen root) that directly contains GIFs. */
    class Tab(val id: String, val name: String, val defaultName: String, val gifs: List<LocalGif>)

    @Volatile
    var cachedTabs: List<Tab>? = null

    private const val MAX_DEPTH = 8
    private const val MAX_FOLDERS = 500

    /** Scans every chosen folder and all its subfolders. Each folder that directly holds GIFs becomes a tab. Blocking. */
    fun discoverTabs(context: Context): List<Tab> {
        val names = customNames(context)
        val tabs = ArrayList<Tab>()
        for (root in list(context)) {
            val tree = Uri.parse(root.uri)
            val queue = ArrayDeque<Triple<String, String, Int>>() // document id, name, depth
            queue.add(Triple(DocumentsContract.getTreeDocumentId(tree), root.name, 0))
            var visited = 0
            while (queue.isNotEmpty() && visited < MAX_FOLDERS) {
                val (docId, folderName, depth) = queue.removeFirst()
                visited++
                val gifs = ArrayList<LocalGif>()
                try {
                    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
                    val cols = arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED
                    )
                    context.contentResolver.query(children, cols, null, null, null)?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getString(0) ?: continue
                            val name = c.getString(1) ?: ""
                            val mime = c.getString(2) ?: continue
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                if (depth < MAX_DEPTH) queue.add(Triple(id, name, depth + 1))
                                continue
                            }
                            val isGif = mime == "image/gif" || (mime == "image/webp" && name.endsWith(".webp", true)) || name.endsWith(".gif", true)
                            if (!isGif) continue
                            gifs.add(LocalGif(
                                DocumentsContract.buildDocumentUriUsingTree(tree, id), name,
                                if (mime == "image/webp") mime else "image/gif", c.getLong(3)
                            ))
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "listing $folderName failed", e)
                }
                if (gifs.isEmpty()) continue
                val tabId = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString()
                tabs.add(Tab(tabId, names[tabId] ?: folderName, folderName, gifs.sortedByDescending { it.modified }))
            }
        }
        cachedTabs = tabs
        return tabs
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
        val uri = FileProvider.getUriForFile(ime, ime.getString(R.string.clipboard_provider_authority), file)
        val types = if (ei != null) EditorInfoCompat.getContentMimeTypes(ei).toList() else emptyList()
        val accepts = types.any { ClipDescription.compareMimeTypes(gif.mime, it) }
        Log.i(TAG, "sending ${gif.name} (${file.length()} bytes) to ${ei?.packageName}, accepted types: $types, accepted=$accepts")
        if (accepts) {
            // some apps read the file after the temporary keyboard grant is gone, so grant the target app access explicitly
            runCatching { ime.grantUriPermission(ei!!.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            ime.commitContentUri(InputContentInfoCompat(uri, ClipDescription("GIF", arrayOf(gif.mime)), null))
        } else {
            // the app doesn't take GIFs from keyboards: copy it so it can be pasted
            val cm = ime.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            runCatching { cm?.setPrimaryClip(android.content.ClipData.newUri(ime.contentResolver, "GIF", uri)) }
            KeyboardSwitcher.getInstance().showToast("This app doesn't accept GIFs from keyboards. Copied it, long-press the text box and paste", false)
        }
    }
}
