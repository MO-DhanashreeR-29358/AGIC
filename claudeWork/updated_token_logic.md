# Updated token logic: `IsTokenExpired` + `Token` flag in every API response

Date: 2026-12-18

This replaces the **refresh-token** flow described in `claudeWork/token_implementation.md` (section "Auth token: save on login, send on every API, refresh on expiry"). That flow, which called `getRefreshToken` and replayed the failed API, has been removed. The rest of that file (certificate pins, encryption) still applies.

## 1. New requirement

1. Revert the token-expiry implementation, without touching the earlier code (login token save, header, encryption).
2. Every API response carries two `String` flags: `IsTokenExpired` and `Token`. `IsTokenExpired` defaults to `'N'`, and that default is defined in one place.
3. Save `Token` globally. (`IsExpiredOn` was dropped later; see section 8.)
4. Send the token as a header on every API except `GetClientDetails`.
5. If any API responds with `IsTokenExpired = "Y"`, replace the globally stored token with that response's `Token`. The **next** API call is sent with the new token. The current API is **not** called again.

## 2. Verifying the API responses

All `AGICApi` calls use the same response envelope, `BaseResponseAgic`:

```json
{ "Response": "true", "Message": "", "Data": { ... }, "IsActive": null,
  "Token": "eyJ...", "IsTokenExpired": "N" }
```

| API | Retrofit return type | Envelope |
|---|---|---|
| `GetClientDetails` (login) | `BaseResponseAgic<LoginInfoResponse>` | returned whole |
| `GetBroucherDetails` | `BaseResponseAgic<List<NewsLetterResponseItem>>` | returned whole |
| `GetScheduleAPI` | `BaseResponseAgic<List<ScheduleResponseItem>>` | returned whole |
| `GetCorporateSchedule` | `BaseResponseAgic<List<CorporateScheduleResponseDayItem>>` | returned whole |
| `GetClientIDOver` | `OverviewResponseData` | unwrapped by `MOSLResponseWrapper` |
| `GetbyteDetails` | `List<BytesInfoResponse>` | unwrapped |
| `GetPanelDetails` | `PanelDataResponse` | unwrapped |
| `GetTokenForClient` | `FcmTokenResponse` | unwrapped |
| `TokenDeregistration` | `FcmTokenResponse` | unwrapped |
| `NotificationHistory` | `List<NotificationResponseItem>` | unwrapped |
| `GetFeedbackQuestions` | `List<FeedbackResponseItem>` | unwrapped |
| `SubmitFeedback` | `String` | unwrapped |
| `QMS2API/api/Login/authorize` (`demoLogin`) | `UserResponse` | demo API on another backend, not used |

`MOSLResponseWrapper` parses every response as `BaseResponseAgic<T>` and, for APIs whose return type is not already `BaseResponseAgic`, hands only `Data` to the caller. Two consequences:

- Adding the flags **once** to `BaseResponseAgic` covers every API.
- For the "unwrapped" APIs, the repositories never see the top-level fields. So the token update is done in an **OkHttp interceptor**, which sees every response before Retrofit unwraps it. No repository, ViewModel or screen needed a change.

## 3. Flow after this change

```
Login (GetClientDetails, no token header)
   └─ save Token → AuthTokenManager (memory + SharedPreferences)

Any other API
   └─ TokenAuthInterceptor
        ├─ add header  Authorization: Bearer <stored token>
        ├─ send request, get (decrypted) response
        ├─ read top-level IsTokenExpired / Token (peek: body not consumed)
        ├─ IsTokenExpired == "Y" and Token not empty?
        │     └─ AuthTokenManager.updateToken(Token)   → next API uses the new token
        └─ return the response unchanged to the caller

Logout
   └─ UserManagerImpl.doLogout() → AuthTokenManager.clear()
```

## 4. Changes, step by step

### Step 1: Revert the refresh-token implementation

| File | Change |
|---|---|
| `service/mosl_api/src/main/java/com/mosl/data/api/token/RefreshTokenRequest.kt` | **Deleted** |
| `service/mosl_api/src/main/java/com/mosl/data/api/token/RefreshTokenResponse.kt` | **Deleted** |
| `service/mosl_api/src/main/java/com/mosl/data/api/AGICApi.kt` | Removed `GET_REFRESH_TOKEN = "getRefreshToken"`. `GET_CLIENT_DETAILS` is kept (used to skip the token header). |
| `app_user/src/main/java/com/mosl/mobile/appuser/token/AuthTokenManager.kt` | Removed `userId` (only used as the `getRefreshToken` parameter), `isTokenExpired()`, `parseExpiry()` and `EXPIRY_FORMATS` (proactive refresh based on the `IsExpiredOn` date). |
| `core_data/src/main/java/com/mosl/mobile/coredata/util/interceptors/TokenAuthInterceptor.kt` | Removed the refresh call, the replay of the failed request, the HTTP 401 / `Message` "token expired" detection, the proactive refresh, the refresh lock and the `Gson` dependency. |
| `app_user/src/main/java/com/mosl/mobile/appuser/login/LoginRepositoryImpl.kt` | `saveSession(...)` no longer passes `userId`. |

**Kept unchanged** (earlier work): `Token` / `IsActive` handling in login, `User.isActive`, the token header, `AuthTokenManager.clear()` on logout, encryption/decryption, certificate pins, API file logging.

### Step 2: One global place for the flag values

New file: `service/mosl_api/src/main/java/com/mosl/data/api/token/TokenConstants.kt`

```kotlin
object TokenConstants {
    const val IS_TOKEN_EXPIRED_DEFAULT = "N"   // default when the API does not send the flag
    const val IS_TOKEN_EXPIRED_YES = "Y"       // token expired → use Token from this response

    const val KEY_IS_TOKEN_EXPIRED = "IsTokenExpired"
    const val KEY_TOKEN = "Token"

    const val TOKEN_HEADER = "Authorization"
    const val TOKEN_PREFIX = "Bearer "
}
```

Change a value here and it applies to the model, the interceptor and the header for every API. (The header name and prefix moved here from `TokenAuthInterceptor`.)

### Step 3: Add `IsTokenExpired` and `Token` to every API response

File: `service/mosl_api/src/main/java/com/mosl/data/api/BaseResponseAgic.kt`

```kotlin
@JvmField @SerializedName(TokenConstants.KEY_TOKEN) val token: String? = null,
@JvmField @SerializedName(TokenConstants.KEY_IS_TOKEN_EXPIRED)
val isTokenExpired: String? = TokenConstants.IS_TOKEN_EXPIRED_DEFAULT

val hasTokenExpired: Boolean
    get() = (isTokenExpired ?: TokenConstants.IS_TOKEN_EXPIRED_DEFAULT)
        .equals(TokenConstants.IS_TOKEN_EXPIRED_YES, ignoreCase = true)
```

`Token` already existed (added for login). Because `BaseResponseAgic` is the envelope of every API (section 2), this covers all of them.

Why `String?` and the `hasTokenExpired` helper: Gson builds Kotlin data classes without calling the constructor, so a Kotlin default value is **not** applied when the field is missing from the JSON. The field would be `null`, not `"N"`. `hasTokenExpired` treats `null` as the default `"N"`, so it is always safe to read.

### Step 4: Save `Token` globally

File: `app_user/src/main/java/com/mosl/mobile/appuser/token/AuthTokenManager.kt` (`@Singleton`)

| Member | Purpose |
|---|---|
| `token` | In memory (`@Volatile`) for the interceptor; saved in the `@UserPreference` SharedPreferences so they survive an app restart. |
| `saveSession(token)` | Called by `LoginRepositoryImpl` after a successful `GetClientDetails`. |
| `updateToken(newToken)` | Called by `TokenAuthInterceptor` when a response has `IsTokenExpired = "Y"`. Replaces the stored token. |
| `clear()` | Called on logout. |

The server's `IsTokenExpired` flag alone decides expiry.

### Step 5: Send the token on every API except `GetClientDetails`

`TokenAuthInterceptor.intercept()`:

```kotlin
if (EXCLUDED_ENDPOINTS.any { it.equals(endpoint, ignoreCase = true) }) {   // GetClientDetails
    return chain.proceed(original)
}
val request = if (tokenManager.hasToken()) original.withToken(tokenManager.token) else original
```

The header is `Authorization: Bearer <token>` (from `TokenConstants`). The interceptor is registered in `DataModule.kt` (release) and `DebugDataModule.kt` (debug), **before** `EncryptionInterceptor`, so it works on the plain request and the decrypted response. Only the comment there was updated.

### Step 6: Token expiry: replace the token when `IsTokenExpired = "Y"`

After `chain.proceed(request)`, `updateTokenIfExpired(response, endpoint)` runs:

1. `readTokenFlags()` opens the body with `body.source().peek()`, a non-consuming read, so Retrofit still receives the full body. It streams the JSON with Gson's `JsonReader`, reads only the top-level `IsTokenExpired` and `Token` (key names matched case-insensitively), and skips `Data` without parsing it.
2. A missing or `null` `IsTokenExpired` counts as `TokenConstants.IS_TOKEN_EXPIRED_DEFAULT` (`"N"`). Nothing happens.
3. If it equals `"Y"` (case-insensitive) and `Token` is not empty and differs from the stored one: `tokenManager.updateToken(Token)`. The next API call is sent with this new token.
4. If it is `"Y"` but `Token` is empty, the old token is kept and a warning is logged.
5. If the body is not JSON (for example an HTML error page), nothing is updated.
6. The response is always returned **unchanged**. The API that reported expiry is not called again.

## 5. Interceptor order (unchanged)

Debug: `HeaderInterceptor` → **`TokenAuthInterceptor`** → `HttpLoggingInterceptor` → `EncryptionInterceptor` → `HttpLoggingInterceptor` → `ApiFileLoggingInterceptor` → network

Release: `HeaderInterceptor` → **`TokenAuthInterceptor`** → `EncryptionInterceptor` → `ApiFileLoggingInterceptor` → network

## 6. Build

Build with JDK 17:

```powershell
$env:JAVA_HOME = "C:\Users\dhanashreeraskar\.jdks\ms-17.0.20"
.\gradlew.bat :app:compileProductionDebugKotlin :app:compileProductionReleaseKotlin
```

## 7. Verification

- [x] `:app:compileProductionDebugKotlin` and `:app:compileProductionReleaseKotlin` build successfully (Dagger graph resolves).
- [ ] Confirm with the backend team:
  - [ ] Exact key names and casing (`IsTokenExpired`, `Token`); casing is matched case-insensitively anyway.
  - [ ] Header name and format (`Authorization: Bearer <token>`). Change in `TokenConstants` if different.
  - [ ] Whether the API that reports `IsTokenExpired = "Y"` still returns valid `Data`. The app shows that response as it is and does not call that API again.
- [ ] Log in. In the API log file, check that later calls carry the `Authorization` header and `GetClientDetails` does not.
- [ ] With a backend-forced expiry, check that one response has `IsTokenExpired: "Y"` with a new `Token`, Logcat shows `token expired, new token saved for the next API calls`, and the next API call sends the new token.
- [ ] Kill and reopen the app after a token update. The new token should still be used (it is saved in SharedPreferences).
- [ ] Log out and check the saved token is cleared.

## 8. Update (2026-12-18): `IsExpiredOn` removed

Expiry is now decided only by `IsTokenExpired`, so the date-time field `IsExpiredOn` is no longer needed. Removed:

| File | Change |
|---|---|
| `service/mosl_api/.../token/TokenConstants.kt` | Removed `KEY_IS_EXPIRED_ON = "IsExpiredOn"`. |
| `service/mosl_api/.../BaseResponseAgic.kt` | Removed the `isExpiredOn` field. |
| `app_user/.../token/AuthTokenManager.kt` | Removed the `isExpiredOn` property and its SharedPreferences key `auth_token_is_expired_on`. `saveSession(token)` and `updateToken(newToken)` now take only the token. |
| `app_user/.../login/LoginRepositoryImpl.kt` | Login saves only `Token`: `authTokenManager.saveSession(token = response.token)`. |
| `core_data/.../interceptors/TokenAuthInterceptor.kt` | No longer reads `IsExpiredOn` from the response; reads only `IsTokenExpired` and `Token`. |
| `service/mosl_api/.../AGICApi.kt` | Comment updated. |

If the API still sends `IsExpiredOn`, it is simply ignored. `:app:compileProductionDebugKotlin` and `:app:compileProductionReleaseKotlin` build successfully after this change.
