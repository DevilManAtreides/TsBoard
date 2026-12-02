// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.annotation.SuppressLint
import android.content.Context
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import java.util.concurrent.Executors

private val gifMain = Handler(Looper.getMainLooper())
private val gifPool = Executors.newFixedThreadPool(3)

/**
 * GIF tab of the emoji panel. One tab per folder (below the chosen folders) that contains GIFs, named like the folder
 * unless renamed. Shows 3 columns in a single row; swiping up (or the arrow) expands to 4 rows that scroll vertically.
 */
@SuppressLint("ViewConstructor")
class GifPanelView(context: Context, private val basePanelHeight: Int, private val onPick: (LocalGif) -> Unit) : LinearLayout(context) {
    private val keyColors = Settings.getValues().mColors
    private val tabRow = LinearLayout(context)
    private val scroll = HorizontalScrollView(context)
    private val toggle = TextView(context)
    private val pager = ViewPager2(context)
    private val pageLists = HashSet<RecyclerView>() // the grids of all pages, one page per tab
    private val status = TextView(context)
    private var tabs: List<GifFolders.Tab> = emptyList()
    private var selected = 0
    private var token = 0
    private var expanded = false
    private var progress = 0f // 0 = collapsed, 1 = expanded, animated in between
    private var layoutExpanded = false // the keyboard window has its expanded size (set once per expand, so the app behind resizes only once)
    private var animator: ValueAnimator? = null
    private val density = resources.displayMetrics.density
    private val tabsHeight = (40 * density).toInt()
    private val collapsedItemHeight = (basePanelHeight - tabsHeight).coerceAtLeast((90 * density).toInt())
    private val expandedItemHeight = minOf(collapsedItemHeight, (resources.displayMetrics.widthPixels / 3 * 0.75f).toInt())
    private val expandedPanelHeight = tabsHeight + EXPANDED_ROWS * expandedItemHeight
    private val itemHeight get() = (collapsedItemHeight + (expandedItemHeight - collapsedItemHeight) * progress).toInt()
    private val currentHeight get() = (basePanelHeight + (expandedPanelHeight - basePanelHeight) * progress).toInt()

    /** how much taller than the normal emoji panel this view currently is */
    val extraHeight: Int get() = if (layoutExpanded) expandedPanelHeight - basePanelHeight else 0

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, basePanelHeight)

        val header = LinearLayout(context)
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        // scroll is a member (tab scrolling)
        scroll.isHorizontalScrollBarEnabled = false
        tabRow.orientation = HORIZONTAL
        tabRow.gravity = Gravity.CENTER_VERTICAL
        scroll.addView(tabRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        header.addView(scroll, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        toggle.gravity = Gravity.CENTER
        toggle.textSize = 20f
        toggle.setTextColor(keyColors.get(ColorType.EMOJI_CATEGORY_SELECTED))
        toggle.setOnClickListener { setExpanded(!expanded) }
        header.addView(toggle, LayoutParams((44 * density).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        addView(header, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tabsHeight))
        updateToggle()

        pager.adapter = PageAdapter()
        pager.offscreenPageLimit = 1 // neighbours are ready while swiping, like in Gboard
        (pager.getChildAt(0) as? RecyclerView)?.overScrollMode = OVER_SCROLL_NEVER
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (position == selected) return
                selected = position
                rebuildChips()
            }
        })
        val frame = FrameLayout(context)
        frame.addView(pager, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        status.gravity = Gravity.CENTER
        status.textSize = 14f
        status.setPadding((24 * density).toInt(), 0, (24 * density).toInt(), 0)
        status.setTextColor(keyColors.get(ColorType.EMOJI_CATEGORY))
        status.visibility = GONE
        frame.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(frame, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private class Holder(val iv: ImageView) : RecyclerView.ViewHolder(iv)
    private class PageHolder(val rv: RecyclerView) : RecyclerView.ViewHolder(rv)

    /** one page (grid of GIFs) per tab, the pager moves them with the finger and settles with the usual page animation */
    private inner class PageAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val rv = RecyclerView(parent.context)
            rv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            rv.layoutManager = object : GridLayoutManager(context, COLUMNS) {
                override fun canScrollVertically() = expanded
            }
            rv.overScrollMode = android.view.View.OVER_SCROLL_NEVER
            rv.addOnItemTouchListener(SwipeListener())
            rv.adapter = GifAdapter()
            pageLists.add(rv)
            return PageHolder(rv)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            (holder.rv.adapter as GifAdapter).set(tabs.getOrNull(position)?.gifs ?: emptyList())
            holder.rv.scrollToPosition(0)
        }

        override fun getItemCount() = tabs.size
    }

    private inner class GifAdapter : RecyclerView.Adapter<Holder>() {
        private var items: List<LocalGif> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun set(gifs: List<LocalGif>) { items = gifs; notifyDataSetChanged() }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val iv = ImageView(parent.context)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.background = GradientDrawable().apply { cornerRadius = 8 * density; setColor(0x33888888) }
            iv.clipToOutline = true
            iv.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            return Holder(iv)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val g = items[position]
            val lp = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, itemHeight)
            lp.setMargins((2 * density).toInt(), (2 * density).toInt(), (2 * density).toInt(), (2 * density).toInt())
            holder.iv.layoutParams = lp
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

    private fun updateToggle() { toggle.text = if (expanded) "\u25BE" else "\u25B4" }

    /**
     * Expands (4 rows, scrolls) or collapses (1 row). Animated unless [animate] is false.
     * The keyboard window is resized only once (at the start of an expand, at the end of a collapse), because resizing
     * it on every frame makes the app behind (WhatsApp, Snapchat, ...) relayout choppily. In between, the keyboard
     * content is slid and clipped inside the already resized window.
     */
    @JvmOverloads
    fun setExpanded(value: Boolean, animate: Boolean = true) {
        if (expanded == value && animator?.isRunning != true) return
        expanded = value
        updateToggle()
        animator?.cancel()
        if (!value) pageLists.forEach { it.scrollToPosition(0) }
        if (!animate || !isAttachedToWindow) {
            pager.animate().cancel()
            pager.alpha = 1f
            pager.translationY = 0f
            progress = if (value) 1f else 0f
            setLayoutExpanded(value)
            applyProgress()
            if (!value) helium314.keyboard.latin.common.BackgroundZoom.active = false
            return
        }
        // The expanded panel overlaps the app instead of resizing it (see KeyboardSwitcher.updateInsets), so the app behind
        // the keyboard never has to relayout while this runs and the animation can run at full frame rate.
        pager.animate().cancel()
        pager.alpha = 1f
        pager.translationY = 0f
        helium314.keyboard.latin.common.BackgroundZoom.active = true
        setLayoutExpanded(true) // keyboard window gets its big size first, the visible part is then animated inside it
        applyProgress()
        animator = ValueAnimator.ofFloat(progress, if (value) 1f else 0f).apply {
            duration = 360
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { progress = it.animatedValue as Float; applyProgress() }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || expanded) return
                    setLayoutExpanded(false)
                    applyProgress()
                    helium314.keyboard.latin.common.BackgroundZoom.active = false
                }
            })
            start()
        }
    }

    /** no animation, e.g. when the panel is hidden */
    fun collapseNow() = setExpanded(false, false)

    private fun setLayoutExpanded(value: Boolean) {
        if (layoutExpanded == value) return
        layoutExpanded = value
        val lp = layoutParams
        lp.height = if (value) expandedPanelHeight else basePanelHeight
        layoutParams = lp
        (parent as? android.view.View)?.requestLayout()
    }

    /** applies the current animation progress: item heights, visible part of the panel and the slide of the keyboard content */
    private fun applyProgress() {
        val h = itemHeight
        for (list in pageLists) for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            val clp = child.layoutParams
            if (clp != null && clp.height != h) {
                clp.height = h
                child.layoutParams = clp
            }
        }
        val delta = (expandedPanelHeight - basePanelHeight).toFloat()
        val shift = if (layoutExpanded) delta * (1f - progress) else 0f
        // everything is laid out at the expanded size: slide it down and hide the lower part of the panel,
        // so it looks like the panel grows (bottom row stays in place)
        clipBounds = if (layoutExpanded && width > 0) Rect(0, 0, width, currentHeight) else null
        KeyboardSwitcher.getInstance().setPanelContentShift(shift)
        (parent as? android.view.View)?.findViewById<android.view.View>(helium314.keyboard.latin.R.id.bottom_row_keyboard)?.translationY = -shift
    }

    /** swipe up on the grid expands it, swipe down at the top collapses it again (horizontal swipes are left to the pager) */
    private inner class SwipeListener : RecyclerView.OnItemTouchListener {
        private var downX = 0f
        private var downY = 0f
        private val slop = ViewConfiguration.get(context).scaledTouchSlop * 3

        override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (Math.abs(dy) < Math.abs(dx) * 1.5f) return false
                    if (!expanded && dy < -slop) { setExpanded(true); return true }
                    if (expanded && dy > slop && !rv.canScrollVertically(-1)) { setExpanded(false); return true }
                }
            }
            return false
        }

        override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {}
        override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
    }

    private fun loadThumb(g: LocalGif, iv: ImageView) {
        val target = collapsedItemHeight
        gifPool.execute {
            val drawable = try {
                if (Build.VERSION.SDK_INT >= 28) {
                    android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(context.contentResolver, g.uri)) { decoder, info, _ ->
                        val scale = (target.toFloat() / info.size.height).coerceAtMost(1f)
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
        val t = TextView(context)
        t.text = label
        t.textSize = 13f
        t.maxLines = 1
        t.typeface = Typeface.DEFAULT_BOLD
        t.setTextColor(keyColors.get(if (isSelected) ColorType.EMOJI_CATEGORY_SELECTED else ColorType.EMOJI_SEARCH_TEXT))
        t.setPadding((14 * density).toInt(), (6 * density).toInt(), (14 * density).toInt(), (6 * density).toInt())
        val bg = keyColors.get(if (isSelected) ColorType.EMOJI_SEARCH_BACKGROUND else ColorType.STRIP_BACKGROUND)
        t.background = GradientDrawable().apply { cornerRadius = 40 * density; setColor(bg) }
        val lp = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins((4 * density).toInt(), 0, (4 * density).toInt(), 0)
        t.layoutParams = lp
        t.setOnClickListener { onClick() }
        return t
    }

    /** Shows the tabs. Uses the last scan right away and rescans in the background, call whenever the panel is shown. */
    fun refresh() {
        collapseNow()
        val my = ++token
        GifFolders.cachedTabs?.let { applyTabs(it) } ?: run {
            setTabs(emptyList())
            showStatus(if (GifFolders.list(context).isEmpty()) NO_FOLDERS else "Looking for GIFs…", null)
        }
        gifPool.execute {
            val found = GifFolders.discoverTabs(context)
            gifMain.post { if (my == token) applyTabs(found) }
        }
    }

    private fun selectTab(index: Int) {
        if (tabs.isEmpty() || index !in tabs.indices || index == selected) return
        // neighbours slide, far away tabs jump (sliding over many pages would take too long)
        pager.setCurrentItem(index, Math.abs(index - selected) == 1)
    }

    private fun rebuildChips() {
        tabRow.removeAllViews()
        tabs.forEachIndexed { i, t -> tabRow.addView(tab(t.name, i == selected) { selectTab(i) }) }
        tabRow.post {
            val chip = tabRow.getChildAt(selected) ?: return@post
            scroll.smoothScrollTo((chip.left - (scroll.width - chip.width) / 2).coerceAtLeast(0), 0)
        }
    }

    private fun signature(list: List<GifFolders.Tab>) = list.map { listOf(it.id, it.name, it.gifs.size, it.gifs.firstOrNull()?.uri) }

    @SuppressLint("NotifyDataSetChanged")
    private fun setTabs(newTabs: List<GifFolders.Tab>) {
        val changed = signature(newTabs) != signature(tabs)
        tabs = newTabs
        if (selected >= tabs.size) selected = 0
        if (changed) {
            pager.adapter?.notifyDataSetChanged()
            pager.setCurrentItem(selected, false)
        }
        rebuildChips()
    }

    private fun applyTabs(newTabs: List<GifFolders.Tab>) {
        setTabs(newTabs)
        if (tabs.isEmpty()) {
            if (GifFolders.list(context).isEmpty()) showStatus(NO_FOLDERS) {
                context.startActivity(Intent(context, helium314.keyboard.settings.SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else showStatus("No GIFs found in your folders", null)
            return
        }
        status.visibility = GONE
    }

    private fun showStatus(msg: String, onTap: (() -> Unit)?) {
        status.text = msg
        status.visibility = VISIBLE
        if (onTap == null) status.setOnClickListener(null) else status.setOnClickListener { onTap() }
        status.isClickable = onTap != null
    }

    companion object {
        const val COLUMNS = 3
        const val EXPANDED_ROWS = 4
        private const val NO_FOLDERS = "No GIF folders yet.\nTap here, then Settings > Preferences > GIF folders to add one."
    }
}
