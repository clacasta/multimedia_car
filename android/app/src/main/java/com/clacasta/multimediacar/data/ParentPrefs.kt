package com.clacasta.multimediacar.data

import android.content.Context
import android.content.SharedPreferences
import com.clacasta.multimediacar.BuildConfig
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN del menú de padres.
 *
 * - El PIN de compilación (`PARENT_PIN` en local.properties) solo vale mientras no se cambie.
 * - El PIN nuevo se guarda como hash PBKDF2 con sal aleatoria: nunca en claro.
 * - Tras [MAX_ATTEMPTS] intentos fallidos hay que esperar [LOCKOUT_MS].
 */
class ParentPrefs(
    private val store: Store,
    private val initialPin: String,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** Almacén mínimo (SharedPreferences en la app, un mapa en los tests). */
    interface Store {
        fun getString(key: String): String?
        fun getInt(key: String): Int
        fun getLong(key: String): Long
        fun edit(block: MutableMap<String, Any?>.() -> Unit)
    }

    sealed class Result {
        object Ok : Result()
        data class Wrong(val attemptsLeft: Int) : Result()
        data class LockedOut(val waitMs: Long) : Result()
    }

    /** Milisegundos que faltan para poder volver a intentarlo; 0 si se puede. */
    fun lockoutRemainingMs(): Long {
        val until = store.getLong(KEY_LOCKED_UNTIL)
        val remaining = until - now()
        // Acotado: si el reloj se atrasa, la espera nunca pasa de LOCKOUT_MS
        return remaining.coerceIn(0L, LOCKOUT_MS)
    }

    fun check(pin: String): Result {
        lockoutRemainingMs().let { if (it > 0) return Result.LockedOut(it) }
        if (matches(pin)) {
            store.edit { put(KEY_FAILURES, 0); put(KEY_LOCKED_UNTIL, 0L) }
            return Result.Ok
        }
        val failures = store.getInt(KEY_FAILURES) + 1
        return if (failures >= MAX_ATTEMPTS) {
            store.edit { put(KEY_FAILURES, 0); put(KEY_LOCKED_UNTIL, now() + LOCKOUT_MS) }
            Result.LockedOut(LOCKOUT_MS)
        } else {
            store.edit { put(KEY_FAILURES, failures) }
            Result.Wrong(MAX_ATTEMPTS - failures)
        }
    }

    fun setPin(pin: String) {
        require(isValidPin(pin)) { "El PIN debe tener entre $MIN_LENGTH y $MAX_LENGTH cifras" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        store.edit {
            put(KEY_SALT, salt.toHex())
            put(KEY_HASH, hash(pin, salt).toHex())
        }
    }

    private fun matches(pin: String): Boolean {
        val saltHex = store.getString(KEY_SALT)
        val hashHex = store.getString(KEY_HASH)
        if (saltHex == null || hashHex == null) {
            return MessageDigest.isEqual(pin.toByteArray(), initialPin.toByteArray())
        }
        return MessageDigest.isEqual(hash(pin, saltHex.fromHex()), hashHex.fromHex())
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        const val LOCKOUT_MS = 60_000L
        const val MIN_LENGTH = 4
        const val MAX_LENGTH = 8
        private const val ITERATIONS = 10_000

        private const val KEY_SALT = "pin_salt"
        private const val KEY_HASH = "pin_hash"
        private const val KEY_FAILURES = "failures"
        private const val KEY_LOCKED_UNTIL = "locked_until"

        fun isValidPin(pin: String) = pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

        // PBKDF2WithHmacSHA256 solo existe desde API 26; SHA1 está en API 23.
        private fun hash(pin: String, salt: ByteArray): ByteArray =
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                .generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256))
                .encoded

        // java.util.Base64 es API 26: hexadecimal sencillo
        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
        private fun String.fromHex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        fun from(context: Context) = ParentPrefs(
            SharedPrefsStore(context.getSharedPreferences("parent", Context.MODE_PRIVATE)),
            BuildConfig.PARENT_PIN,
        )
    }
}

private class SharedPrefsStore(private val prefs: SharedPreferences) : ParentPrefs.Store {
    override fun getString(key: String) = prefs.getString(key, null)
    override fun getInt(key: String) = prefs.getInt(key, 0)
    override fun getLong(key: String) = prefs.getLong(key, 0L)
    override fun edit(block: MutableMap<String, Any?>.() -> Unit) {
        val changes = mutableMapOf<String, Any?>().apply(block)
        val editor = prefs.edit()
        changes.forEach { (k, v) ->
            when (v) {
                is String -> editor.putString(k, v)
                is Int -> editor.putInt(k, v)
                is Long -> editor.putLong(k, v)
                null -> editor.remove(k)
                else -> error("Tipo no admitido: $k")
            }
        }
        // commit: el contador de intentos debe quedar guardado aunque se cierre la actividad
        editor.commit()
    }
}
