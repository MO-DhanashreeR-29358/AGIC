package com.mosl.mobile.coredata.util.interceptors

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mosl.data.api.AGICApi
import com.mosl.data.api.token.RefreshTokenRequest
import com.mosl.data.api.token.RefreshTokenResponse
import com.mosl.mobile.appuser.token.AuthTokenManager
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import timber.log.Timber
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 1. Adds the saved token as a header to every API except GetClientDetails (login) and getRefreshToken.
 * 2. If IsExpiredOn is known and already passed, refreshes the token before sending the request.
 * 3. If the API responds "token has expired" (HTTP 401 or Message containing token + expired):
 *      - calls getRefreshToken(userid, oldtoken) -> (userid, refreshtoken)
 *      - replaces the old token with the refresh token (AuthTokenManager)
 *      - replays the SAME request with the new token inside this same call, so the caller
 *        (repository / ViewModel / UI) just receives the successful response - it never has to
 *        retry the failed API itself.
 *
 * Must be added BEFORE EncryptionInterceptor so it sees the plain request and the decrypted
 * response, and so the refresh call / replayed call get encrypted by the downstream interceptors.
 */
@Singleton
class TokenAuthInterceptor @Inject constructor(
    private val tokenManager: AuthTokenManager,
    private val gson: Gson
) : Interceptor {

    /** Serialises refreshes so parallel calls failing together trigger only one getRefreshToken. */
    private val refreshLock = Any()

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val endpoint = original.url.pathSegments.lastOrNull().orEmpty()

        // GetClientDetails (and the refresh call itself) go out without a token.
        if (EXCLUDED_ENDPOINTS.any { it.equals(endpoint, ignoreCase = true) }) {
            return chain.proceed(original)
        }

        // Not logged in yet / no token saved: send as-is.
        if (!tokenManager.hasToken()) {
            return chain.proceed(original)
        }

        // Proactive refresh when IsExpiredOn (once the API sends it) has already passed.
        if (tokenManager.isTokenExpired()) {
            refreshToken(chain, original, tokenManager.token)
        }

        val tokenUsed = tokenManager.token
        val response = chain.proceed(original.withToken(tokenUsed))

        // Peek (copy) the body so the caller still gets it if the token is fine.
        val bodyText = peekBodyText(response)
        if (!isTokenExpiredResponse(response.code, bodyText)) {
            return response
        }

        Timber.w("Token expired for %s, calling %s", endpoint, AGICApi.GET_REFRESH_TOKEN)
        val contentType = response.body?.contentType()
        response.close() // must be closed before the chain can proceed again

        val newToken = refreshToken(chain, original, tokenUsed)
        if (newToken.isNullOrEmpty()) {
            // Refresh failed: hand back the original "token expired" response unchanged.
            return response.newBuilder()
                .body(bodyText.orEmpty().toResponseBody(contentType))
                .build()
        }

        // Replay the stuck API with the refreshed token.
        return chain.proceed(original.withToken(newToken))
    }

    /**
     * Calls getRefreshToken and stores the result. Returns the token to use, or null on failure.
     * If another thread already refreshed while we were waiting, its token is reused.
     */
    private fun refreshToken(chain: Interceptor.Chain, original: Request, failedToken: String): String? {
        synchronized(refreshLock) {
            val current = tokenManager.token
            if (current.isNotEmpty() && current != failedToken && !tokenManager.isTokenExpired()) {
                return current
            }

            val userId = tokenManager.userId
            if (userId.isEmpty() || failedToken.isEmpty()) return null

            val url = original.url.newBuilder()
                .setPathSegment(original.url.pathSize - 1, AGICApi.GET_REFRESH_TOKEN)
                .query(null)
                .build()
            val body = gson.toJson(RefreshTokenRequest(userId = userId, oldToken = failedToken))
                .toRequestBody(JSON_MEDIA_TYPE)
            val refreshRequest = Request.Builder()
                .url(url)
                .post(body)
                .header("Content-Type", "application/json;charset=utf-8")
                .build()

            return try {
                chain.proceed(refreshRequest).use { refreshResponse ->
                    val text = refreshResponse.body?.string().orEmpty()
                    if (!refreshResponse.isSuccessful) {
                        Timber.e("getRefreshToken failed: HTTP %d", refreshResponse.code)
                        return null
                    }
                    val parsed = parseRefreshResponse(text)
                    val newToken = parsed?.refreshToken
                    if (newToken.isNullOrEmpty()) {
                        Timber.e("getRefreshToken returned no refreshtoken")
                        null
                    } else {
                        // Replace old token with the refresh token globally.
                        tokenManager.updateToken(newToken, parsed.isExpiredOn)
                        newToken
                    }
                }
            } catch (e: Exception) {
                if (e is IOException) Timber.e(e, "getRefreshToken network error")
                else Timber.e(e, "getRefreshToken parse error")
                null
            }
        }
    }

    /** Supports both a bare {userid, refreshtoken} body and the usual {Response, Message, Data:{...}} envelope. */
    private fun parseRefreshResponse(text: String): RefreshTokenResponse? {
        if (text.isBlank()) return null
        val root = JsonParser.parseString(text)
        if (!root.isJsonObject) return null
        val obj = root.asJsonObject
        val responseFlag = obj.getIgnoreCase("Response")
        if (responseFlag != null && responseFlag.equals("false", ignoreCase = true)) return null
        val dataElement = obj.get("Data")
        val payload: JsonObject = if (dataElement != null && dataElement.isJsonObject) dataElement.asJsonObject else obj
        val parsed = gson.fromJson(payload, RefreshTokenResponse::class.java)
        // IsExpiredOn / Token may also sit at the envelope level.
        return parsed.copy(
            refreshToken = parsed.refreshToken ?: obj.getIgnoreCase("refreshtoken") ?: obj.getIgnoreCase("Token"),
            isExpiredOn = parsed.isExpiredOn ?: obj.getIgnoreCase("IsExpiredOn")
        )
    }

    private fun isTokenExpiredResponse(code: Int, bodyText: String?): Boolean {
        if (code == 401) return true
        val message = extractMessage(bodyText)?.lowercase(Locale.US) ?: return false
        return message.contains("token") && message.contains("expire")
    }

    /** Reads only the Message field so normal data that happens to contain these words is not matched. */
    private fun extractMessage(bodyText: String?): String? {
        if (bodyText.isNullOrBlank()) return null
        return try {
            val element = JsonParser.parseString(bodyText)
            when {
                element.isJsonObject -> element.asJsonObject.getIgnoreCase("Message")
                element.isJsonPrimitive -> element.asString
                else -> null
            }
        } catch (e: Exception) {
            // Not JSON (e.g. plain-text error). Only consider short bodies.
            bodyText.takeIf { it.length <= 500 }
        }
    }

    private fun peekBodyText(response: Response): String? = try {
        response.peekBody(MAX_PEEK_BYTES).string()
    } catch (e: Exception) {
        null
    }

    private fun JsonObject.getIgnoreCase(key: String): String? {
        val entry = entrySet().firstOrNull { it.key.equals(key, ignoreCase = true) } ?: return null
        val value = entry.value
        return if (value != null && value.isJsonPrimitive) value.asString else null
    }

    private fun Request.withToken(token: String): Request =
        newBuilder().header(TOKEN_HEADER, TOKEN_PREFIX + token).build()

    companion object {
        /** Header used to send the token. Change here if the backend expects a different header. */
        const val TOKEN_HEADER = "Authorization"
        const val TOKEN_PREFIX = "Bearer "

        private val EXCLUDED_ENDPOINTS = listOf(AGICApi.GET_CLIENT_DETAILS, AGICApi.GET_REFRESH_TOKEN)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()
        private const val MAX_PEEK_BYTES = 1024L * 1024L
    }
}
