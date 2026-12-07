package com.mosl.data.api.token

import com.google.gson.annotations.SerializedName

/**
 * Response of getRefreshToken: userid + refreshtoken (+ IsExpiredOn once the API sends it).
 * Alternate names make the parsing tolerant to the casing the backend finally uses.
 */
data class RefreshTokenResponse(
    @JvmField
    @SerializedName(value = "userid", alternate = ["UserId", "UserID", "userId", "client_id"])
    val userId: String? = null,
    @JvmField
    @SerializedName(value = "refreshtoken", alternate = ["RefreshToken", "refreshToken", "Token", "token"])
    val refreshToken: String? = null,
    @JvmField
    @SerializedName(value = "IsExpiredOn", alternate = ["isExpiredOn", "isexpiredon", "ExpiredOn"])
    val isExpiredOn: String? = null
)
