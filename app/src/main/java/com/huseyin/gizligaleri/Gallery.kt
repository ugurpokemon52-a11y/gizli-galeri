package com.huseyin.gizligaleri

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.bumptech.glide.Glide
import java.io.File

/** Gizle / sil / paylaş işlemleri için ortak taban. */
abstract class MediaActivity : AppCompatActivity() {
    private var afterDelete: ((Boolean) -> Unit)? = null
    private var pendingHide: List<MediaItem>? = null
    private var pendingHideDone: (() -> Unit)? = null

    private val deleteLauncher: ActivityResultLauncher<IntentSenderRequest> =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            val cb = afterDelete
            afterDelete = null
            cb?.invoke(r.resultCode == RESULT_OK)
        }

    private val setupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val items = pendingHide
        val done = pendingHideDone
        pendingHide = null; pendingHideDone = null
        if (r.resultCode == RESULT_OK && items != null && done != null) hideItems(items, done)
    }

    private fun requestDelete(items: List<MediaItem>, done: (Boolean) -> Unit) {
        if (items.isEmpty()) { done(true); return }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val pi = MediaStore.createDeleteRequest(contentResolver, items.map { it.uri })
                afterDelete = done
                deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } catch (e: Exception) { done(false) }
        } else {
            io.execute {
                var ok = true
                for (m in items) {
                    try { if (contentResolver.delete(m.uri, null, null) <= 0) ok = false } catch (e: Exception) { ok = false }
                }
                mainHandler.post { if (!isDestroyed) done(ok) }
            }
        }
    }

    fun hideItems(items: List<MediaItem>, onFinished: () -> Unit) {
        if (!PinStore.isSet(this)) {
            AlertDialog.Builder(this)
                .setTitle("Gizli kasa")
                .setMessage("Gizlemeden önce kasa için bir PIN belirlemelisin.")
                .setPositiveButton("PIN belirle") { _, _ ->
                    pendingHide = items; pendingHideDone = onFinished
                    setupLauncher.launch(Intent(this, LockActivity::class.java).putExtra(LockActivity.EXTRA_MODE, LockActivity.MODE_SETUP))
                }
                .setNegativeButton("Vazgeç", null)
                .show()
            return
        }
        val (dlg, tv) = progressDialog("Gizleniyor… 0/${items.size}")
        val app = applicationContext
        io.execute {
            val done = ArrayList<MediaItem>()
            items.forEachIndexed { i, m ->
                if (VaultStore.hide(app, m)) done.add(m)
                mainHandler.post { tv.text = "Gizleniyor… ${i + 1}/${items.size}" }
            }
            mainHandler.post {
                if (isDestroyed) return@post
                dlg.dismiss()
                if (done.isEmpty()) { toast("Gizlenemedi"); return@post }
                requestDelete(done) { ok ->
                    if (ok) {
                        MediaRepo.removeLocal(done)
                        toast("${done.size} öğe gizli kasaya taşındı")
                    } else {
                        toast("Kasaya kopyalandı ama orijinaller silinmedi")
                    }
                    onFinished()
                }
            }
        }
    }

    fun deleteItems(items: List<MediaItem>, onFinished: () -> Unit) {
        val go = {
            requestDelete(items) { ok ->
                if (ok) { MediaRepo.removeLocal(items); toast("${items.size} öğe silindi") }
                onFinished()
            }
        }
        if (Build.VERSION.SDK_INT >= 30) go()   // sistem zaten onay soruyor
        else AlertDialog.Builder(this).setMessage("${items.size} öğe silinsin mi?")
            .setPositiveButton("Sil") { _, _ -> go() }.setNegativeButton("Vazgeç", null).show()
    }

    fun share(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val i = if (items.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = items[0].mime
                putExtra(Intent.EXTRA_STREAM, items[0].uri)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (items.all { !it.isVideo }) "image/*" else "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(items.map { it.uri }))
            }
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(i, "Paylaş"))
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var list: RecyclerView
    private lateinit var empty: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var permButton: TextView
    private var albums: List<Album> = emptyList()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun hasAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> true
        Build.VERSION.SDK_INT >= 33 -> granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO)
        else -> granted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun neededPerms(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        Build.VERSION.SDK_INT == 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Galeri"
        val root = FrameLayout(this)
        list = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            setPadding(dp(8), dp(4), dp(8), dp(8))
            clipToPadding = false
            adapter = AlbumAdapter()
        }
        root.addView(list)
        emptyText = TextView(this).apply { textSize = 16f; gravity = Gravity.CENTER; setTextColor(Color.LTGRAY) }
        permButton = TextView(this).apply {
            text = "İzin ver"
            textSize = 16f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(12), dp(24), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(0xFF8AB4F8.toInt()) }
            setOnClickListener { permLauncher.launch(neededPerms()) }
        }
        empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            addView(emptyText)
            addView(permButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            })
        }
        root.addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        if (!hasAccess()) permLauncher.launch(neededPerms())
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        if (!hasAccess()) {
            list.visibility = View.GONE
            empty.visibility = View.VISIBLE
            emptyText.text = "Fotoğraflarını gösterebilmek için galeri izni gerekiyor."
            permButton.visibility = View.VISIBLE
            return
        }
        val app = applicationContext
        io.execute {
            val items = MediaRepo.load(app)
            val a = MediaRepo.albums(items)
            mainHandler.post {
                if (isDestroyed) return@post
                albums = a
                list.adapter?.notifyDataSetChanged()
                val none = a.isEmpty()
                list.visibility = if (none) View.GONE else View.VISIBLE
                empty.visibility = if (none) View.VISIBLE else View.GONE
                emptyText.text = "Hiç fotoğraf bulunamadı."
                permButton.visibility = View.GONE
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Gizli Kasa").setIcon(R.drawable.ic_lock).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == 1) { startActivity(Intent(this, VaultActivity::class.java)); return true }
        return super.onOptionsItemSelected(item)
    }

    inner class AlbumHolder(v: View, val image: ImageView, val name: TextView, val count: TextView) : RecyclerView.ViewHolder(v)

    inner class AlbumAdapter : RecyclerView.Adapter<AlbumHolder>() {
        override fun getItemCount() = albums.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumHolder {
            val ctx = parent.context
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(6), dp(6), dp(10))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val sq = SquareFrame(ctx)
            val iv = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xFF222222.toInt()) }
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
            }
            sq.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            col.addView(sq)
            val name = TextView(ctx).apply { textSize = 15f; setTextColor(Color.WHITE); setPadding(dp(2), dp(6), 0, 0); maxLines = 1 }
            val count = TextView(ctx).apply { textSize = 12f; setTextColor(Color.GRAY); setPadding(dp(2), 0, 0, 0) }
            col.addView(name); col.addView(count)
            return AlbumHolder(col, iv, name, count)
        }

        override fun onBindViewHolder(h: AlbumHolder, position: Int) {
            val a = albums[position]
            h.name.text = a.name
            h.count.text = "${a.count}"
            Glide.with(h.image).load(a.cover.uri).override(500).centerCrop().into(h.image)
            h.itemView.setOnClickListener {
                startActivity(Intent(this@MainActivity, AlbumActivity::class.java)
                    .putExtra("album", a.id).putExtra("name", a.name))
            }
        }
    }
}

class AlbumActivity : MediaActivity() {
    private lateinit var albumId: String
    private lateinit var adapter: SelectGridAdapter<MediaItem>
    private lateinit var selection: SelectionController<MediaItem>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        albumId = intent.getStringExtra("album") ?: MediaRepo.ALL
        title = intent.getStringExtra("name") ?: "Album"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        adapter = object : SelectGridAdapter<MediaItem>(MediaRepo.itemsOf(albumId), { it.id }) {
            override fun bindImage(h: CellHolder, item: MediaItem) {
                Glide.with(h.image).load(item.uri).override(300).centerCrop().into(h.image)
                h.badge.text = if (item.isVideo) "▶ " + formatDuration(item.duration) else ""
            }
        }
        adapter.onClick = { pos ->
            MediaRepo.viewerList = adapter.items.toMutableList()
            startActivity(Intent(this, ViewerActivity::class.java).putExtra("index", pos))
        }
        selection = SelectionController(
            this, adapter,
            listOf(
                Triple(1, "Gizle", R.drawable.ic_hide),
                Triple(2, "Paylaş", R.drawable.ic_share),
                Triple(3, "Sil", R.drawable.ic_delete)
            )
        ) { id, sel ->
            when (id) {
                1 -> hideItems(sel) { selection.finish(); reloadLocal() }
                2 -> share(sel)
                3 -> deleteItems(sel) { selection.finish(); reloadLocal() }
            }
        }
        val rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@AlbumActivity, 3)
            this.adapter = this@AlbumActivity.adapter
        }
        setContentView(rv)
    }

    override fun onResume() {
        super.onResume()
        val app = applicationContext
        io.execute {
            MediaRepo.load(app)
            mainHandler.post { if (!isDestroyed) reloadLocal() }
        }
    }

    private fun reloadLocal() {
        if (adapter.selecting) return
        adapter.items = MediaRepo.itemsOf(albumId)
        adapter.notifyDataSetChanged()
        if (adapter.items.isEmpty()) finish()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}

class ViewerActivity : MediaActivity() {
    private lateinit var pager: ViewPager2
    private lateinit var top: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var titleView: TextView
    private val items get() = MediaRepo.viewerList
    private var barsVisible = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (items.isEmpty()) { finish(); return }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        pager = ViewPager2(this).apply { adapter = PageAdapter(); offscreenPageLimit = 1 }
        root.addView(pager)

        titleView = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; maxLines = 1 }
        top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x99000000.toInt())
            setPadding(dp(8), dp(28), dp(16), dp(8))
            addView(ImageView(this@ViewerActivity).apply {
                setImageResource(R.drawable.ic_back)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0x99000000.toInt())
            setPadding(0, dp(4), 0, dp(20))
            val lp = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            addView(barButton(R.drawable.ic_share, "Paylaş") { current()?.let { share(listOf(it)) } }, lp())
            addView(barButton(R.drawable.ic_hide, "Gizle") { current()?.let { m -> hideItems(listOf(m)) { removeCurrent(m) } } }, lp())
            addView(barButton(R.drawable.ic_delete, "Sil") { current()?.let { m -> deleteItems(listOf(m)) { removeCurrent(m) } } }, lp())
        }
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) { updateTitle() }
        })
        pager.setCurrentItem(intent.getIntExtra("index", 0).coerceIn(0, items.size - 1), false)
        updateTitle()
    }

    private fun current(): MediaItem? = items.getOrNull(pager.currentItem)

    private fun updateTitle() {
        titleView.text = "${pager.currentItem + 1} / ${items.size}   ${current()?.name ?: ""}"
    }

    private fun removeCurrent(m: MediaItem) {
        // Silme reddedildiyse öğe hâlâ galeride durur
        if (MediaRepo.all.any { it.id == m.id }) return
        val idx = items.indexOfFirst { it.id == m.id }
        if (idx < 0) return
        items.removeAt(idx)
        pager.adapter?.notifyItemRemoved(idx)
        if (items.isEmpty()) finish() else updateTitle()
    }

    private fun toggleBars() {
        barsVisible = !barsVisible
        val v = if (barsVisible) View.VISIBLE else View.GONE
        top.visibility = v; bottom.visibility = v
    }

    inner class PageHolder(v: View, val zoom: ZoomImageView, val play: ImageView) : RecyclerView.ViewHolder(v)

    inner class PageAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val f = FrameLayout(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            val z = ZoomImageView(parent.context)
            f.addView(z, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val play = playButton(parent.context)
            f.addView(play, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))
            return PageHolder(f, z, play)
        }

        override fun onBindViewHolder(h: PageHolder, position: Int) {
            val m = items[position]
            Glide.with(h.zoom).load(m.uri).override(2560).into(h.zoom)
            h.zoom.setOnClickListener { toggleBars() }
            h.play.visibility = if (m.isVideo) View.VISIBLE else View.GONE
            h.play.setOnClickListener {
                startActivity(Intent(this@ViewerActivity, VideoActivity::class.java).putExtra("uri", m.uri.toString()))
            }
        }
    }
}

fun playButton(ctx: android.content.Context) = ImageView(ctx).apply {
    setImageResource(R.drawable.ic_play)
    val p = ctx.dp(18)
    setPadding(p, p, p, p)
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
}

class VideoActivity : AppCompatActivity() {
    private var secure = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secure = intent.getBooleanExtra("secure", false)
        if (secure) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val vv = VideoView(this)
        root.addView(vv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setContentView(root)
        val mc = MediaController(this)
        mc.setAnchorView(vv)
        vv.setMediaController(mc)
        vv.setOnPreparedListener { vv.start(); mc.show(3000) }
        vv.setOnErrorListener { _, _, _ -> toast("Video oynatılamadı"); finish(); true }
        vv.setVideoURI(Uri.parse(intent.getStringExtra("uri") ?: ""))
    }

    override fun onResume() {
        super.onResume()
        if (secure && !VaultSession.unlocked) finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        intent.getStringExtra("temp")?.let { File(it).delete() }
    }
}
