package com.gigaedge.android

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Этап 10: настройки настоящего Home Assistant MCP.
 *
 * URL и переключатель «Connect to Home Assistant» лежат в SharedPreferences (`ha_prefs`),
 * а Long-Lived Access Token хранится только в зашифрованном виде: AES-256-GCM ключом,
 * который создан и хранится в Android Keystore (`AndroidKeyStore`, alias `gigaedge_ha_token_key_v1`)
 * и не покидает Keystore. В prefs пишутся только IV и шифртекст (Base64).
 *
 * Токен никогда не пишется в logcat, не попадает в Intent/состояние Activity и не
 * возвращается из функций, кроме [loadToken] (используется только сервисом при запуске
 * движка). По умолчанию интеграция выключена; Test MCP и Home Assistant не могут быть
 * включены одновременно.
 */
object HomeAssistantSettings {
    private const val TAG = "GigaEdgeHA"
    const val PREFS_NAME = "ha_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_URL = "url"
    private const val KEY_TOKEN_IV = "token_iv"
    private const val KEY_TOKEN_CT = "token_ct"

    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "gigaedge_ha_token_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    /**
     * URL Home Assistant MCP Server по умолчанию — placeholder для примера
     * (RFC 2606, домен example.com). Укажите в настройках реальный адрес вашего HA.
     */
    const val DEFAULT_URL = "https://ha.example.com/api/mcp/assist"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun url(context: Context): String =
        prefs(context).getString(KEY_URL, null)?.trim().orEmpty()

    /** URL для показа в UI: сохранённый или DEFAULT_URL. */
    fun displayUrl(context: Context): String = url(context).ifEmpty { DEFAULT_URL }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun setUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_URL, url.trim()).apply()
    }

    fun hasToken(context: Context): Boolean {
        val p = prefs(context)
        return !p.getString(KEY_TOKEN_IV, null).isNullOrEmpty() && !p.getString(KEY_TOKEN_CT, null).isNullOrEmpty()
    }

    /** Шифрует токен ключом Android Keystore и сохраняет IV + шифртекст. Возвращает true при успехе. */
    fun saveToken(context: Context, token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return false
        if (HomeAssistantInputValidator.validateToken(trimmed) != null) {
            // Токен не логируем: только факт отклонения.
            Log.w(TAG, "HA token rejected by format validation")
            return false
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            val saved = prefs(context).edit()
                .putString(KEY_TOKEN_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString(KEY_TOKEN_CT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .commit()
            if (saved) {
                Log.i(TAG, "HA token encrypted and stored (Android Keystore AES-GCM)")
            } else {
                Log.e(TAG, "HA token store write failed")
            }
            saved
        } catch (error: Exception) {
            // Только класс ошибки: сообщение исключения не должно содержать токен.
            Log.e(TAG, "HA token store failed: ${error.javaClass.simpleName}")
            false
        }
    }

    /** Расшифровывает сохранённый токен. Возвращает null, если токена нет или ключ недоступен. */
    fun loadToken(context: Context): String? {
        val p = prefs(context)
        val ivB64 = p.getString(KEY_TOKEN_IV, null) ?: return null
        val ctB64 = p.getString(KEY_TOKEN_CT, null) ?: return null
        return try {
            val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            val key = keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(ivB64, Base64.NO_WRAP))
            )
            val token = String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
            token.ifEmpty { null }
        } catch (error: Exception) {
            Log.e(TAG, "HA token load failed: ${error.javaClass.simpleName}")
            null
        }
    }

    /** Полное отключение интеграции: выключает HA и удаляет зашифрованный токен (URL остаётся). */
    fun clearIntegration(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_TOKEN_IV)
            .remove(KEY_TOKEN_CT)
            .commit()
        Log.i(TAG, "HA integration disabled and token removed")
    }

    /** Включает/выключает без изменения токена и URL (для взаимного исключения с Test MCP). */
    fun disable(context: Context) {
        if (!isEnabled(context)) return
        prefs(context).edit().putBoolean(KEY_ENABLED, false).apply()
    }

    fun isHttpUrl(value: String): Boolean = HomeAssistantInputValidator.isValidUrl(value)

    /**
     * Безопасный для логов endpoint: только scheme://host[:port], без пути, query и userinfo.
     */
    fun safeEndpoint(url: String): String {
        val trimmed = url.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return "?"
        val scheme = trimmed.substring(0, schemeEnd)
        var rest = trimmed.substring(schemeEnd + 3)
        val cut = rest.indexOfAny(charArrayOf('/', '?', '#'))
        if (cut >= 0) rest = rest.substring(0, cut)
        val at = rest.lastIndexOf('@')
        if (at >= 0) rest = rest.substring(at + 1)
        return "$scheme://$rest"
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
