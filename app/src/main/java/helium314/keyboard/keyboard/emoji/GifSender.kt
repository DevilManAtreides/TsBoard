// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.ClipDescription
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.utils.Log
import java.io.File

object GifSender {
    fun send(ime: LatinIME, gif: GifClient.Gif) {
        Thread {
            try {
                val bytes = GifClient.download(gif.sendUrl) ?: return@Thread
                val dir = ClipboardDao.clipFilesDir
                dir.mkdirs()
                val file = File(dir, "tsb_gif_${gif.id.hashCode().toUInt()}.gif")
                file.writeBytes(bytes)
                Handler(Looper.getMainLooper()).post { deliver(ime, gif, file) }
            } catch (e: Exception) {
                Log.w("GifSender", "sending gif failed", e)
                Handler(Looper.getMainLooper()).post { KeyboardSwitcher.getInstance().showToast("Couldn't load that GIF", false) }
            }
        }.start()
    }

    private fun deliver(ime: LatinIME, gif: GifClient.Gif, file: File) {
        val ei = ime.currentInputEditorInfo
        val accepts = ei != null && EditorInfoCompat.getContentMimeTypes(ei).any { ClipDescription.compareMimeTypes("image/gif", it) }
        if (accepts) {
            val uri = FileProvider.getUriForFile(ime, ime.getString(R.string.clipboard_provider_authority), file)
            ime.commitContentUri(InputContentInfoCompat(uri, ClipDescription("GIF", arrayOf("image/gif")), null))
        } else {
            ime.commitPlainText(gif.sendUrl)
            KeyboardSwitcher.getInstance().showToast("This app doesn't take GIFs from keyboards, sent the link", false)
        }
    }
}
