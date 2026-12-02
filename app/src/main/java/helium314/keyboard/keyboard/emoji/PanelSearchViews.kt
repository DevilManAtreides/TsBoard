// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings

/** Gboard style search bar: back arrow, text field (fed by the keyboard), clear button. */
@SuppressLint("ViewConstructor")
class PanelSearchBar(context: Context, onBack: () -> Unit, onClear: () -> Unit, onFocus: () -> Unit) : LinearLayout(context) {
    private val text = TextView(context)
    private val keyColors = Settings.getValues().mColors
    private var hint = "Search emoji"
    private var query = ""
    private var focused = true

    init {
        val d = resources.displayMetrics.density
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (46 * d).toInt())
        keyColors.setBackground(this, ColorType.STRIP_BACKGROUND)
        setPadding((6 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt())

        val back = ImageView(context)
        back.setImageResource(helium314.keyboard.latin.R.drawable.ic_arrow_back)
        keyColors.setColor(back, ColorType.EMOJI_CATEGORY_SELECTED)
        back.scaleType = ImageView.ScaleType.CENTER
        back.setOnClickListener { onBack() }
        addView(back, LayoutParams((44 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))

        val field = LinearLayout(context)
        field.orientation = HORIZONTAL
        field.gravity = Gravity.CENTER_VERTICAL
        field.setPadding((14 * d).toInt(), 0, (6 * d).toInt(), 0)
        val fieldBg = keyColors.get(ColorType.EMOJI_SEARCH_BACKGROUND)
        field.background = GradientDrawable().apply { cornerRadius = 40 * d; setColor(fieldBg) }

        field.setOnClickListener { onFocus() }
        val icon = ImageView(context)
        icon.setImageResource(helium314.keyboard.latin.R.drawable.sym_keyboard_search_lxx)
        keyColors.setColor(icon, ColorType.EMOJI_CATEGORY)
        field.addView(icon, LayoutParams((20 * d).toInt(), (20 * d).toInt()))

        text.textSize = 16f
        text.maxLines = 1
        text.ellipsize = android.text.TextUtils.TruncateAt.START
        text.setPadding((10 * d).toInt(), 0, 0, 0)
        field.addView(text, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val clear = ImageView(context)
        clear.setImageResource(helium314.keyboard.latin.R.drawable.ic_close)
        keyColors.setColor(clear, ColorType.EMOJI_CATEGORY)
        clear.scaleType = ImageView.ScaleType.CENTER
        clear.setOnClickListener { onClear() }
        field.addView(clear, LayoutParams((36 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))

        addView(field, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        setQuery("")
    }

    fun setHint(h: String) { hint = h }

    /** the search field has the focus (backspace edits the search text) or not (backspace edits the app's text field) */
    fun setFocused(f: Boolean) {
        if (focused == f) return
        focused = f
        setQuery(query)
    }

    fun setQuery(q: String) {
        query = q
        if (q.isEmpty()) {
            text.setTextColor(keyColors.get(ColorType.EMOJI_CATEGORY))
            text.text = hint
        } else {
            text.setTextColor(keyColors.get(ColorType.EMOJI_SEARCH_TEXT))
            text.text = if (focused) q + "|" else q
        }
    }
}

/** Emoji search results above the keyboard: 3 rows by default, can be expanded to 6 rows with the arrow. */
@SuppressLint("ViewConstructor")
class EmojiResultsView(context: Context, private val onPick: (String) -> Unit) : LinearLayout(context) {
    private val list = RecyclerView(context)
    private val status = TextView(context)
    private val toggle = TextView(context)
    private val items = ArrayList<String>()
    private val rowHeight = (46 * resources.displayMetrics.density).toInt()
    private var expanded = false
    private val keyColors = Settings.getValues().mColors

    init {
        val d = resources.displayMetrics.density
        orientation = HORIZONTAL
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight * COLLAPSED_ROWS)
        keyColors.setBackground(this, ColorType.STRIP_BACKGROUND)

        list.layoutManager = GridLayoutManager(context, COLUMNS)
        list.overScrollMode = OVER_SCROLL_NEVER
        list.adapter = object : RecyclerView.Adapter<Holder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
                val tv = TextView(parent.context)
                tv.gravity = Gravity.CENTER
                tv.textSize = 26f
                tv.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
                return Holder(tv)
            }

            override fun onBindViewHolder(holder: Holder, position: Int) {
                val e = items[position]
                holder.tv.text = e
                holder.tv.setOnClickListener { onPick(e) }
            }

            override fun getItemCount() = items.size
        }
        val frame = android.widget.FrameLayout(context)
        frame.addView(list, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        status.gravity = Gravity.CENTER
        status.textSize = 14f
        status.setTextColor(keyColors.get(ColorType.EMOJI_CATEGORY))
        status.visibility = GONE
        frame.addView(status, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(frame, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        toggle.gravity = Gravity.CENTER
        toggle.textSize = 20f
        toggle.setTextColor(keyColors.get(ColorType.EMOJI_CATEGORY_SELECTED))
        toggle.setOnClickListener { setExpanded(!expanded) }
        addView(toggle, LayoutParams((40 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        updateToggle()
    }

    private class Holder(val tv: TextView) : RecyclerView.ViewHolder(tv)

    private fun updateToggle() { toggle.text = if (expanded) "\u25B4" else "\u25BE" }

    fun setExpanded(value: Boolean) {
        expanded = value
        updateToggle()
        val lp = layoutParams
        lp.height = rowHeight * if (expanded) EXPANDED_ROWS else COLLAPSED_ROWS
        layoutParams = lp
    }

    fun collapse() { if (expanded) setExpanded(false) }

    fun setResults(emojis: List<String>, query: String) {
        items.clear()
        items.addAll(emojis)
        list.adapter?.notifyDataSetChanged()
        list.scrollToPosition(0)
        val msg = when {
            emojis.isNotEmpty() -> null
            query.isBlank() -> "Type to search emoji"
            else -> "No emoji found"
        }
        status.text = msg
        status.visibility = if (msg == null) GONE else VISIBLE
    }

    companion object {
        const val COLUMNS = 8
        const val COLLAPSED_ROWS = 3
        const val EXPANDED_ROWS = 6
    }
}
