package com.mosl.mobile.appuser.token

import android.content.SharedPreferences
import com.mosl.mobile.appuser.UserPreference
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single global holder of the auth token, its expiry (IsExpiredOn) and the user id used to refresh it.
 * Values are kept in memory for fast access from the OkHttp interceptor and persisted in
 * SharedPreferences so they survive an app restart.
 */
@Singleton
class AuthTokenManager @Inject constructor(
    @UserPreference private val prefs: SharedPreferences
) {

    @Volatile
    var token: String = prefs.getString(KEY_TOKEN, "") ?: ""
        private set

    /** Raw IsExpiredOn value as sent by the API (may be empty until the API starts sending it). */
    @Volatile
    var isExpiredOn: String = prefs.getString(KEY_EXPIRED_ON, "") ?: ""
        private set

    @Volatile
    var userId: String = prefs.getString(KEY_USER_ID, "") ?: ""
        private set

    fun hasToken(): Boolean = token.isNotEmpty()

    /** Called after a successful login (GetClientDetails). */
    @Synchronized
    fun saveSession(userId: String, token: String?, isExpiredOn: String?) {
        this.userId = userId
        this.token = token.orEmpty()
        this.isExpiredOn = isExpiredOn.orEmpty()
        prefs.edit()
            .putString(KEY_USER_ID, this.userId)
            .putString(KEY_TOKEN, this.token)
            .putString(KEY_EXPIRED_ON, this.isExpiredOn)
            .apply()
    }

    /** Called after getRefreshToken: the refresh token replaces the old token. */
    @Synchronized
    fun updateToken(newToken: String, isExpiredOn: String?) {
        this.token = newToken
        // The old expiry belongs to the old token, so it is cleared when the refresh API sends none;
        // the server's "token expired" response still triggers the next refresh.
        this.isExpiredOn = isExpiredOn.orEmpty()
        prefs.edit()
            .putString(KEY_TOKEN, this.token)
            .putString(KEY_EXPIRED_ON, this.isExpiredOn)
            .apply()
    }

    /**
     * True only when IsExpiredOn is known and already passed. If IsExpiredOn is empty or in an
     * unknown format this returns false and we rely on the server's "token expired" response.
     */
    fun isTokenExpired(now: Date = Date()): Boolean {
        val expiry = parseExpiry(isExpiredOn) ?: return false
        return !now.before(expiry)
    }

    @Synchronized
    fun clear() {
        token = ""
        isExpiredOn = ""
        userId = ""
        prefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_EXPIRED_ON)
            .remove(KEY_USER_ID)
            .apply()
    }

    companion object {
        private const val KEY_TOKEN = "auth_token"
        private const val KEY_EXPIRED_ON = "auth_token_is_expired_on"
        private const val KEY_USER_ID = "auth_token_user_id"

        /** Formats tried, in order, when parsing IsExpiredOn. Add the final API format here if different. */
        private val EXPIRY_FORMATS = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss.SSS",
            "yyyy-MM-dd HH:mm:ss",
            "dd-MM-yyyy HH:mm:ss",
            "dd/MM/yyyy HH:mm:ss",
            "MM/dd/yyyy hh:mm:ss a",
            "MM/dd/yyyy HH:mm:ss"
        )

        fun parseExpiry(value: String?): Date? {
            val v = value?.trim().orEmpty()
            if (v.isEmpty()) return null
            for (pattern in EXPIRY_FORMATS) {
                try {
                    val format = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                    return format.parse(v) ?: continue
                } catch (_: ParseException) {
                } catch (_: IllegalArgumentException) {
                }
            }
            return null
        }
    }
}
