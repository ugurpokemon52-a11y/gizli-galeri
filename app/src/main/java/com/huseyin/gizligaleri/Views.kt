package com.huseyin.gizligaleri

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.AppCompatImageView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.min

class SquareFrame(ctx: Context) : FrameLayout(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
}

class CellHolder(root: View, val image: ImageView, val badge: TextView, val check: TextView) :
    RecyclerView.ViewHolder(root) {
    companion object {
        fun create(ctx: Context): CellHolder {
            val f = SquareFrame(ctx)
            val m = 1
            f.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(m, m, m, m) }
            val iv = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF222222.toInt())
            }
            f.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val badge = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                textSize = 11f
                setShadowLayer(4f, 0f, 0f, Color.BLACK)
                setPadding(ctx.dp(4), ctx.dp(2), ctx.dp(5), ctx.dp(3))
            }
            f.addView(badge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))
            val check = TextView(ctx).apply {
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                textSize = 13f
            }
            f.addView(check, FrameLayout.LayoutParams(ctx.dp(24), ctx.dp(24), Gravity.TOP or Gravity.END).apply {
                setMargins(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
            })
            return CellHolder(f, iv, badge, check)
        }

        fun checkBg(ctx: Context, on: Boolean) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (on) 0xFF4C8DF6.toInt() else 0x55000000)
            setStroke(ctx.dp(2), Color.WHITE)
        }
    }
}

abstract class SelectGridAdapter<T>(var items: List<T>, private val key: (T) -> Any) :
    RecyclerView.Adapter<CellHolder>() {
    val selected = LinkedHashSet<Any>()
    var selecting = false
    var onClick: (Int) -> Unit = {}
    var onSelectionChanged: () -> Unit = {}

    abstract fun bindImage(h: CellHolder, item: T)

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = CellHolder.create(parent.context)

    override fun onBindViewHolder(h: CellHolder, position: Int) {
        val item = items[position]
        bindImage(h, item)
        val sel = key(item) in selected
        h.check.visibility = if (selecting) View.VISIBLE else View.GONE
        h.check.text = if (sel) "✓" else ""
        h.check.background = CellHolder.checkBg(h.itemView.context, sel)
        h.image.alpha = if (sel) 0.55f else 1f
        h.itemView.setOnClickListener {
            val p = h.bindingAdapterPosition
            if (p < 0) return@setOnClickListener
            if (selecting) toggle(p) else onClick(p)
        }
        h.itemView.setOnLongClickListener {
            val p = h.bindingAdapterPosition
            if (p < 0) return@setOnLongClickListener true
            if (!selecting) { selecting = true; notifyItemRangeChanged(0, itemCount) }
            toggle(p)
            true
        }
    }

    private fun toggle(p: Int) {
        val k = key(items[p])
        if (!selected.remove(k)) selected.add(k)
        notifyItemChanged(p)
        onSelectionChanged()
    }

    fun selectAll() {
        selecting = true
        items.forEach { selected.add(key(it)) }
        notifyItemRangeChanged(0, itemCount)
    }

    fun clearSelection() {
        selecting = false
        selected.clear()
        notifyItemRangeChanged(0, itemCount)
    }

    fun selectedItems(): List<T> = items.filter { key(it) in selected }
}

class SelectionController<T>(
    private val act: AppCompatActivity,
    private val adapter: SelectGridAdapter<T>,
    private val actions: List<Triple<Int, String, Int>>,
    private val onAction: (Int, List<T>) -> Unit
) {
    private var mode: ActionMode? = null

    private val cb = object : ActionMode.Callback {
        override fun onCreateActionMode(m: ActionMode, menu: Menu): Boolean {
            actions.forEach { (id, title, icon) ->
                menu.add(0, id, 0, title).setIcon(icon).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
            menu.add(0, SELECT_ALL, 100, "Tümünü seç").setIcon(R.drawable.ic_select_all)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            return true
        }

        override fun onPrepareActionMode(m: ActionMode, menu: Menu) = false

        override fun onActionItemClicked(m: ActionMode, item: MenuItem): Boolean {
            if (item.itemId == SELECT_ALL) {
                adapter.selectAll(); update()
            } else {
                val sel = adapter.selectedItems()
                if (sel.isNotEmpty()) onAction(item.itemId, sel)
            }
            return true
        }

        override fun onDestroyActionMode(m: ActionMode) {
            mode = null
            adapter.clearSelection()
        }
    }

    init { adapter.onSelectionChanged = { update() } }

    fun update() {
        if (adapter.selected.isEmpty()) { mode?.finish(); return }
        if (mode == null) mode = act.startSupportActionMode(cb)
        mode?.title = "${adapter.selected.size} seçildi"
    }

    fun finish() { mode?.finish() }

    companion object { const val SELECT_ALL = 9999 }
}

fun Activity.progressDialog(text: String): Pair<AlertDialog, TextView> {
    val tv = TextView(this).apply { this.text = text; textSize = 16f; setPadding(dp(16), 0, 0, 0) }
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(24))
        addView(ProgressBar(this@progressDialog))
        addView(tv)
    }
    val d = AlertDialog.Builder(this).setView(row).setCancelable(false).create()
    d.show()
    return d to tv
}

/** Parmakla yakınlaştırma, çift dokunma ve kaydırma destekli görüntü. */
class ZoomImageView(context: Context) : AppCompatImageView(context) {
    private var ready = false
    private val m = Matrix()
    private val vals = FloatArray(9)
    private var baseScale = 1f
    private var lastX = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val cur = rel()
            val target = (cur * detector.scaleFactor).coerceIn(1f, MAX)
            val f = target / cur
            m.postScale(f, f, detector.focusX, detector.focusY)
            fix()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (rel() > 1.05f) reset() else { m.postScale(2.5f, 2.5f, e.x, e.y); fix() }
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (rel() > 1.01f) { m.postTranslate(-distanceX, -distanceY); fix() }
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { performClick(); return true }
    })

    init {
        scaleType = ScaleType.MATRIX
        ready = true
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        if (ready) reset()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (ready) reset()
    }

    fun reset() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (width == 0 || height == 0 || dw <= 0f || dh <= 0f) return
        baseScale = min(width / dw, height / dh)
        m.reset()
        m.postScale(baseScale, baseScale)
        m.postTranslate((width - dw * baseScale) / 2f, (height - dh * baseScale) / 2f)
        imageMatrix = m
    }

    private fun rel(): Float {
        m.getValues(vals)
        return if (baseScale == 0f) 1f else vals[Matrix.MSCALE_X] / baseScale
    }

    private fun bounds(): RectF? {
        val d = drawable ?: return null
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        m.mapRect(r)
        return r
    }

    private fun fix() {
        val r = bounds() ?: return
        var dx = 0f
        var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
        else if (r.left > 0) dx = -r.left
        else if (r.right < width) dx = width - r.right
        if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
        else if (r.top > 0) dy = -r.top
        else if (r.bottom < height) dy = height - r.bottom
        m.postTranslate(dx, dy)
        imageMatrix = m
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestures.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                parent?.requestDisallowInterceptTouchEvent(rel() > 1.01f)
            }
            MotionEvent.ACTION_POINTER_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> {
                if (rel() > 1.01f && event.pointerCount == 1) {
                    val r = bounds()
                    val dx = event.x - lastX
                    if (r != null) {
                        val atLeft = r.left >= -1f
                        val atRight = r.right <= width + 1f
                        if ((dx > 0 && atLeft) || (dx < 0 && atRight)) parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                lastX = event.x
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    companion object { const val MAX = 6f }
}

/** Görüntüleyici alt çubuğu için ikon + yazı düğmesi. */
fun Context.barButton(icon: Int, label: String, onClick: () -> Unit): View {
    val ctx = this
    return LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(10), dp(8), dp(10))
        isClickable = true
        val tv = android.util.TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        setBackgroundResource(tv.resourceId)
        addView(ImageView(ctx).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(TextView(ctx).apply { text = label; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER })
        setOnClickListener { onClick() }
    }
}
