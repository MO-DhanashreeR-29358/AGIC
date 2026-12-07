package com.mosl.data.api.token

import com.google.gson.annotations.SerializedName

/** Request body of getRefreshToken. */
data class RefreshTokenRequest(
    @JvmField @SerializedName("userid") val userId: String,
    @JvmField @SerializedName("oldtoken") val oldToken: String
)
