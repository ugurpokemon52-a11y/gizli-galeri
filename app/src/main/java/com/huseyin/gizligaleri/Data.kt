package com.huseyin.gizligaleri

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class MediaItem(
    val id: Long, val uri: Uri, val name: String, val mime: String, val isVideo: Boolean,
    val bucketId: String, val bucketName: String, val date: Long, val duration: Long, val size: Long
)

data class Album(val id: String, val name: String, val cover: MediaItem, val count: Int)

object MediaRepo {
    const val ALL = "__all__"
    const val VIDEOS = "__videos__"

    @Volatile var all: List<MediaItem> = emptyList()
    var viewerList: MutableList<MediaItem> = mutableListOf()

    fun load(ctx: Context): List<MediaItem> {
        val list = ArrayList<MediaItem>()
        val proj = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE
        )
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (" +
                "${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"
        try {
            ctx.contentResolver.query(
                MediaStore.Files.getContentUri("external"), proj, sel, null,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val isVideo = c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    list.add(
                        MediaItem(
                            id, ContentUris.withAppendedId(base, id),
                            c.getString(2) ?: "",
                            c.getString(3) ?: (if (isVideo) "video/mp4" else "image/jpeg"),
                            isVideo,
                            c.getString(4) ?: "0",
                            c.getString(5) ?: "Diğer",
                            c.getLong(6),
                            if (c.isNull(7)) 0L else c.getLong(7),
                            c.getLong(8)
                        )
                    )
                }
            }
        } catch (_: Exception) { }
        all = list
        return list
    }

    fun albums(list: List<MediaItem>): List<Album> {
        val res = ArrayList<Album>()
        if (list.isEmpty()) return res
        res.add(Album(ALL, "Tümü", list[0], list.size))
        val vids = list.filter { it.isVideo }
        if (vids.isNotEmpty()) res.add(Album(VIDEOS, "Videolar", vids[0], vids.size))
        list.groupBy { it.bucketId }.forEach { (id, items) ->
            res.add(Album(id, items[0].bucketName, items[0], items.size))
        }
        return res
    }

    fun itemsOf(albumId: String): List<MediaItem> = when (albumId) {
        ALL -> all
        VIDEOS -> all.filter { it.isVideo }
        else -> all.filter { it.bucketId == albumId }
    }

    fun removeLocal(items: Collection<MediaItem>) {
        val ids = items.map { it.id }.toHashSet()
        all = all.filter { it.id !in ids }
    }
}

data class VaultItem(
    val id: String, val name: String, val mime: String, val isVideo: Boolean,
    val duration: Long, val hiddenAt: Long, val size: Long
)

object VaultStore {
    private var items: MutableList<VaultItem>? = null

    private fun dir(ctx: Context) = File(ctx.filesDir, "vault").apply { mkdirs() }
    fun dataFile(ctx: Context, id: String) = File(dir(ctx), "$id.d")
    fun thumbFile(ctx: Context, id: String) = File(dir(ctx), "$id.t")
    private fun indexFile(ctx: Context) = File(dir(ctx), "index.bin")

    @Synchronized
    fun list(ctx: Context): List<VaultItem> = ArrayList(loaded(ctx))

    private fun loaded(ctx: Context): MutableList<VaultItem> {
        items?.let { return it }
        val res = ArrayList<VaultItem>()
        val f = indexFile(ctx)
        if (f.exists()) {
            try {
                val txt = Crypto.decryptFile(ctx, f).use { it.readBytes().toString(Charsets.UTF_8) }
                val arr = JSONArray(txt)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    res.add(
                        VaultItem(
                            o.getString("id"), o.optString("name"), o.optString("mime"),
                            o.optBoolean("video"), o.optLong("dur"), o.optLong("at"), o.optLong("size")
                        )
                    )
                }
            } catch (_: Exception) { }
        }
        items = res
        return res
    }

    private fun persist(ctx: Context) {
        val arr = JSONArray()
        loaded(ctx).forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("mime", it.mime)
                    .put("video", it.isVideo).put("dur", it.duration).put("at", it.hiddenAt).put("size", it.size)
            )
        }
        val tmp = File(dir(ctx), "index.tmp")
        FileOutputStream(tmp).use {
            Crypto.encrypt(ctx, ByteArrayInputStream(arr.toString().toByteArray(Charsets.UTF_8)), it)
        }
        tmp.renameTo(indexFile(ctx))
    }

    /** Galerideki öğeyi şifreleyip kasaya kopyalar. Orijinal silme işlemi ayrıca yapılır. */
    fun hide(ctx: Context, m: MediaItem): Boolean {
        val id = UUID.randomUUID().toString().replace("-", "")
        val data = dataFile(ctx, id)
        val thumb = thumbFile(ctx, id)
        return try {
            val input = ctx.contentResolver.openInputStream(m.uri) ?: return false
            input.use { inp -> FileOutputStream(data).use { Crypto.encrypt(ctx, inp, it) } }
            try {
                val t = ctx.contentResolver.loadThumbnail(m.uri, Size(400, 400), null)
                val bos = ByteArrayOutputStream()
                t.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                FileOutputStream(thumb).use { Crypto.encrypt(ctx, ByteArrayInputStream(bos.toByteArray()), it) }
            } catch (_: Exception) { }
            synchronized(this) {
                loaded(ctx).add(
                    0, VaultItem(id, m.name, m.mime, m.isVideo, m.duration, System.currentTimeMillis(), m.size)
                )
                persist(ctx)
            }
            true
        } catch (e: Exception) {
            data.delete(); thumb.delete()
            false
        }
    }

    /** Kasadaki öğeyi çözüp galeriye (Resimler/Geri Yüklenen veya Filmler/Geri Yüklenen) yazar. */
    fun restore(ctx: Context, item: VaultItem): Boolean {
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name.ifBlank { item.id })
            put(MediaStore.MediaColumns.MIME_TYPE, item.mime)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                (if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Geri Yüklenen"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val col = if (item.isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = try { cr.insert(col, values) } catch (_: Exception) { null } ?: return false
        return try {
            val out = cr.openOutputStream(uri) ?: throw Exception("akış yok")
            out.use { o -> Crypto.decryptFile(ctx, dataFile(ctx, item.id)).use { it.copyTo(o, 64 * 1024) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            cr.update(uri, values, null, null)
            remove(ctx, item)
            true
        } catch (e: Exception) {
            try { cr.delete(uri, null, null) } catch (_: Exception) { }
            false
        }
    }

    fun remove(ctx: Context, item: VaultItem) {
        dataFile(ctx, item.id).delete()
        thumbFile(ctx, item.id).delete()
        synchronized(this) {
            loaded(ctx).removeAll { it.id == item.id }
            persist(ctx)
        }
    }
}

/** Kasadaki şifreli görselleri bellekte çözüp gösterir (diske açık kopya yazmaz). */
object VaultImages {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun clear() = cache.evictAll()

    fun loadThumb(ctx: Context, item: VaultItem, iv: ImageView) {
        val app = ctx.applicationContext
        iv.tag = item.id
        cache.get(item.id)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        io.execute {
            val bmp = try {
                val t = VaultStore.thumbFile(app, item.id)
                if (t.exists()) Crypto.decryptFile(app, t).use { BitmapFactory.decodeStream(it) }
                else if (!item.isVideo) decodeSampled(app, item, 400) else null
            } catch (_: Exception) { null }
            mainHandler.post {
                if (bmp != null) cache.put(item.id, bmp)
                if (iv.tag == item.id) iv.setImageBitmap(bmp)
            }
        }
    }

    fun decodeSampled(ctx: Context, item: VaultItem, maxSize: Int): Bitmap? {
        val f = VaultStore.dataFile(ctx, item.id)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        Crypto.decryptFile(ctx, f).use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) return null
        var sample = 1
        while (o.outWidth / sample > maxSize || o.outHeight / sample > maxSize) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = Crypto.decryptFile(ctx, f).use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val rot = try {
            Crypto.decryptFile(ctx, f).use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
        val deg = when (rot) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (deg == 0f) return bmp
        val m = Matrix().apply { postRotate(deg) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
}
