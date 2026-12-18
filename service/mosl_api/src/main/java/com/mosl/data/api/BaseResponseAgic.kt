package com.mosl.data.api

import com.google.gson.annotations.SerializedName
import com.mosl.data.api.token.TokenConstants

data class BaseResponseAgic<T>(
    @SerializedName("Message") private val msg: String?,
    @JvmField @SerializedName("Response") val success: String?,
    @JvmField @SerializedName("IsActive") val isActive: String?,
    @JvmField @SerializedName("Data") val data: T?,
    @JvmField @SerializedName("PDFLink") val pdf: String? = null,
    @JvmField @SerializedName("notificationPending") val notificationPending: Int,
    @JvmField @SerializedName("feedbackPending") val feedbackPending: Boolean,
    /**
     * JWT. Returned by GetClientDetails (login), and by any API whose IsTokenExpired is "Y"
     * (the new token to use from the next call). Sent as a header on every other API.
     */
    @JvmField @SerializedName(TokenConstants.KEY_TOKEN) val token: String? = null,
    /**
     * "Y" when the token sent with this request has expired; Token then carries the new token.
     * Default "N" (TokenConstants.IS_TOKEN_EXPIRED_DEFAULT). Gson may leave it null when the API
     * omits it, so read it through [hasTokenExpired].
     */
    @JvmField @SerializedName(TokenConstants.KEY_IS_TOKEN_EXPIRED)
    val isTokenExpired: String? = TokenConstants.IS_TOKEN_EXPIRED_DEFAULT
) {
    /** True when IsTokenExpired is "Y". A missing/null flag counts as the default "N". */
    val hasTokenExpired: Boolean
        get() = (isTokenExpired ?: TokenConstants.IS_TOKEN_EXPIRED_DEFAULT)
            .equals(TokenConstants.IS_TOKEN_EXPIRED_YES, ignoreCase = true)

    val isSuccessful: Boolean
        get() = success == "true" && data != null

    val message: String
        get() = msg ?: "An Error Occurred"

    inline fun onSuccess(action: (data: T) -> Unit) {
        if (success == "true" && data != null) action(data)
    }

    val IsActive: Boolean
        get() = isActive == "Y"

    val IsSucess: Boolean
        get() = success.equals("true", ignoreCase = true)


}