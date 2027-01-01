package app.lock.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Keeps the random master key, locked twice: once with a key made from the PIN and once with a key
 * that lives in the phone's Keystore. Copying the app's data to a computer is therefore not enough
 * to guess a short PIN. The PIN itself is never stored.
 */
class PinStore(context: Context) {
    private val prefs = context.getSharedPreferences("key", Context.MODE_PRIVATE)

    sealed interface Result {
        class Ok(val master: ByteArray) : Result
        data object Wrong : Result
        class Wait(val seconds: Int) : Result
        class Failed(val reason: String) : Result
    }

    val isSet get() = prefs.contains("blob")

    fun create(pin: String): ByteArray {
        check(!isSet)
        return ByteArray(32).also { SecureRandom().nextBytes(it); save(pin, it) }
    }

    fun save(pin: String, master: ByteArray) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val rounds = affordableRounds()
        val blob = seal(deviceKey(), seal(pinKey(pin, salt, rounds), master))
        // One commit: the salt, the rounds and the blob always change together.
        check(prefs.edit().putString("salt", b64(salt)).putInt("rounds", rounds).putString("blob", b64(blob)).commit()) { "Could not save the PIN" }
    }

    fun unlock(pin: String): Result {
        val wait = prefs.getLong("until", 0) - System.currentTimeMillis()
        if (wait > 0) return Result.Wait(((wait + 999) / 1000).coerceAtMost(MAX_WAIT).toInt())
        val inner = try {
            unseal(deviceKey(), unb64("blob"))
        } catch (e: Exception) {
            return Result.Failed(e.toString())
        }
        return try {
            val master = unseal(pinKey(pin, unb64("salt"), prefs.getInt("rounds", 0)), inner)
            prefs.edit().remove("fails").remove("until").commit()
            Result.Ok(master)
        } catch (e: AEADBadTagException) {
            val fails = prefs.getInt("fails", 0) + 1
            val edit = prefs.edit().putInt("fails", fails)
            if (fails < 5) {
                edit.commit()
                Result.Wrong
            } else {
                val s = (30L shl (fails - 5).coerceAtMost(7)).coerceAtMost(MAX_WAIT)
                edit.putLong("until", System.currentTimeMillis() + s * 1000).commit()
                Result.Wait(s.toInt())
            }
        }
    }

    /**
     * As many rounds as this phone manages in about a third of a second. Phones differ a lot here,
     * and the Keystore key is what stops guessing away from the phone.
     */
    private fun affordableRounds(): Int {
        pinKey("0000", ByteArray(16), 2_000) // warm up
        val start = System.nanoTime()
        pinKey("0000", ByteArray(16), 2_000)
        val perRound = (System.nanoTime() - start).coerceAtLeast(1) / 2_000.0
        return (330_000_000 / perRound).toInt().coerceIn(10_000, 300_000)
    }

    private fun pinKey(pin: String, salt: ByteArray, rounds: Int) = SecretKeySpec(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, rounds, 256)).encoded, "AES")

    private fun deviceKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as SecretKey?)?.let { return it }
        // Never replace a lost key silently: the stored blob could not be opened with a new one.
        check(!isSet) { "Device key is missing" }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    private fun seal(key: SecretKey, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key); iv + doFinal(data) }

    private fun unseal(key: SecretKey, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
            doFinal(data, 12, data.size - 12)
        }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(name: String) = Base64.decode(prefs.getString(name, ""), Base64.NO_WRAP)

    private companion object {
        const val ALIAS = "lock"
        const val MAX_WAIT = 3600L
    }
}
