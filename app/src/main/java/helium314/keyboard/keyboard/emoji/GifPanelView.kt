// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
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
import java.util.concurrent.Executors

private val gifMain = Handler(Looper.getMainLooper())
private val gifPool = Executors.newFixedThreadPool(3)

/** GIF tab of the emoji panel: one tab per user folder (named like the folder unless renamed) and a grid of its GIFs. */
@SuppressLint("ViewConstructor")
class GifPanelView(context: Context, panelHeight: Int, private val onPick: (LocalGif) -> Unit) : LinearLayout(context) {
    private val keyColors = Settings.getValues().mColors
    private val tabRow = LinearLayout(context)
    private val list = RecyclerView(context)
    private val status = TextView(context)
    private val items = ArrayList<LocalGif>()
    private var folders: List<GifFolders.Folder> = emptyList()
    private var selected = 0
    private var token = 0
    private val tabsHeight = (40 * resources.displayMetrics.density).toInt()
    private val itemHeight: Int

    init {
        orientation = VERTICAL
        val d = resources.displayMetrics.density
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, panelHeight)
        val scroll = HorizontalScrollView(context)
        scroll.isHorizontalScrollBarEnabled = false
        tabRow.orientation = HORIZONTAL
        tabRow.gravity = Gravity.CENTER_VERTICAL
        scroll.addView(tabRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tabsHeight))

        itemHeight = ((panelHeight - tabsHeight - 12 * d) / 2).toInt().coerceAtLeast(60)
        list.layoutManager = StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.HORIZONTAL)
        list.overScrollMode = OVER_SCROLL_NEVER
        list.adapter = object : RecyclerView.Adapter<Holder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
                val iv = ImageView(parent.context)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.background = GradientDrawable().apply { cornerRadius = 8 * d; setColor(0x33888888) }
                iv.clipToOutline = true
                iv.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                val lp = StaggeredGridLayoutManager.LayoutParams((itemHeight * 1.3f).toInt(), itemHeight)
                lp.setMargins((2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt())
                iv.layoutParams = lp
                return Holder(iv)
            }

            override fun onBindViewHolder(holder: Holder, position: Int) {
                val g = items[position]
                holder.iv.setImageDrawable(null)
                holder.iv.tag = g.uri
                holder.iv.setOnClickListener { onPick(g) }
                loadThumb(g, holder.iv)
            }

            override fun getItemCount() = items.size

            override fun onViewRecycled(holder: Holder) {
                if (Build.VERSION.SDK_INT >= 28) (holder.iv.drawable as? AnimatedImageDrawable)?.stop()
                holder.iv.setImageDrawable(null)
            }
        }
        val frame = FrameLayout(context)
        frame.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        status.gravity = Gravity.CENTER
        status.textSize = 14f
        status.setPadding((24 * d).toInt(), 0, (24 * d).toInt(), 0)
        status.setTextColor(keyColors.get(ColorType.EMOJI_CATEGORY))
        status.visibility = GONE
        frame.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(frame, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private class Holder(val iv: ImageView) : RecyclerView.ViewHolder(iv)

    private fun loadThumb(g: LocalGif, iv: ImageView) {
        val w = (itemHeight * 1.3f).toInt()
        gifPool.execute {
            val drawable = try {
                if (Build.VERSION.SDK_INT >= 28) {
                    android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(context.contentResolver, g.uri)) { decoder, info, _ ->
                        val scale = (itemHeight.toFloat() / info.size.height).coerceAtMost(1f)
                        decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                    }
                } else {
                    context.contentResolver.openInputStream(g.uri)?.use {
                        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                        BitmapFactory.decodeStream(it, null, opts)?.let { bmp -> android.graphics.drawable.BitmapDrawable(null, bmp) }
                    }
                }
            } catch (e: Throwable) {
                Log.w("GifPanelView", "thumbnail failed for ${g.name}", e)
                null
            } ?: return@execute
            gifMain.post {
                if (iv.tag != g.uri) return@post // view was recycled
                iv.setImageDrawable(drawable)
                if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) {
                    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    drawable.start()
                }
            }
        }
    }

    private fun tab(label: String, isSelected: Boolean, onClick: () -> Unit): TextView {
        val d = resources.displayMetrics.density
        val t = TextView(context)
        t.text = label
        t.textSize = 13f
        t.maxLines = 1
        t.typeface = Typeface.DEFAULT_BOLD
        t.setTextColor(keyColors.get(if (isSelected) ColorType.EMOJI_CATEGORY_SELECTED else ColorType.EMOJI_SEARCH_TEXT))
        t.setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
        val bg = keyColors.get(if (isSelected) ColorType.EMOJI_SEARCH_BACKGROUND else ColorType.STRIP_BACKGROUND)
        t.background = GradientDrawable().apply { cornerRadius = 40 * d; setColor(bg) }
        val lp = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0)
        t.layoutParams = lp
        t.setOnClickListener { onClick() }
        return t
    }

    /** (Re)reads folders and shows the selected one. Call whenever the panel is shown. */
    fun refresh() {
        folders = GifFolders.list(context)
        if (selected >= folders.size) selected = 0
        tabRow.removeAllViews()
        folders.forEachIndexed { i, f -> tabRow.addView(tab(f.name, i == selected) { selected = i; refresh() }) }
        if (folders.isEmpty()) {
            setItems(emptyList())
            showStatus("No GIF folders yet.\nTap here, then Settings > Preferences > GIF folders to add some.") {
                context.startActivity(Intent(context, helium314.keyboard.settings.SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        val my = ++token
        val folder = folders[selected]
        showStatus("Loading…", null)
        gifPool.execute {
            val gifs = GifFolders.listGifs(context, folder)
            gifMain.post {
                if (my != token) return@post
                setItems(gifs)
                if (gifs.isEmpty()) showStatus("No GIFs in this folder", null) else status.visibility = GONE
            }
        }
    }

    private fun showStatus(msg: String, onTap: (() -> Unit)?) {
        status.text = msg
        status.visibility = VISIBLE
        if (onTap == null) status.setOnClickListener(null) else status.setOnClickListener { onTap() }
        status.isClickable = onTap != null
    }

    private fun setItems(gifs: List<LocalGif>) {
        items.clear(); items.addAll(gifs)
        list.adapter?.notifyDataSetChanged()
        list.scrollToPosition(0)
    }
}
