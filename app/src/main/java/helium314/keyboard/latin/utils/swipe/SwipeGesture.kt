// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils.swipe

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.android.inputmethod.latin.BinaryDictionary
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryFactory
import helium314.keyboard.latin.dictionary.DictionaryInfoUtils
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import org.futo.ml.inference.SwipeDecoder
import org.futo.ml.inference.SwipeTrie
import java.io.File
import java.util.Locale

/**
 * Swipe typing with the FUTO Swipe models (https://swipe.futo.tech, library GPL-3.0-or-later).
 * Needs the native library (built by the "Build swipe native library" workflow), and the encoder model
 * (model.pte + metadata.json) imported by the user. The words come from the keyboard's own main dictionary.
 * If anything is missing or fails, the result is null and swiping works as before.
 */
object SwipeGesture {
    private const val TAG = "SwipeGesture"
    const val MODEL_FILE = "model.pte"
    const val META_FILE = "metadata.json"
    private const val MAX_WORDS = 60000
    private const val TOP_K = 5

    private val lock = Any()
    @Volatile private var appContext: Context? = null
    @Volatile private var decoder: SwipeDecoder? = null
    @Volatile private var loading = false
    @Volatile var error: String? = null
        private set
    @Volatile private var libraryOk: Boolean? = null
    @Volatile private var flagSetByUs = false

    // what the decoder is currently set up for
    @Volatile private var activeKey: String? = null
    @Volatile private var buildingKey: String? = null
    private var trieHandle = 0L
    // layout / language to set up as soon as the model is loaded (see warmUp)
    @Volatile private var pendingKeyboard: Keyboard? = null
    @Volatile private var pendingLocale: Locale? = null
    // alphabetic form (e.g. "dont") -> word to show (e.g. "don't")
    @Volatile private var surfaces: Map<String, String> = emptyMap()

    /** true if gesture typing is only possible through this decoder, i.e. there is no gesture library */
    val replacesNativeDecoder: Boolean get() = flagSetByUs

    fun dir(context: Context) = File(context.filesDir, "swipe")

    private fun hasImportedFiles(context: Context): Boolean {
        val d = dir(context)
        return File(d, MODEL_FILE).isFile && File(d, META_FILE).isFile
    }

    /** the model can also be bundled in the app: assets/swipe/model.pte and assets/swipe/metadata.json */
    private fun hasBundledFiles(context: Context): Boolean = try {
        val names = context.assets.list("swipe").orEmpty()
        MODEL_FILE in names && META_FILE in names
    } catch (_: Exception) { false }

    fun isInstalled(context: Context) = hasImportedFiles(context) || hasBundledFiles(context)

    /** copies the bundled model to the app folder, unless the user imported one. Not for the UI thread. */
    private fun ensureFiles(context: Context): Boolean {
        if (hasImportedFiles(context)) return true
        if (!hasBundledFiles(context)) return false
        val d = dir(context).apply { mkdirs() }
        return try {
            for (name in listOf(MODEL_FILE, META_FILE)) {
                val tmp = File(d, "$name.tmp")
                context.assets.open("swipe/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                File(d, name).delete()
                tmp.renameTo(File(d, name))
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not copy bundled swipe model", e)
            false
        }
    }

    fun isEnabled(context: Context) =
        Build.VERSION.SDK_INT >= 24 && context.prefs().getBoolean(Settings.PREF_SWIPE_NEURAL, Defaults.PREF_SWIPE_NEURAL)

    private fun libraryAvailable(): Boolean {
        libraryOk?.let { return it }
        val ok = try {
            System.loadLibrary("swipe_jni")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "swipe native library not available", t)
            false
        }
        libraryOk = ok
        return ok
    }

    fun isUsable(context: Context) = isEnabled(context) && isInstalled(context) && libraryAvailable()

    /** Makes the keyboard offer gesture typing when this decoder is usable. Called when settings values are created. */
    fun syncGestureFlag(context: Context) {
        val usable = isUsable(context)
        if (usable && !JniUtils.sHaveGestureLib) {
            JniUtils.sHaveGestureLib = true
            flagSetByUs = true
        } else if (!usable && flagSetByUs) {
            JniUtils.sHaveGestureLib = false
            flagSetByUs = false
        }
    }

    fun statusText(context: Context): String {
        if (Build.VERSION.SDK_INT < 24) return "Needs Android 7 or newer"
        if (!libraryAvailable()) return "Native library missing: run the \"Build swipe native library\" job, then update the app"
        if (!isInstalled(context)) return "No model installed"
        val bundled = if (hasImportedFiles(context)) "" else ", bundled"
        return when {
            error != null -> "Could not load: $error"
            decoder != null -> "Model ready$bundled"
            loading -> "Loading model…"
            else -> "Model installed$bundled, loads when swiping"
        }
    }

    /** copies model.pte (any .pte file) and metadata.json into the app. Returns a message for the user. */
    fun import(context: Context, uris: List<Uri>): String {
        val d = dir(context).apply { mkdirs() }
        for (uri in uris) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: continue
            val target = when {
                name.endsWith(".pte") -> MODEL_FILE
                name.endsWith("metadata.json") -> META_FILE
                else -> continue
            }
            val tmp = File(d, "$target.tmp")
            try {
                context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: continue
                File(d, target).delete()
                tmp.renameTo(File(d, target))
            } catch (e: Exception) {
                tmp.delete()
                return "Copy failed: ${e.message}"
            }
        }
        release()
        return if (isInstalled(context)) "Model installed"
        else "Choose both the .pte model file and metadata.json"
    }

    fun remove(context: Context) {
        release()
        dir(context).deleteRecursively()
    }

    private fun release() {
        synchronized(lock) {
            try { decoder?.close() } catch (_: Throwable) { }
            decoder = null
            SwipeTrie.runCatching { free(trieHandle) }
            trieHandle = 0
            activeKey = null
            buildingKey = null
            error = null
        }
    }

    /** loads the model in the background, if wanted and not yet done */
    fun prepare(context: Context) {
        appContext = context.applicationContext
        if (decoder != null || loading || error != null) return
        if (!isUsable(context)) return
        loading = true
        val model = File(dir(context), MODEL_FILE).absolutePath
        Thread {
            try {
                check(ensureFiles(context)) { "model files missing" }
                val d = SwipeDecoder(model, null, 2, 100, TOP_K, true, "f", null, null, null)
                synchronized(lock) { decoder = d }
                val kb = pendingKeyboard
                val loc = pendingLocale
                pendingKeyboard = null
                pendingLocale = null
                if (kb != null && loc != null) startBuild(context, kb, loc)
            } catch (t: Throwable) {
                Log.w(TAG, "could not load swipe model", t)
                error = t.message ?: t.javaClass.simpleName
            } finally {
                loading = false
            }
        }.start()
    }

    // ---------- layout ----------

    private class Layout(val letters: String, val cx: FloatArray, val cy: FloatArray,
                         val left: Float, val top: Float, val width: Float, val height: Float)

    /** the letter keys of the keyboard, positions relative to the area of all letter keys */
    private fun layoutOf(keyboard: Keyboard): Layout? {
        val rects = HashMap<Int, IntArray>()
        for (key in keyboard.sortedKeys) {
            val code = key.code
            if (code <= 0 || !Character.isLetter(code)) continue
            val lower = Character.toLowerCase(code)
            if (rects.containsKey(lower)) continue
            val r = key.hitBox
            rects[lower] = intArrayOf(r.left, r.top, r.right, r.bottom)
        }
        if (rects.size < 20 || rects.size > 48) return null
        var minL = Int.MAX_VALUE; var minT = Int.MAX_VALUE; var maxR = Int.MIN_VALUE; var maxB = Int.MIN_VALUE
        for (r in rects.values) {
            minL = minOf(minL, r[0]); minT = minOf(minT, r[1]); maxR = maxOf(maxR, r[2]); maxB = maxOf(maxB, r[3])
        }
        val w = (maxR - minL).toFloat()
        val h = (maxB - minT).toFloat()
        if (w <= 0 || h <= 0) return null
        val codes = rects.keys.sorted()
        val letters = buildString { codes.forEach { appendCodePoint(it) } }
        val cx = FloatArray(codes.size) { ((rects[codes[it]]!![0] + rects[codes[it]]!![2]) / 2f - minL) / w }
        val cy = FloatArray(codes.size) { ((rects[codes[it]]!![1] + rects[codes[it]]!![3]) / 2f - minT) / h }
        return Layout(letters, cx, cy, minL.toFloat(), minT.toFloat(), w, h)
    }

    // ---------- dictionary ----------

    private class Words(val alphas: Array<String>, val freqs: FloatArray, val surfaces: Map<String, String>)

    private fun mainDictFiles(context: Context, locale: Locale): List<File> {
        val (cached, assets) = DictionaryFactory.getAvailableDictsForLocale(locale, context, false)
        val files = cached.filter { it.name.startsWith(DictionaryInfoUtils.DEFAULT_MAIN_DICT) }.toMutableList()
        if (files.isEmpty()) {
            assets.filter { it.startsWith(DictionaryInfoUtils.MAIN_DICT_PREFIX) }.forEach { name ->
                DictionaryInfoUtils.extractAssetsDictionary(name, locale, context)?.let { files.add(it) }
            }
        }
        return files
    }

    private fun loadWords(context: Context, locale: Locale, letters: String): Words {
        val allowed = HashSet<Int>()
        var li = 0
        while (li < letters.length) { val cp = letters.codePointAt(li); allowed.add(cp); li += Character.charCount(cp) }
        val blockOffensive = Settings.getValues().mBlockPotentiallyOffensive
        // alpha form -> (best surface, best probability)
        val bestSurface = HashMap<String, String>()
        val bestProb = HashMap<String, Int>()
        for (file in mainDictFiles(context, locale)) {
            val dict = BinaryDictionary(file.absolutePath, 0, file.length(), false, locale, Dictionary.TYPE_MAIN, false)
            try {
                var token = 0
                do {
                    val result = dict.getNextWordProperty(token)
                    val prop = result.mWordProperty
                    token = result.mNextToken
                    if (prop == null) break
                    val word = prop.mWord
                    if (prop.mIsNotAWord || (blockOffensive && prop.mIsPossiblyOffensive)) continue
                    val prob = prop.probability
                    if (prob < 1 || word.isEmpty() || word.length > 24) continue
                    val lower = word.lowercase(locale)
                    val alpha = lower.filter { it != '\'' && it != '’' && it != '-' }
                    if (alpha.isEmpty() || !allLetters(alpha, allowed)) continue
                    val old = bestProb[alpha]
                    if (old == null || prob > old) {
                        bestProb[alpha] = prob
                        bestSurface[alpha] = word
                    }
                } while (token != 0)
            } finally {
                dict.close()
            }
        }
        val top = bestProb.entries.sortedByDescending { it.value }.take(MAX_WORDS)
        return Words(
            Array(top.size) { top[it].key },
            FloatArray(top.size) { top[it].value.toFloat().coerceAtLeast(1f) },
            top.associate { it.key to bestSurface.getValue(it.key) }
        )
    }

    private fun allLetters(s: String, allowed: Set<Int>): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (cp !in allowed) return false
            i += Character.charCount(cp)
        }
        return true
    }

    private fun buildMode(context: Context, layout: Layout, locale: Locale, key: String) {
        Thread {
            try {
                val words = loadWords(context, locale, layout.letters)
                val trie = SwipeTrie.create(layout.letters, words.alphas, words.freqs)
                check(trie != 0L) { "could not create word list" }
                synchronized(lock) {
                    val d = decoder ?: run { SwipeTrie.free(trie); return@synchronized }
                    check(d.setMode(layout.letters, layout.cx, layout.cy, longArrayOf(trie), null, null, null)) {
                        "could not set layout"
                    }
                    val old = trieHandle
                    trieHandle = trie
                    surfaces = words.surfaces
                    activeKey = key
                    SwipeTrie.free(old)
                }
                Log.i(TAG, "swipe ready: ${words.alphas.size} words, layout ${layout.letters}")
            } catch (t: Throwable) {
                Log.w(TAG, "could not set up swipe layout", t)
                error = t.message ?: t.javaClass.simpleName
            } finally {
                buildingKey = null
            }
        }.start()
    }

    private fun startBuild(context: Context, keyboard: Keyboard, locale: Locale) {
        val layout = layoutOf(keyboard) ?: return
        val key = layout.letters + "|" + locale
        if (key == activeKey || buildingKey != null || error != null) return
        buildingKey = key
        buildMode(context, layout, locale, key)
    }

    /**
     * Sets everything up in the background, before the first swipe: loads the model and builds the word list for the
     * current layout and language. Without this the first swipes after the keyboard is installed or the layout changes
     * are ignored while this happens. Safe to call often and from any thread.
     */
    fun warmUp(keyboard: Keyboard?, locale: Locale?) {
        val context = appContext ?: return
        if (keyboard == null || locale == null || !isUsable(context)) return
        if (decoder == null) {
            pendingKeyboard = keyboard
            pendingLocale = locale
            prepare(context)
            return
        }
        startBuild(context, keyboard, locale)
    }

    // ---------- recognition ----------

    /** suggestions for a swipe, or null if this decoder can't be used (yet) and the normal path should be used */
    fun suggest(keyboard: Keyboard, locale: Locale, pointers: InputPointers): List<SuggestedWordInfo>? {
        val context = appContext ?: return null
        if (!isUsable(context)) return null
        val d = decoder
        if (d == null) { prepare(context); return null }
        val layout = layoutOf(keyboard) ?: return null
        val key = layout.letters + "|" + locale
        if (key != activeKey) {
            if (buildingKey == null && error == null) {
                buildingKey = key
                buildMode(context, layout, locale, key)
            }
            return null
        }
        val size = pointers.pointerSize
        if (size < 2) return null
        val ids = pointers.pointerIds
        val xs = pointers.xCoordinates
        val ys = pointers.yCoordinates
        val ts = pointers.times
        val firstId = ids[0]
        val xl = ArrayList<Float>(size); val yl = ArrayList<Float>(size); val tl = ArrayList<Float>(size)
        val t0 = ts[0]
        for (i in 0 until size) {
            if (ids[i] != firstId) continue
            xl.add((xs[i] - layout.left) / layout.width)
            yl.add((ys[i] - layout.top) / layout.height)
            tl.add((ts[i] - t0).toFloat())
        }
        if (xl.size < 2) return null
        val results = try {
            synchronized(lock) {
                if (activeKey != key) return null
                d.recognize(xl.toFloatArray(), yl.toFloatArray(), tl.toFloatArray(), TOP_K, 100)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "swipe recognition failed", t)
            return null
        }
        if (results.isEmpty()) return null
        val shown = surfaces
        val seen = HashSet<String>()
        val infos = ArrayList<SuggestedWordInfo>()
        for (r in results) {
            val word = shown[r.word] ?: r.word
            if (!seen.add(word)) continue
            infos.add(SuggestedWordInfo(word, "", SuggestedWordInfo.MAX_SCORE - infos.size,
                SuggestedWordInfo.KIND_CORRECTION, Dictionary.DICTIONARY_USER_TYPED,
                SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE))
        }
        return infos
    }
}
