package com.mosl.data.api.token

/**
 * Single place for every token-related constant. Change a value here and it applies to all APIs.
 */
object TokenConstants {

    /** Default value of IsTokenExpired when the API does not send it. */
    const val IS_TOKEN_EXPIRED_DEFAULT = "N"

    /** IsTokenExpired value meaning "token expired, use the new Token from this response". */
    const val IS_TOKEN_EXPIRED_YES = "Y"

    /** JSON key names of the token flags in the API response envelope. */
    const val KEY_IS_TOKEN_EXPIRED = "IsTokenExpired"
    const val KEY_TOKEN = "Token"

    /** Header used to send the token on every API except GetClientDetails. */
    const val TOKEN_HEADER = "Authorization"
    const val TOKEN_PREFIX = "Bearer "
}
