package com.huseyin.gizligaleri

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.widget.Toast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

val io: ExecutorService = Executors.newFixedThreadPool(3)
val mainHandler = Handler(Looper.getMainLooper())

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        File(cacheDir, "play").deleteRecursively()
        // Uygulama arka plana geçince kasa otomatik kilitlenir
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                VaultSession.lock()
                File(cacheDir, "play").deleteRecursively()
            }
        })
    }
}

object VaultSession {
    @Volatile var unlocked = false
    fun lock() { unlocked = false }
}

/** Dosyalar AES-256 (CTR) ile şifrelenir; veri anahtarı Android Keystore anahtarıyla sarılıdır. */
object Crypto {
    private const val ALIAS = "gizli_galeri_master"
    @Volatile private var dataKey: SecretKey? = null
    private val rnd = SecureRandom()

    private fun master(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    @Synchronized
    fun key(ctx: Context): SecretKey {
        dataKey?.let { return it }
        val p = ctx.getSharedPreferences("crypto", Context.MODE_PRIVATE)
        val wrapped = p.getString("dk", null)
        val raw: ByteArray
        if (wrapped == null) {
            raw = ByteArray(32).also { rnd.nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, master())
            val enc = c.doFinal(raw)
            p.edit().putString(
                "dk",
                Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)
            ).commit()
        } else {
            val parts = wrapped.split(":")
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val enc = Base64.decode(parts[1], Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, master(), GCMParameterSpec(128, iv))
            raw = c.doFinal(enc)
        }
        return SecretKeySpec(raw, "AES").also { dataKey = it }
    }

    fun encrypt(ctx: Context, input: InputStream, out: OutputStream) {
        val iv = ByteArray(16).also { rnd.nextBytes(it) }
        out.write(iv)
        val c = Cipher.getInstance("AES/CTR/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(ctx), IvParameterSpec(iv))
        val cos = CipherOutputStream(out, c)
        input.copyTo(cos, 64 * 1024)
        cos.flush()
        cos.close()
    }

    fun decrypt(ctx: Context, input: InputStream): InputStream {
        val iv = ByteArray(16)
        var r = 0
        while (r < 16) {
            val n = input.read(iv, r, 16 - r)
            if (n < 0) throw IOException("Bozuk dosya")
            r += n
        }
        val c = Cipher.getInstance("AES/CTR/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(ctx), IvParameterSpec(iv))
        return BufferedInputStream(CipherInputStream(input, c), 64 * 1024)
    }

    fun decryptFile(ctx: Context, f: File): InputStream =
        decrypt(ctx, BufferedInputStream(FileInputStream(f), 64 * 1024))
}

object PinStore {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pin", Context.MODE_PRIVATE)

    fun isSet(ctx: Context) = p(ctx).contains("hash")
    fun length(ctx: Context) = p(ctx).getInt("len", 0)

    fun set(ctx: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        p(ctx).edit()
            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("hash", Base64.encodeToString(hash(pin, salt), Base64.NO_WRAP))
            .putInt("len", pin.length)
            .putInt("fails", 0)
            .commit()
    }

    fun check(ctx: Context, pin: String): Boolean {
        val pr = p(ctx)
        val salt = Base64.decode(pr.getString("salt", "") ?: "", Base64.NO_WRAP)
        val stored = Base64.decode(pr.getString("hash", "") ?: "", Base64.NO_WRAP)
        return MessageDigest.isEqual(hash(pin, salt), stored)
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 10000, 256)).encoded

    fun biometric(ctx: Context) = p(ctx).getBoolean("bio", false)
    fun setBiometric(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("bio", on).apply() }

    fun fails(ctx: Context) = p(ctx).getInt("fails", 0)
    fun setFails(ctx: Context, n: Int) { p(ctx).edit().putInt("fails", n).apply() }
    fun lockUntil(ctx: Context) = p(ctx).getLong("until", 0L)
    fun setLockUntil(ctx: Context, t: Long) { p(ctx).edit().putLong("until", t).apply() }
}
