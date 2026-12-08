package com.mosl.mobile.volunteer.coredata.interceptor

import android.util.Log
import com.mosl.app.core.prefs.StringPreference
import com.mosl.mobile.volunteer.annotations.*
import com.mosl.shared.AppDateFormats
import com.mosl.shared.Encryptor.AESEncryptor
import com.mosl.shared.util.getFormatedDate
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import javax.inject.Inject

/**
 * Encrypts every request body with AES before it is sent, and decrypts the response body
 * before it reaches Retrofit. Debug build: also logs the plain-text (decrypted) bodies to Logcat.
 */
class EncryptionInterceptor @Inject constructor(
    val encryptor: AESEncryptor,
    @LastScheduleDate
    val scheduleDate: StringPreference,
    @LastCorporateScheduleDate
    val corporateScheduleDate: StringPreference,
    @LastNotificationDate
    val notificationDate: StringPreference,
    @LastBytesDate
    val bytesDate: StringPreference,
    @ScheduleData
    val scheduleData: StringPreference,
    @CorporateScheduleData
    val corporateScheduleData: StringPreference
) : Interceptor {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaTypeOrNull()

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        val last = request.url.pathSegments.last()

        // 1. Encrypt the request body (only requests that have a body, e.g. POST)
        var isEncrypted = false
        val oldBody = request.body
        if (oldBody != null) {
            val buffer = Buffer()
            oldBody.writeTo(buffer)
            val plainBody = buffer.readUtf8()
            Log.i(TAG, "REQUEST ${request.method} ${request.url}\nPlain body: $plainBody")
            val encryptedBody = encryptor.encrypt(plainBody)
            request = request.newBuilder()
                .method(request.method, encryptedBody.toRequestBody(jsonMediaType))
                .build()
            isEncrypted = true
        } else {
            Log.i(TAG, "REQUEST ${request.method} ${request.url} | No body")
        }

        val response = chain.proceed(request)

        // 2. Update cache-date preferences from the response "Date" header
        updateCacheDates(response, last)

        // 3. Decrypt the response body
        val responseBody = response.body
        if (!isEncrypted || responseBody == null) return response

        // The body can be read only once, so keep the raw text for the fallback
        val rawBody = responseBody.string()
        val decrypted = try {
            encryptor.decrypt(rawBody)
        } catch (e: Exception) {
            null
        }
        if (decrypted != null) {
            Log.i(TAG, "RESPONSE ${response.code} ${request.url}\nDecrypted body: ${String(decrypted)}")
        } else {
            Log.w(TAG, "RESPONSE ${response.code} ${request.url}\nCould not decrypt, passing raw body: $rawBody")
        }
        val newBody = decrypted?.toResponseBody(jsonMediaType)
            ?: rawBody.toResponseBody(jsonMediaType) // not encrypted (e.g. error page): pass as-is
        return response.newBuilder().body(newBody).build()
    }

    private fun updateCacheDates(response: Response, last: String) {
        val headerDate = response.header("Date") ?: ""
        if (scheduleDate.get().isNotEmpty()) {
            val formatedScheduleDate = getFormatedDate(scheduleDate.get(), AppDateFormats.DF_JSON_DATE_12, AppDateFormats.DF_JSON_DATE_13)
            if (headerDate.contains(formatedScheduleDate) && scheduleData.isSet) scheduleData.delete()
        }
        if (corporateScheduleDate.get().isNotEmpty()) {
            val formatedCorpScheduleDate = getFormatedDate(corporateScheduleDate.get(), AppDateFormats.DF_JSON_DATE_12, AppDateFormats.DF_JSON_DATE_13)
            if (headerDate.contains(formatedCorpScheduleDate) && corporateScheduleData.isSet) corporateScheduleData.delete()
        }
        if (response.code == 200 && last.contains("GetScheduleAPI")) scheduleDate.set(headerDate)
        if (response.code == 200 && last.contains("GetbyteDetails")) bytesDate.set(headerDate)
        if (response.code == 200 && last.contains("GetCorporateSchedule")) corporateScheduleDate.set(headerDate)
        if (response.code == 200 && last.contains("NotificationHistory")) notificationDate.set(headerDate)
    }

    companion object {
        private const val TAG = "EncryptionInterceptor"
    }
}
