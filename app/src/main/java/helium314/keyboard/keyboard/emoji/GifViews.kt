// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import java.nio.ByteBuffer
import java.util.concurrent.Executors

private val mainHandler = Handler(Looper.getMainLooper())
private val ioPool = Executors.newFixedThreadPool(4)
private val bytesCache = object : LruCache<String, ByteArray>(14 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ByteArray) = value.size
}

private fun decode(bytes: ByteArray): Drawable? = try {
    if (Build.VERSION.SDK_INT >= 28) {
        android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
    } else {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { android.graphics.drawable.BitmapDrawable(null, it) }
    }
} catch (e: Throwable) {
    Log.w("GifViews", "decode failed", e)
    null
}

/** Horizontally scrolling GIF grid. [rows] = number of rows. */
@SuppressLint("ViewConstructor")
class GifListView(context: Context, private val rows: Int, private val itemHeight: Int) : RecyclerView(context) {
    var onPick: ((GifClient.Gif) -> Unit)? = null
    var onStatus: ((String?) -> Unit)? = null
    private val items = ArrayList<GifClient.Gif>()
    private var token = 0
    private val gap = (3 * resources.displayMetrics.density).toInt()

    init {
        layoutManager = StaggeredGridLayoutManager(rows, StaggeredGridLayoutManager.HORIZONTAL)
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
        setPadding(gap, gap, gap, gap)
        adapter = object : RecyclerView.Adapter<VH>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
                val iv = ImageView(parent.context)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.background = GradientDrawable().apply { cornerRadius = 8 * resources.displayMetrics.density; setColor(0x33888888) }
                iv.clipToOutline = true
                iv.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                return VH(iv)
            }

            override fun onBindViewHolder(holder: VH, position: Int) {
                val g = items[position]
                val h = itemHeight
                val ratio = (g.width.toFloat() / g.height.coerceAtLeast(1)).coerceIn(0.5f, 3f)
                val lp = StaggeredGridLayoutManager.LayoutParams((h.coerceAtLeast(60) * ratio).toInt(), h.coerceAtLeast(60))
                lp.setMargins(gap / 2, gap / 2, gap / 2, gap / 2)
                holder.iv.layoutParams = lp
                holder.iv.setImageDrawable(null)
                holder.iv.tag = g.previewUrl
                holder.iv.setOnClickListener { onPick?.invoke(g) }
                load(g.previewUrl, holder.iv)
            }

            override fun getItemCount() = items.size

            override fun onViewRecycled(holder: VH) {
                if (Build.VERSION.SDK_INT >= 28) (holder.iv.drawable as? AnimatedImageDrawable)?.stop()
                holder.iv.setImageDrawable(null)
            }
        }
    }

    private class VH(val iv: ImageView) : RecyclerView.ViewHolder(iv)

    private fun load(url: String, iv: ImageView) {
        val cached = bytesCache.get(url)
        if (cached != null) { show(cached, url, iv); return }
        ioPool.execute {
            val bytes = try { GifClient.download(url) } catch (e: Exception) { null } ?: return@execute
            bytesCache.put(url, bytes)
            mainHandler.post { show(bytes, url, iv) }
        }
    }

    private fun show(bytes: ByteArray, url: String, iv: ImageView) {
        if (iv.tag != url) return // recycled for another item
        val d = decode(bytes) ?: return
        iv.setImageDrawable(d)
        if (Build.VERSION.SDK_INT >= 28 && d is AnimatedImageDrawable) {
            d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
            d.start()
        }
    }

    /** blank [query] = trending */
    fun load(query: String?) {
        val my = ++token
        val key = GifClient.apiKey(context)
        if (key.isEmpty()) {
            setItems(emptyList())
            onStatus?.invoke("Add your Klipy API key in Settings > Preferences > GIF API key")
            return
        }
        onStatus?.invoke("Loading…")
        ioPool.execute {
            val result = try { GifClient.fetch(key, query) } catch (e: Exception) {
                Log.w("GifViews", "fetch failed", e)
                mainHandler.post { if (my == token) { setItems(emptyList()); onStatus?.invoke("Couldn't load GIFs (${e.message})") } }
                return@execute
            }
            mainHandler.post {
                if (my != token) return@post
                setItems(result)
                onStatus?.invoke(if (result.isEmpty()) "No GIFs found" else null)
            }
        }
    }

    private fun setItems(list: List<GifClient.Gif>) {
        items.clear(); items.addAll(list)
        adapter?.notifyDataSetChanged()
        scrollToPosition(0)
    }
}

/** The GIF tab of the emoji panel: category chips and a two row GIF grid. */
@SuppressLint("ViewConstructor")
class GifPanelView(context: Context, panelHeight: Int, private val onPick: (GifClient.Gif) -> Unit) : LinearLayout(context) {
    private val list: GifListView
    private val status = TextView(context)
    private val chipRow = LinearLayout(context)
    private val colors = Settings.getValues().mColors
    private var loadedOnce = false
    private val categories = listOf("Trending", "Reactions", "Happy", "Sad", "Love", "Funny", "Wow", "Yes", "No", "Thanks", "Bye", "OMG", "Cute")

    init {
        orientation = VERTICAL
        val d = resources.displayMetrics.density
        val chipsH = (40 * d).toInt()
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, panelHeight)
        val scroll = HorizontalScrollView(context)
        scroll.isHorizontalScrollBarEnabled = false
        chipRow.orientation = HORIZONTAL
        chipRow.gravity = Gravity.CENTER_VERTICAL
        scroll.addView(chipRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, chipsH))
        for (c in categories) chipRow.addView(chip(c))

        val itemH = ((panelHeight - chipsH - 12 * d) / 2).toInt()
        list = GifListView(context, 2, itemH)
        list.onPick = { onPick(it) }
        val frame = FrameLayout(context)
        frame.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        status.gravity = Gravity.CENTER
        status.textSize = 14f
        status.setPadding((24 * d).toInt(), 0, (24 * d).toInt(), 0)
        status.setTextColor(colors.get(ColorType.EMOJI_CATEGORY))
        status.visibility = GONE
        frame.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(frame, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        list.onStatus = { msg -> status.text = msg; status.visibility = if (msg == null) GONE else VISIBLE }
    }

    private fun chip(label: String): TextView {
        val d = resources.displayMetrics.density
        val t = TextView(context)
        t.text = label
        t.textSize = 13f
        t.typeface = Typeface.DEFAULT_BOLD
        t.setTextColor(colors.get(ColorType.EMOJI_SEARCH_TEXT))
        t.setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
        t.background = GradientDrawable().apply { cornerRadius = 40 * d; setColor(this@GifPanelView.colors.get(ColorType.EMOJI_SEARCH_BACKGROUND)) }
        val lp = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0)
        t.layoutParams = lp
        t.setOnClickListener { list.load(if (label == "Trending") null else label) }
        return t
    }

    fun ensureLoaded() {
        if (!loadedOnce) { loadedOnce = true; list.load(null) }
    }

    fun reload() { list.load(null) }
}

/** Single row of GIF results shown above the keyboard while searching GIFs. */
@SuppressLint("ViewConstructor")
class GifResultsRow(context: Context, rowHeight: Int, onPick: (GifClient.Gif) -> Unit) : FrameLayout(context) {
    private val list = GifListView(context, 1, rowHeight - (12 * context.resources.displayMetrics.density).toInt())
    private val status = TextView(context)
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    init {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
        list.onPick = onPick
        addView(list, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        status.gravity = Gravity.CENTER
        status.textSize = 14f
        status.setTextColor(Settings.getValues().mColors.get(ColorType.EMOJI_CATEGORY))
        status.visibility = GONE
        addView(status, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        list.onStatus = { msg -> status.text = msg; status.visibility = if (msg == null) GONE else VISIBLE }
        setBackgroundColor(Color.TRANSPARENT)
    }

    /** debounced */
    fun search(query: String) {
        pending?.let { handler.removeCallbacks(it) }
        val r = Runnable { list.load(query) }
        pending = r
        handler.postDelayed(r, if (query.isEmpty()) 0 else 400)
    }

    fun searchNow(query: String) {
        pending?.let { handler.removeCallbacks(it) }
        list.load(query)
    }
}

/** Gboard style search bar: back arrow, text field (fed by the keyboard), clear button. */
@SuppressLint("ViewConstructor")
class PanelSearchBar(context: Context, private val onBack: () -> Unit, private val onClear: () -> Unit) : LinearLayout(context) {
    private val text = TextView(context)
    private val colors = Settings.getValues().mColors

    init {
        val d = resources.displayMetrics.density
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (46 * d).toInt())
        colors.setBackground(this, ColorType.STRIP_BACKGROUND)
        setPadding((6 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt())

        val back = ImageView(context)
        back.setImageResource(helium314.keyboard.latin.R.drawable.ic_arrow_back)
        colors.setColor(back, ColorType.EMOJI_CATEGORY_SELECTED)
        back.scaleType = ImageView.ScaleType.CENTER
        back.setOnClickListener { onBack() }
        addView(back, LayoutParams((44 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))

        val field = LinearLayout(context)
        field.orientation = HORIZONTAL
        field.gravity = Gravity.CENTER_VERTICAL
        field.setPadding((14 * d).toInt(), 0, (6 * d).toInt(), 0)
        field.background = GradientDrawable().apply { cornerRadius = 40 * d; setColor(this@PanelSearchBar.colors.get(ColorType.EMOJI_SEARCH_BACKGROUND)) }

        val icon = ImageView(context)
        icon.setImageResource(helium314.keyboard.latin.R.drawable.sym_keyboard_search_lxx)
        colors.setColor(icon, ColorType.EMOJI_CATEGORY)
        field.addView(icon, LayoutParams((20 * d).toInt(), (20 * d).toInt()))

        text.textSize = 16f
        text.maxLines = 1
        text.ellipsize = android.text.TextUtils.TruncateAt.START
        text.setPadding((10 * d).toInt(), 0, 0, 0)
        field.addView(text, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val clear = ImageView(context)
        clear.setImageResource(helium314.keyboard.latin.R.drawable.ic_close)
        colors.setColor(clear, ColorType.EMOJI_CATEGORY)
        clear.scaleType = ImageView.ScaleType.CENTER
        clear.setOnClickListener { onClear() }
        field.addView(clear, LayoutParams((36 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))

        addView(field, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    }

    private var hint = "Search"
    fun setHint(h: String) { hint = h }

    fun setQuery(q: String) {
        if (q.isEmpty()) {
            text.setTextColor(colors.get(ColorType.EMOJI_CATEGORY))
            text.text = hint
        } else {
            text.setTextColor(colors.get(ColorType.EMOJI_SEARCH_TEXT))
            text.text = q + "|"
        }
    }
}

internal fun transparentDrawable(): Drawable = ColorDrawable(Color.TRANSPARENT)
