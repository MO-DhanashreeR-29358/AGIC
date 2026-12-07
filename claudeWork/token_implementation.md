# Fix: `SSLHandshakeException: Pin verification failed`

Date: 2026-12-04

## 1. The problem

Every API call to `https://agic.motilaloswal.com/...` failed with this error before any data was sent:

```
javax.net.ssl.SSLHandshakeException: Pin verification failed
Caused by: java.security.cert.CertificateException: Pin verification failed
    at android.security.net.config.NetworkSecurityTrustManager.checkPins(...)
```

`ApiFileLoggingInterceptor` shows up in the stack trace only because the request passes through it. It did not cause the error.

## 2. What certificate pinning is

The app stores SHA-256 hashes ("pins") of the server certificate's public keys. During the TLS handshake, Android hashes every certificate in the chain the server sends. The connection is allowed only if at least one hash matches a stored pin. This protects against man-in-the-middle attacks, but it also means that when the server's certificate changes to new keys, the app must be updated.

This project pins in two places:

| Place | Checked by | Applies to |
|---|---|---|
| `app/src/main/res/xml/network_security_config.xml` | Android OS (`NetworkSecurityTrustManager`) | All build flavors, `motilaloswal.com` and all subdomains |
| `app/src/production/java/com/mosl/mobile/CertPinProviderImpl.kt` | OkHttp `CertificatePinner` | Production flavor only, `*.motilaloswal.com` |

## 3. Root cause

The certificate on `agic.motilaloswal.com` was renewed onto a new GlobalSign chain. The chain the server sends now:

| Certificate | Expires | SHA-256 SPKI pin |
|---|---|---|
| Leaf: `www.motilaloswalalt.com` | 29-Apr-2027 | `SLgnT63FUEWVfgJD/wmKaP4bWPJdJS59VWpcdG+8hBs=` |
| Intermediate: GlobalSign GCC R46 OV TLS CA 2025 | 23-Jun-2029 | `nZ4QsWxivBcuuFkI8dXgfa0Pb2o1sjZ8hKx6h+729xw=` |
| Root: GlobalSign Root R46 | 20-Mar-2046 | `rn+WLLnmp9v3uDP7GPqbcaiRdd+UnCMrap73yz3yu/w=` |

None of these hashes was in the app's pin lists, so Android rejected the handshake.

### How the pins were computed

1. Connected to `agic.motilaloswal.com:443` and downloaded the certificate chain.
2. Extracted each certificate's public key (SubjectPublicKeyInfo) in DER format with OpenSSL.
3. Took the SHA-256 hash and Base64-encoded it.

The equivalent OpenSSL command for one certificate:

```bash
openssl x509 -in cert.pem -pubkey -noout \
  | openssl pkey -pubin -outform der \
  | openssl dgst -sha256 -binary \
  | openssl enc -base64
```

## 4. Changes made

### Step 1: `app/src/main/res/xml/network_security_config.xml`

Added two pins to the existing `<pin-set>`. The old pins stay in the list.

```xml
<!-- New chain (Dec 2026): GlobalSign GCC R46 OV TLS CA 2025 (intermediate) -->
<pin digest="SHA-256">nZ4QsWxivBcuuFkI8dXgfa0Pb2o1sjZ8hKx6h+729xw=</pin>
<!-- New chain (Dec 2026): GlobalSign Root R46 (backup) -->
<pin digest="SHA-256">rn+WLLnmp9v3uDP7GPqbcaiRdd+UnCMrap73yz3yu/w=</pin>
```

This fixes the error in the stack trace, which comes from the OS-level check.

### Step 2: `app/src/production/java/com/mosl/mobile/CertPinProviderImpl.kt`

Added the same two pins to the `*.motilaloswal.com` entry of the OkHttp `CertificatePinner`:

```kotlin
.add("*.motilaloswal.com",
    "sha256/zUIraRNo+4JoAYA7ROeWjARtIoN4rIEbCpfCRQT6N6A=",
    "sha256/r/mIkG3eEpVdm+u/ko/cwxzOMo1bk4TyHIlByibiA5E=",
    // New chain (Dec 2026): GlobalSign GCC R46 OV TLS CA 2025 (intermediate)
    "sha256/nZ4QsWxivBcuuFkI8dXgfa0Pb2o1sjZ8hKx6h+729xw=",
    // New chain (Dec 2026): GlobalSign Root R46 (backup)
    "sha256/rn+WLLnmp9v3uDP7GPqbcaiRdd+UnCMrap73yz3yu/w=")
```

Without this step, production builds would pass the OS check from step 1 and then fail at OkHttp's own pin check.

## 5. Design choices

- **Pinned the intermediate and root, not the leaf.** The leaf certificate expires in April 2027 and will probably get a new key when it is renewed. The intermediate (valid until 2029) and the root (valid until 2046) change much less often, so the app keeps working through routine renewals.
- **Kept the old pins.** Any server still on the old certificate, and the transition period, keep working. Remove the old pins once all servers are confirmed on the new chain.
- **Two pins per location.** The root works as a backup pin: if GlobalSign issues a new intermediate under the same root, the app still connects.

## 6. Verification checklist

- [ ] Confirm the new hashes with the backend or infra team. They were captured from one network connection; a network with SSL inspection could show different values.
- [ ] Build and run the **internal/debug** flavor. API calls should succeed with no `Pin verification failed`.
- [ ] Build and run the **production** flavor. API calls should succeed.
- [ ] Before the leaf certificate expires (29-Apr-2027), check whether the chain changed again.

### Correction to step 2 (added 2026-12-04)

The OkHttp `CertificatePinner` from `CertPinProviderImpl` **is not active right now**. In `core_data/src/main/java/com/mosl/mobile/coredata/DataModule.kt`, `createOkHttpClient()` has the line `builder.certificatePinner(pinner)` commented out. The pins added in step 2 are therefore ready but have no effect until that line is enabled again. Pinning is currently enforced only by `network_security_config.xml` (step 1).

---

# Re-enable API request encryption and response decryption

Date: 2026-12-04

## 1. The problem

API traffic was being sent and received as **plain JSON**. AES encryption of request bodies and decryption of response bodies had been switched off.

## 2. Where it was disabled

Commit `199d99d` (16-Apr-2026, "Client app : resolve issue of production debug varient") changed both build-type versions of the interceptor:

- `core_data/src/debug/java/com/mosl/mobile/coredata/interceptor/EncryptionInterceptor.kt`
- `core_data/src/release/java/com/mosl/mobile/coredata/interceptor/EncryptionInterceptor.kt`

In both files:

1. The original `intercept()` (encrypt request, then decrypt response) was wrapped in `/* ... */`.
2. A new `intercept()` was added that sent the request **unchanged**, read the response **unchanged**, and only logged bodies and updated the cache-date preferences.
3. In the release file, the `toRequestBody` import was removed, and `Log.i` calls printed full request/response bodies in **release** builds.

The interceptor is still registered in the OkHttp clients (`DataModule.kt` and `DebugDataModule.kt`), so no Dagger or module change was needed. Only the logic inside the interceptor had to change.

## 3. How encryption works (`AESEncryptor`)

File: `core_data/src/main/java/com/mosl/mobile/coredata/util/encryptor/AESEncryptor.kt` (package `com.mosl.shared.Encryptor`)

- Algorithm: `AES/CBC/PKCS5Padding`
- `encrypt(String): String`: AES-encrypts the text and returns it as Base64 without line breaks. Returns `""` on failure.
- `decrypt(String): ByteArray?`: strips `\n`, `\r`, `Output` and `:` from the server text, Base64-decodes it and AES-decrypts it. Returns `null` on failure.

This class was not changed.

## 4. Changes made

The same flow was restored in **both** files (debug and release):

### Step 1: Restore the import

Added back `import okhttp3.RequestBody.Companion.toRequestBody` in the release file (needed to build the encrypted request body).

### Step 2: Encrypt the request body

```kotlin
val oldBody = request.body
if (oldBody != null) {
    val buffer = Buffer()
    oldBody.writeTo(buffer)
    val encryptedBody = encryptor.encrypt(buffer.readUtf8())
    request = request.newBuilder()
        .method(request.method, encryptedBody.toRequestBody(jsonMediaType))
        .build()
    isEncrypted = true
}
```

Only requests with a body (POST) are encrypted. GET requests without a body go through unchanged, as in the original code.

### Step 3: Keep the cache-date logic

The code that reads the response `Date` header and updates `scheduleDate`, `corporateScheduleDate`, `notificationDate` and `bytesDate`, and clears stale `scheduleData` / `corporateScheduleData`, is kept as it was. It was moved into a private `updateCacheDates()` function so `intercept()` is easier to read.

### Step 4: Decrypt the response body

```kotlin
val rawBody = responseBody.string()
val decrypted = try { encryptor.decrypt(rawBody) } catch (e: Exception) { null }
val newBody = decrypted?.toResponseBody(jsonMediaType)
    ?: rawBody.toResponseBody(jsonMediaType)
return response.newBuilder().body(newBody).build()
```

### Step 5: Fix a bug in the old fallback (improvement over the original code)

In the original code, when decryption failed (returned `null` or threw), it did `return response`. By then `response.body.string()` had already been read, and an OkHttp body can be read **only once**. Retrofit would then fail with `IllegalStateException: closed`.

The new code keeps the raw text (`rawBody`). If decryption fails, for example because the server returned a plain-text error page, it builds a new body from that raw text, so the app still receives the server's real response.

### Step 6: Logging

- **Release:** all `Log.i` calls that printed request/response bodies were **removed**. Release builds no longer write API data to Logcat.
- **Debug:** logs the **plain-text** request body before encryption and the **decrypted** response body after decryption (tag `EncryptionInterceptor`). If decryption fails, it logs a warning with the raw body.

## 5. Interceptor order and what each log shows

In `DebugDataModule.kt` the order is: `HeaderInterceptor` → `HttpLoggingInterceptor` → **`EncryptionInterceptor`** → `HttpLoggingInterceptor` → `ApiFileLoggingInterceptor` → network.

- The first `HttpLoggingInterceptor` (before encryption) shows **plain** request bodies.
- The second `HttpLoggingInterceptor` and `ApiFileLoggingInterceptor` (after encryption) show the **encrypted** request and the **encrypted** response. This is expected now.
- To read the plain JSON in debug, filter Logcat by the tag `EncryptionInterceptor`.

## 6. Verification

- [x] `:core_data:compileDebugKotlin` and `:core_data:compileReleaseKotlin` build successfully.
- [ ] Confirm with the backend team that the API endpoints (UAT `ConfMobileAPI_UAT` and production `AGIC_MobileAPI`) expect **encrypted** requests and send **encrypted** responses. If the server still runs in plain-text mode, POST requests will fail.
- [ ] Run the debug build. In Logcat (tag `EncryptionInterceptor`), check for `Decrypted body:` lines and no `Could not decrypt` warnings.
- [ ] Test login, schedule, corporate schedule, notifications and bytes screens end to end.
- [ ] Run the release build and check that no API bodies appear in Logcat.

---

# Auth token: save on login, send on every API, refresh on expiry

Date: 2026-12-04

## 1. The problem

The login API `GetClientDetails` (`https://agic.motilaloswal.com/AGIC_MobileAPI/api/GetClientDetails`) now returns a token:

```json
{
  "Response": "true",
  "Message": "",
  "Data": { "client_id": "32799", "fund_id": "372", "client_name": "...", "...": "..." },
  "IsActive": null,
  "Token": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...."
}
```

`IsActive` and `Token` were not handled. The requirements:

1. Handle `IsActive` and `Token` in user login.
2. Prepare for `IsExpiredOn`, a date-time field the API will add later.
3. Save the token and `IsExpiredOn` globally.
4. Send the token as a header on every API except `GetClientDetails`.
5. If an API responds that the token has expired, call `getRefreshToken` with `userid` and `oldtoken`. It returns `userid` and `refreshtoken`.
6. Replace the old token with the refresh token and call the failed API again with it, automatically. The screen that made the call must not have to retry.

## 2. Why `Token` and `IsActive` were lost

- All `AGICApi` calls use one OkHttp client (`@InternalAPIClient`). Its interceptors run in this order: `HeaderInterceptor` → `EncryptionInterceptor` (encrypt request, decrypt response) → `ApiFileLoggingInterceptor` → network.
- Retrofit then passes every response through `core_data/src/main/java/com/mosl/mobile/coredata/MOSLResponseWrapper.java`. It parses the `{Response, Message, Data, ...}` wrapper (`BaseResponseAgic`) and returns **only `Data`**. Everything at the top level, including `Token`, `IsActive` and `IsExpiredOn`, is thrown away.
- `userLogin` was declared as `Observable<LoginInfoResponse>`, so it only ever received `Data`.
- `MOSLResponseWrapper` skips the unwrapping when the declared return type is already `BaseResponseAgic<T>`. The fix in step 2 uses this.

## 3. New flow

```
Login (GetClientDetails, no token header)
   └─ save Token, IsExpiredOn, client_id  → AuthTokenManager (memory + SharedPreferences)

Any other API
   └─ TokenAuthInterceptor
        ├─ IsExpiredOn known and already passed? → getRefreshToken first
        ├─ add header  Authorization: Bearer <token>
        ├─ send request
        ├─ response = HTTP 401, or Message contains "token" + "expire"?
        │     ├─ getRefreshToken {userid, oldtoken} → {userid, refreshtoken}
        │     ├─ AuthTokenManager.updateToken(refreshtoken)   (old token replaced)
        │     └─ send the SAME request again with the new token → return that response
        └─ otherwise return the response as it is

Logout
   └─ UserManagerImpl.doLogout() → AuthTokenManager.clear()
```

## 4. Changes made

### Step 1: Add `Token` and `IsExpiredOn` to the response wrapper

File: `service/mosl_api/src/main/java/com/mosl/data/api/BaseResponseAgic.kt`

```kotlin
@JvmField @SerializedName("IsActive") val isActive: String?,   // was String; the API sends null
...
@JvmField @SerializedName("Token") val token: String? = null,
@JvmField @SerializedName("IsExpiredOn") val isExpiredOn: String? = null
```

The `IsActive` getter was changed from `isActive.equals("Y")` to `isActive == "Y"` so it handles `null` safely. Existing users of `IsActive` (the newsletter / brochure API) are not affected.

`IsExpiredOn` is mapped now, so it starts working as soon as the API sends it. No app change is needed then.

### Step 2: Login API returns the full wrapper

File: `service/mosl_api/src/main/java/com/mosl/data/api/AGICApi.kt`

```kotlin
@POST(GET_CLIENT_DETAILS)
fun userLogin(@Body request: LoginInfoRequest): Observable<BaseResponseAgic<LoginInfoResponse>>

companion object {
    const val GET_CLIENT_DETAILS = "GetClientDetails"   // called without the token header
    const val GET_REFRESH_TOKEN = "getRefreshToken"     // called by TokenAuthInterceptor
}
```

Because the return type is `BaseResponseAgic<...>`, `MOSLResponseWrapper` no longer unwraps it, so the login code can read `Token`, `IsActive` and `IsExpiredOn`.

File: `service/mock_data/src/main/java/com/mosl/mobile/mock_data/MockMoslApiServiceImpl.kt`: updated the `userLogin` signature to match the interface.

### Step 3: Refresh-token request and response models

New files in `service/mosl_api/src/main/java/com/mosl/data/api/token/`:

`RefreshTokenRequest.kt`
```kotlin
data class RefreshTokenRequest(
    @JvmField @SerializedName("userid") val userId: String,
    @JvmField @SerializedName("oldtoken") val oldToken: String
)
```

`RefreshTokenResponse.kt`: `userid`, `refreshtoken` and `IsExpiredOn`. Gson `alternate` names are set (`UserId`, `RefreshToken`, `Token`, ...), so parsing works whichever casing the backend uses.

### Step 4: Global token store `AuthTokenManager`

New file: `app_user/src/main/java/com/mosl/mobile/appuser/token/AuthTokenManager.kt` (`@Singleton`)

| Member | Purpose |
|---|---|
| `token`, `isExpiredOn`, `userId` | Held in memory (`@Volatile`) for fast access from the interceptor; saved in the `@UserPreference` SharedPreferences so they survive an app restart. |
| `saveSession(userId, token, isExpiredOn)` | Called after a successful login. |
| `updateToken(newToken, isExpiredOn)` | Called after `getRefreshToken`. Replaces the old token. |
| `isTokenExpired()` | `true` only when `IsExpiredOn` is known and already passed. If it is empty or in an unknown format, returns `false` and the app relies on the server's "token expired" response. |
| `clear()` | Called on logout. |
| `parseExpiry()` | Tries several common date-time formats (`yyyy-MM-dd'T'HH:mm:ss`, with or without milliseconds and time zone, `yyyy-MM-dd HH:mm:ss`, `dd-MM-yyyy HH:mm:ss`, `MM/dd/yyyy hh:mm:ss a`, ...). Add the final API format to `EXPIRY_FORMATS` if it is different. |

### Step 5: Save the token on login

File: `app_user/src/main/java/com/mosl/mobile/appuser/login/LoginRepositoryImpl.kt`

```kotlin
return agicApi.userLogin(loginInfoRequest).map { response ->
    val data = response.data
    if (!response.isSuccessful || data == null) {
        throw ServiceFailureException(response.message)   // same error the wrapper used to throw
    }
    authTokenManager.saveSession(
        userId = data.clientId,
        token = response.token,
        isExpiredOn = response.isExpiredOn
    )
    data.saveLoginResponse(response.isActive)
}
```

- `AuthTokenManager` is injected into the constructor.
- The success check that `MOSLResponseWrapper` used to do is now done here, so a failed login still shows the server's `Message`.
- `client_id` is saved as the `userid` used later for `getRefreshToken`.

### Step 6: Store `IsActive` on the user

- `app_user/src/main/java/com/mosl/mobile/appuser/model/User.kt`: new field `@JvmField val isActive: String? = null`. It is nullable with a default, so a `User` cached by an older app version still loads from SharedPreferences.
- `app_user/src/main/java/com/mosl/mobile/appuser/model/LoginMapper.kt`: `mapToLoginResponse(isActive: String? = null)` passes it to `User`.

Login is **not** blocked based on `IsActive`, because the API currently sends `null`.

### Step 7: Clear the token on logout

File: `app_user/src/main/java/com/mosl/mobile/appuser/login/UserManagerImpl.kt`

`AuthTokenManager` is injected, and `doLogout()` now also calls `authTokenManager.clear()`. The logout API (`TokenDeregistration`) runs before `doLogout()`, so it is still sent with the token.

### Step 8: `TokenAuthInterceptor` (header, expiry check, refresh, replay)

New file: `core_data/src/main/java/com/mosl/mobile/coredata/util/interceptors/TokenAuthInterceptor.kt` (`@Singleton`)

1. **Skip list:** `GetClientDetails` and `getRefreshToken` are sent without a token. If no token is saved (not logged in yet), the request is sent as it is.
2. **Early refresh:** if `IsExpiredOn` is known and already passed, the token is refreshed before the request is sent.
3. **Add header:** `Authorization: Bearer <token>`.
4. **Detect expiry:** the response is treated as "token expired" when:
   - the HTTP code is `401`, or
   - the JSON `Message` field contains both `token` and `expire` (case-insensitive). Only `Message` is checked, so normal data that happens to contain these words does not match. A short non-JSON body (500 characters or less) is also checked.

   The body is read with `peekBody` (a copy), so the caller still receives it when the token is fine.
5. **Refresh:** the expired response is closed, then `getRefreshToken` is called:
   - URL: the same base URL with the last path segment replaced, e.g. `.../AGIC_MobileAPI/api/getRefreshToken`
   - Body: `{"userid": "<client_id>", "oldtoken": "<expired token>"}`
   - It is sent through `chain.proceed(...)`, so it is encrypted and logged like every other API.
   - The response is read whether it comes as plain `{userid, refreshtoken}` or inside the usual `{Response, Message, Data:{...}}` wrapper. If `Response` is `"false"`, the refresh counts as failed.
6. **Replace and replay:** `AuthTokenManager.updateToken(refreshtoken, IsExpiredOn)` replaces the old token everywhere. The **same** original request is then sent again with the new token, and that response is returned. The repository, ViewModel and screen only see the final successful response and never retry the API themselves.
7. **Several APIs expiring at once:** refreshes run inside a `synchronized` block. If another call already refreshed the token while this one was waiting, the new token is reused and `getRefreshToken` is not called again.
8. **Refresh failure:** if `getRefreshToken` fails (network error, non-2xx, no `refreshtoken`), the original "token expired" response is returned unchanged, so the screen shows its normal error.

Constants you may need to change once the backend confirms:

```kotlin
const val TOKEN_HEADER = "Authorization"
const val TOKEN_PREFIX = "Bearer "
```

### Step 9: Register the interceptor

Files: `core_data/src/main/java/com/mosl/mobile/coredata/DataModule.kt` (release) and `core_data/src/debug/java/com/mosl/mobile/coredata/DebugDataModule.kt` (debug), inside `provideInternalAPIOkHttpClient`:

```kotlin
.addInterceptor(headerInterceptor)
.addInterceptor(tokenAuthInterceptor)    // new: BEFORE encryption
.addInterceptor(encryptionInterceptor)
...
```

It must come **before** `EncryptionInterceptor`:

- It sees the **plain** request and the **decrypted** response, so it can read `Message`.
- The `getRefreshToken` call and the replayed request both pass through `EncryptionInterceptor` again, so they are encrypted automatically.
- The logging interceptors after it record every attempt (original call, refresh call, replay).

## 5. Interceptor order after this change

Debug (`DebugDataModule.kt`):

`HeaderInterceptor` → **`TokenAuthInterceptor`** → `HttpLoggingInterceptor` → `EncryptionInterceptor` → `HttpLoggingInterceptor` → `ApiFileLoggingInterceptor` → network

Release (`DataModule.kt`):

`HeaderInterceptor` → **`TokenAuthInterceptor`** → `EncryptionInterceptor` → `ApiFileLoggingInterceptor` → network

## 6. Design choices

- **Interceptor instead of changing each API call.** One place handles the header, expiry and retry for every current and future `AGICApi` method.
- **Replay inside the same call.** The screen never needs retry logic. It gets either the successful response or the original error.
- **Refresh through `chain.proceed`, not a second Retrofit client.** This reuses encryption, logging and timeouts without the risk of the interceptor calling itself.
- **Both `401` and `Message` text are checked**, because the backend's exact "expired" signal is not confirmed yet.
- **`getRefreshToken` is sent without the token header**, because it carries the old token in its body.

## 7. Build note

Build with **JDK 17** (`C:\Users\dhanashreeraskar\.jdks\ms-17.0.20`). Android Studio's bundled JDK 21 fails at kapt in this project with `IllegalAccessError ... com.sun.tools.javac.main`.

```powershell
$env:JAVA_HOME = "C:\Users\dhanashreeraskar\.jdks\ms-17.0.20"
.\gradlew.bat :app:compileProductionDebugKotlin :app:compileProductionReleaseKotlin
```

## 8. Verification

- [x] `:core_data:compileDebugKotlin`, `:core_data:compileReleaseKotlin`, `:mock_data:compileDebugKotlin` build successfully.
- [x] `:app:compileProductionDebugKotlin` and `:app:compileProductionReleaseKotlin` build successfully (Dagger graph resolves).
- [ ] Confirm with the backend team:
  - [ ] Header name and format (`Authorization: Bearer <token>`).
  - [ ] How an expired token is reported (HTTP 401, or the exact `Message` text).
  - [ ] `getRefreshToken` URL casing and field names (`userid`, `oldtoken` → `userid`, `refreshtoken`), and whether it is wrapped in `Data`.
  - [ ] Whether `getRefreshToken` also needs the token header.
  - [ ] The date-time format of `IsExpiredOn`.
- [ ] Log in. In Logcat (tag `EncryptionInterceptor`) or the API log file, check that later API calls carry the `Authorization` header and `GetClientDetails` does not.
- [ ] Force an expired token (wait for expiry, or ask the backend for a short-lived token). Check the log shows: failed call → `getRefreshToken` → the same call again with the new token, and the screen loads normally.
- [ ] Open several screens at once with an expired token and check `getRefreshToken` is called only once.
- [ ] Log out and check the saved token is cleared.
- [ ] Users who logged in before this update have no saved token. Their calls go out without the header until they log in again.
