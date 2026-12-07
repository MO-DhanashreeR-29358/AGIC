package com.mosl.mobile.coredata.util.interceptors

import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Writes every API call (URL, method, headers, request body, response code,
 * response headers, response body, time taken, or the error if the call failed)
 * to the daily text file managed by [ApiFileLogger]:
 * Download/AGIC_Client_logs/API_Log_dd-MM-yyyy.txt
 */
@Singleton
class ApiFileLoggingInterceptor @Inject constructor(
    private val fileLogger: ApiFileLogger
) : Interceptor {

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!ApiFileLogger.enabled) return chain.proceed(request)

        val sb = StringBuilder()
        sb.append("==================== ").append(now()).append(" ====================\n")
        sb.append("URL     : ").append(request.url).append('\n')
        sb.append("Method  : ").append(request.method).append('\n')
        sb.append("Request Headers:\n").append(formatHeaders(request.headers))

        val requestBody = request.body
        sb.append("Request Body:\n")
        if (requestBody == null) {
            sb.append("  (no body)\n")
        } else if (requestBody.isOneShot() || requestBody.isDuplex()) {
            sb.append("  (body not logged: one-shot/duplex)\n")
        } else if (!isText(requestBody.contentType())) {
            sb.append("  (binary body, ").append(requestBody.contentLength()).append(" bytes, type ")
                .append(requestBody.contentType()).append(")\n")
        } else {
            val buffer = Buffer()
            requestBody.writeTo(buffer)
            sb.append("  ").append(buffer.readUtf8()).append('\n')
        }

        val startNs = System.nanoTime()
        val response: Response
        try {
            response = chain.proceed(request)
        } catch (e: Exception) {
            val tookMs = (System.nanoTime() - startNs) / 1_000_000
            sb.append("---- FAILED after ").append(tookMs).append(" ms ----\n")
            sb.append("Error   : ").append(e.javaClass.name).append(": ").append(e.message).append("\n\n")
            fileLogger.log(sb.toString())
            throw e
        }
        val tookMs = (System.nanoTime() - startNs) / 1_000_000

        sb.append("---- RESPONSE (").append(tookMs).append(" ms) ----\n")
        sb.append("Code    : ").append(response.code).append(' ').append(response.message).append('\n')
        sb.append("Response Headers:\n").append(formatHeaders(response.headers))
        sb.append("Response Body:\n")
        val responseBody = response.body
        if (responseBody == null) {
            sb.append("  (no body)\n")
        } else if (!isText(responseBody.contentType())) {
            sb.append("  (binary body, type ").append(responseBody.contentType()).append(")\n")
        } else {
            // peekBody reads a copy, so the app still receives the full response.
            sb.append("  ").append(response.peekBody(MAX_BODY_BYTES).string()).append('\n')
        }
        sb.append('\n')

        fileLogger.log(sb.toString())
        return response
    }

    private fun formatHeaders(headers: Headers): String {
        if (headers.size == 0) return "  (none)\n"
        val sb = StringBuilder()
        for (i in 0 until headers.size) {
            sb.append("  ").append(headers.name(i)).append(": ").append(headers.value(i)).append('\n')
        }
        return sb.toString()
    }

    /** Treat missing content type as text (most APIs here return JSON). */
    private fun isText(type: MediaType?): Boolean {
        if (type == null) return true
        val t = type.type.lowercase(Locale.US)
        val st = type.subtype.lowercase(Locale.US)
        return t == "text" || st.contains("json") || st.contains("xml") ||
                st.contains("x-www-form-urlencoded") || st.contains("javascript")
    }

    private fun now(): String =
        SimpleDateFormat("dd-MM-yyyy HH:mm:ss.SSS", Locale.US).format(Date())

    companion object {
        private const val MAX_BODY_BYTES = 1024L * 1024L // 1 MB per response body
    }
}
