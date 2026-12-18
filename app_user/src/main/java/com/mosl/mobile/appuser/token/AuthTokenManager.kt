package com.mosl.mobile.appuser.token

import android.content.SharedPreferences
import com.mosl.mobile.appuser.UserPreference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single global holder of the auth token.
 * The value is kept in memory for fast access from the OkHttp interceptor and persisted in
 * SharedPreferences so it survives an app restart.
 *
 * - Login (GetClientDetails) saves the Token via [saveSession].
 * - When any API responds with IsTokenExpired = "Y", TokenAuthInterceptor calls [updateToken]
 *   with that response's Token, so the next API call is sent with the new token.
 */
@Singleton
class AuthTokenManager @Inject constructor(
    @UserPreference private val prefs: SharedPreferences
) {

    @Volatile
    var token: String = prefs.getString(KEY_TOKEN, "") ?: ""
        private set

    fun hasToken(): Boolean = token.isNotEmpty()

    /** Called after a successful login (GetClientDetails). */
    @Synchronized
    fun saveSession(token: String?) {
        this.token = token.orEmpty()
        prefs.edit()
            .putString(KEY_TOKEN, this.token)
            .apply()
    }

    /** Replaces the globally stored token with the new Token from a response whose IsTokenExpired was "Y". */
    @Synchronized
    fun updateToken(newToken: String) {
        this.token = newToken
        prefs.edit()
            .putString(KEY_TOKEN, this.token)
            .apply()
    }

    @Synchronized
    fun clear() {
        token = ""
        prefs.edit()
            .remove(KEY_TOKEN)
            .apply()
    }

    companion object {
        private const val KEY_TOKEN = "auth_token"
    }
}
