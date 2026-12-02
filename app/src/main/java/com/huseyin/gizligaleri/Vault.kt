package com.huseyin.gizligaleri

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.io.File
import java.io.FileOutputStream

private fun AppCompatActivity.secure() =
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

private const val BIO = BiometricManager.Authenticators.BIOMETRIC_WEAK

class LockActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_UNLOCK = 0
        const val MODE_SETUP = 1
    }

    private var mode = MODE_UNLOCK
    private val pin = StringBuilder()
    private var firstPin: String? = null
    private lateinit var titleView: TextView
    private lateinit var dots: TextView
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secure()
        mode = intent.getIntExtra(EXTRA_MODE, MODE_UNLOCK)
        if (mode == MODE_UNLOCK && !PinStore.isSet(this)) mode = MODE_SETUP

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        root.addView(ImageView(this).apply { setImageResource(R.drawable.ic_lock) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        titleView = TextView(this).apply {
            textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(12))
        }
        dots = TextView(this).apply { textSize = 26f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; letterSpacing = 0.3f }
        info = TextView(this).apply { textSize = 14f; setTextColor(0xFFFF8A80.toInt()); gravity = Gravity.CENTER; minHeight = dp(40); setPadding(0, dp(8), 0, 0) }
        root.addView(titleView); root.addView(dots); root.addView(info)

        val grid = GridLayout(this).apply { columnCount = 3 }
        val bioOn = mode == MODE_UNLOCK && PinStore.biometric(this) && bioAvailable()
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", if (mode == MODE_SETUP) "✓" else if (bioOn) "BIO" else "", "0", "⌫")
        for (k in keys) {
            val size = dp(72)
            val v: View = if (k == "BIO") {
                ImageView(this).apply {
                    setImageResource(R.drawable.ic_fingerprint)
                    val p = dp(22); setPadding(p, p, p, p)
                    setOnClickListener { showBiometric() }
                }
            } else {
                TextView(this).apply {
                    text = k
                    textSize = if (k == "✓" || k == "⌫") 22f else 26f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    if (k.isNotEmpty()) {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF262626.toInt()) }
                        setOnClickListener { onKey(k) }
                    }
                }
            }
            grid.addView(v, GridLayout.LayoutParams().apply {
                width = size; height = size; setMargins(dp(10), dp(8), dp(10), dp(8))
            })
        }
        root.addView(grid)
        setContentView(root)
        updateUi()
        if (bioOn) root.post { showBiometric() }
    }

    private fun bioAvailable() = BiometricManager.from(this).canAuthenticate(BIO) == BiometricManager.BIOMETRIC_SUCCESS

    private fun updateUi() {
        titleView.text = when {
            mode == MODE_UNLOCK -> "Gizli Kasa"
            firstPin == null -> "Yeni PIN belirle (4-8 hane)"
            else -> "PIN'i tekrar gir"
        }
        val total = if (mode == MODE_UNLOCK) PinStore.length(this) else maxOf(4, pin.length)
        dots.text = (0 until total).joinToString("") { if (it < pin.length) "●" else "○" }
    }

    private fun onKey(k: String) {
        when (k) {
            "⌫" -> if (pin.isNotEmpty()) pin.deleteCharAt(pin.length - 1)
            "✓" -> { submit(); return }
            else -> {
                if (pin.length < 8) pin.append(k)
                if (mode == MODE_SETUP) info.text = ""
            }
        }
        updateUi()
        if (mode == MODE_UNLOCK && pin.length == PinStore.length(this)) submit()
    }

    private fun submit() {
        if (mode == MODE_SETUP) {
            if (pin.length < 4) { info.text = "En az 4 hane olmalı"; return }
            val f = firstPin
            if (f == null) {
                firstPin = pin.toString(); pin.clear()
            } else if (f == pin.toString()) {
                PinStore.set(this, f)
                VaultSession.unlocked = true
                offerBiometric()
                return
            } else {
                firstPin = null; pin.clear(); info.text = "PIN'ler eşleşmedi, tekrar dene"
            }
            updateUi()
            return
        }
        val wait = PinStore.lockUntil(this) - System.currentTimeMillis()
        if (wait > 0) {
            info.text = "Çok fazla deneme. ${wait / 1000 + 1} sn bekle."
            pin.clear(); updateUi(); return
        }
        if (PinStore.check(this, pin.toString())) {
            PinStore.setFails(this, 0)
            success()
        } else {
            val n = PinStore.fails(this) + 1
            PinStore.setFails(this, n)
            if (n % 5 == 0) {
                PinStore.setLockUntil(this, System.currentTimeMillis() + 30_000)
                info.text = "Çok fazla yanlış deneme. 30 sn bekle."
            } else info.text = "Yanlış PIN"
            dots.animate().translationX(dp(12).toFloat()).setDuration(60).withEndAction {
                dots.animate().translationX(0f).setDuration(60).start()
            }.start()
            pin.clear(); updateUi()
        }
    }

    private fun offerBiometric() {
        if (!bioAvailable()) { success(); return }
        AlertDialog.Builder(this)
            .setTitle("Parmak izi / yüz tanıma")
            .setMessage("Kasa parmak izi veya yüz tanıma ile de açılabilsin mi? (PIN her zaman geçerli)")
            .setCancelable(false)
            .setPositiveButton("Evet") { _, _ -> PinStore.setBiometric(this, true); success() }
            .setNegativeButton("Hayır") { _, _ -> PinStore.setBiometric(this, false); success() }
            .show()
    }

    private fun showBiometric() {
        if (!bioAvailable()) return
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { success() }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Gizli Kasa")
                .setSubtitle("Kilidi aç")
                .setNegativeButtonText("PIN kullan")
                .setAllowedAuthenticators(BIO)
                .build()
        )
    }

    private fun success() {
        VaultSession.unlocked = true
        setResult(RESULT_OK)
        finish()
    }
}

class VaultActivity : AppCompatActivity() {
    private lateinit var adapter: SelectGridAdapter<VaultItem>
    private lateinit var selection: SelectionController<VaultItem>
    private lateinit var empty: TextView
    private var waitingLock = false

    private val lockLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        waitingLock = false
        if (r.resultCode != RESULT_OK) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secure()
        title = "Gizli Kasa"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        adapter = object : SelectGridAdapter<VaultItem>(emptyList(), { it.id }) {
            override fun bindImage(h: CellHolder, item: VaultItem) {
                VaultImages.loadThumb(this@VaultActivity, item, h.image)
                h.badge.text = if (item.isVideo) "▶ " + formatDuration(item.duration) else ""
            }
        }
        adapter.onClick = { pos ->
            startActivity(Intent(this, VaultViewerActivity::class.java).putExtra("index", pos))
        }
        selection = SelectionController(
            this, adapter,
            listOf(Triple(1, "Geri yükle", R.drawable.ic_restore), Triple(2, "Kalıcı sil", R.drawable.ic_delete))
        ) { id, sel ->
            when (id) {
                1 -> vaultRestore(this, sel) { selection.finish(); refresh() }
                2 -> vaultDelete(this, sel) { selection.finish(); refresh() }
            }
        }
        val root = FrameLayout(this)
        root.addView(RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@VaultActivity, 3)
            this.adapter = this@VaultActivity.adapter
        })
        empty = TextView(this).apply {
            text = "Kasa boş.\n\nGalerideki bir fotoğrafa uzun basıp ya da açıp \"Gizle\"ye dokun; şifrelenip buraya taşınır."
            textSize = 15f; setTextColor(Color.GRAY); gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        root.addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (!VaultSession.unlocked) {
            adapter.items = emptyList(); adapter.notifyDataSetChanged()
            if (!waitingLock) {
                waitingLock = true
                lockLauncher.launch(Intent(this, LockActivity::class.java))
            }
            return
        }
        refresh()
    }

    override fun onStop() {
        super.onStop()
        if (!VaultSession.unlocked) VaultImages.clear()
    }

    private fun refresh() {
        if (adapter.selecting) return
        val app = applicationContext
        io.execute {
            val l = VaultStore.list(app)
            mainHandler.post {
                if (isDestroyed) return@post
                adapter.items = l
                adapter.notifyDataSetChanged()
                empty.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE
                title = if (l.isEmpty()) "Gizli Kasa" else "Gizli Kasa (${l.size})"
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "PIN değiştir")
        menu.add(0, 2, 1, "Parmak izi / yüz ile aç").setCheckable(true).isChecked = PinStore.biometric(this)
        menu.add(0, 3, 2, "Şimdi kilitle")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> startActivity(Intent(this, LockActivity::class.java).putExtra(LockActivity.EXTRA_MODE, LockActivity.MODE_SETUP))
            2 -> {
                val on = !item.isChecked
                if (on && BiometricManager.from(this).canAuthenticate(BIO) != BiometricManager.BIOMETRIC_SUCCESS) {
                    toast("Cihazda kayıtlı parmak izi / yüz yok")
                } else {
                    PinStore.setBiometric(this, on); item.isChecked = on
                }
            }
            3 -> { VaultSession.lock(); VaultImages.clear(); finish() }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}

fun vaultRestore(act: AppCompatActivity, items: List<VaultItem>, done: () -> Unit) {
    val (dlg, tv) = act.progressDialog("Geri yükleniyor…")
    val app = act.applicationContext
    io.execute {
        var ok = 0
        items.forEachIndexed { i, it ->
            if (VaultStore.restore(app, it)) ok++
            mainHandler.post { tv.text = "Geri yükleniyor… ${i + 1}/${items.size}" }
        }
        mainHandler.post {
            if (act.isDestroyed) return@post
            dlg.dismiss()
            act.toast(if (ok == items.size) "$ok öğe galeriye döndü (Geri Yüklenen albümü)" else "$ok/${items.size} öğe geri yüklendi")
            done()
        }
    }
}

fun vaultDelete(act: AppCompatActivity, items: List<VaultItem>, done: () -> Unit) {
    AlertDialog.Builder(act)
        .setTitle("Kalıcı olarak sil")
        .setMessage("${items.size} öğe tamamen silinecek. Bu işlem geri alınamaz.")
        .setPositiveButton("Sil") { _, _ ->
            val app = act.applicationContext
            io.execute {
                items.forEach { VaultStore.remove(app, it) }
                mainHandler.post { if (!act.isDestroyed) { act.toast("Silindi"); done() } }
            }
        }
        .setNegativeButton("Vazgeç", null)
        .show()
}

class VaultViewerActivity : AppCompatActivity() {
    private lateinit var pager: ViewPager2
    private lateinit var top: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var titleView: TextView
    private var items: MutableList<VaultItem> = mutableListOf()
    private var barsVisible = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secure()
        if (!VaultSession.unlocked) { finish(); return }
        items = VaultStore.list(this).toMutableList()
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
            addView(ImageView(this@VaultViewerActivity).apply {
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
            addView(barButton(R.drawable.ic_restore, "Geri yükle") {
                current()?.let { m -> vaultRestore(this@VaultViewerActivity, listOf(m)) { removeItem(m) } }
            }, lp())
            addView(barButton(R.drawable.ic_delete, "Kalıcı sil") {
                current()?.let { m -> vaultDelete(this@VaultViewerActivity, listOf(m)) { removeItem(m) } }
            }, lp())
        }
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) { updateTitle() }
        })
        pager.setCurrentItem(intent.getIntExtra("index", 0).coerceIn(0, items.size - 1), false)
        updateTitle()
    }

    override fun onResume() {
        super.onResume()
        if (!VaultSession.unlocked) finish()
    }

    private fun current(): VaultItem? = items.getOrNull(pager.currentItem)

    private fun updateTitle() {
        titleView.text = "${pager.currentItem + 1} / ${items.size}   ${current()?.name ?: ""}"
    }

    private fun removeItem(m: VaultItem) {
        if (VaultStore.dataFile(this, m.id).exists()) return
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

    private fun playVideo(m: VaultItem) {
        val (dlg, _) = progressDialog("Video hazırlanıyor…")
        val app = applicationContext
        io.execute {
            val f = try {
                val dir = File(app.cacheDir, "play").apply { mkdirs() }
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(m.mime) ?: "mp4"
                val out = File(dir, "${m.id}.$ext")
                FileOutputStream(out).use { o -> Crypto.decryptFile(app, VaultStore.dataFile(app, m.id)).use { it.copyTo(o, 64 * 1024) } }
                out
            } catch (e: Exception) { null }
            mainHandler.post {
                if (isDestroyed) { f?.delete(); return@post }
                dlg.dismiss()
                if (f == null) { toast("Video açılamadı"); return@post }
                startActivity(
                    Intent(this, VideoActivity::class.java)
                        .putExtra("uri", Uri.fromFile(f).toString())
                        .putExtra("temp", f.absolutePath)
                        .putExtra("secure", true)
                )
            }
        }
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
            h.zoom.setOnClickListener { toggleBars() }
            h.play.visibility = if (m.isVideo) View.VISIBLE else View.GONE
            h.play.setOnClickListener { playVideo(m) }
            if (m.isVideo) {
                VaultImages.loadThumb(this@VaultViewerActivity, m, h.zoom)
            } else {
                h.zoom.tag = m.id
                h.zoom.setImageDrawable(null)
                val app = applicationContext
                io.execute {
                    val bmp = try { VaultImages.decodeSampled(app, m, 2560) } catch (e: Throwable) { null }
                    mainHandler.post { if (h.zoom.tag == m.id) h.zoom.setImageBitmap(bmp) }
                }
            }
        }
    }
}
