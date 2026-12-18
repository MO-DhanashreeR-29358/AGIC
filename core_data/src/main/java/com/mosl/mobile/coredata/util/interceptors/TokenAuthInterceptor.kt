package com.mosl.mobile.coredata.util.interceptors

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.mosl.data.api.AGICApi
import com.mosl.data.api.token.TokenConstants
import com.mosl.mobile.appuser.token.AuthTokenManager
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.io.IOException
import java.io.InputStreamReader
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 1. Adds the saved token as a header to every API except GetClientDetails (login).
 * 2. Reads IsTokenExpired / Token from every API response envelope. When IsTokenExpired is "Y",
 *    the globally stored token is replaced with that response's Token, so the NEXT API call is
 *    sent with the new token. The current response is returned to the caller unchanged.
 *
 * Must be added BEFORE EncryptionInterceptor so it sees the plain request and the decrypted response.
 */
@Singleton
class TokenAuthInterceptor @Inject constructor(
    private val tokenManager: AuthTokenManager
) : Interceptor {

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val endpoint = original.url.pathSegments.lastOrNull().orEmpty()

        // GetClientDetails (login) goes out without a token; it returns the first token itself.
        if (EXCLUDED_ENDPOINTS.any { it.equals(endpoint, ignoreCase = true) }) {
            return chain.proceed(original)
        }

        // Not logged in yet / no token saved: send as-is.
        val request = if (tokenManager.hasToken()) original.withToken(tokenManager.token) else original
        val response = chain.proceed(request)

        updateTokenIfExpired(response, endpoint)
        return response
    }

    /** If the response says IsTokenExpired = "Y", store its Token globally for the next calls. */
    private fun updateTokenIfExpired(response: Response, endpoint: String) {
        val flags = readTokenFlags(response) ?: return
        val isExpired = (flags.isTokenExpired ?: TokenConstants.IS_TOKEN_EXPIRED_DEFAULT)
            .equals(TokenConstants.IS_TOKEN_EXPIRED_YES, ignoreCase = true)
        if (!isExpired) return

        val newToken = flags.token
        if (newToken.isNullOrBlank()) {
            Timber.w("%s: IsTokenExpired=Y but no Token in response; keeping the old token", endpoint)
            return
        }
        if (newToken != tokenManager.token) {
            tokenManager.updateToken(newToken)
            Timber.i("%s: token expired, new token saved for the next API calls", endpoint)
        }
    }

    /**
     * Streams the top-level fields of the response JSON without consuming the body (peek), so the
     * caller still receives it. Data is skipped, not parsed. Returns null if the body is not a JSON object.
     */
    private fun readTokenFlags(response: Response): TokenFlags? {
        val body = response.body ?: return null
        return try {
            JsonReader(InputStreamReader(body.source().peek().inputStream(), Charsets.UTF_8)).use { reader ->
                if (reader.peek() != JsonToken.BEGIN_OBJECT) return null
                var isTokenExpired: String? = null
                var token: String? = null
                reader.beginObject()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    when {
                        name.equals(TokenConstants.KEY_IS_TOKEN_EXPIRED, ignoreCase = true) -> isTokenExpired = reader.nextStringOrNull()
                        name.equals(TokenConstants.KEY_TOKEN, ignoreCase = true) -> token = reader.nextStringOrNull()
                        else -> reader.skipValue()
                    }
                }
                TokenFlags(isTokenExpired, token)
            }
        } catch (e: Exception) {
            // Not JSON (e.g. an error page) or malformed: nothing to update.
            null
        }
    }

    private fun JsonReader.nextStringOrNull(): String? = when (peek()) {
        JsonToken.NULL -> { nextNull(); null }
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> { skipValue(); null }
    }

    private fun Request.withToken(token: String): Request =
        newBuilder().header(TokenConstants.TOKEN_HEADER, TokenConstants.TOKEN_PREFIX + token).build()

    private data class TokenFlags(val isTokenExpired: String?, val token: String?)

    companion object {
        private val EXCLUDED_ENDPOINTS = listOf(AGICApi.GET_CLIENT_DETAILS)
    }
}
