# Re-enable API request encryption and response decryption

- Branch: `feature_rm_view_dev_local_artifacts`
- Date: 2026-12-07

## 1. The problem

API traffic was being sent and received as **plain JSON**. AES encryption of request bodies and decryption of response bodies had been switched off for an earlier requirement.

## 2. Where it was disabled

Two build-type copies of the same interceptor:

- `core_data/src/debug/java/com/mosl/mobile/coredata/interceptor/EncryptionInterceptor.kt`
- `core_data/src/release/java/com/mosl/mobile/coredata/interceptor/EncryptionInterceptor.kt`

In both files:

1. The original `intercept()` (encrypt request, then decrypt response) was commented out with `/* ... */`.
2. A replacement `intercept()` sent the request **unchanged**, read the response **unchanged**, and only updated the cache-date preferences.
3. The **release** file also:
   - had the `toRequestBody` import removed, which the encryption step needs;
   - printed full request and response bodies, including headers, with `Log.i("API_REQUEST"/"API_RESPONSE", ...)` in **release** builds.

The interceptor is still registered in the OkHttp clients, so **no Dagger/module change was needed**:

- `core_data/src/main/java/com/mosl/mobile/coredata/DataModule.kt`: `provideOkHttpClient` and `provideInternalAPIOkHttpClient` (release)
- `core_data/src/debug/java/com/mosl/mobile/coredata/DebugDataModule.kt`: same two providers (debug)

## 3. How encryption works (`AESEncryptor`)

File: `core_data/src/main/java/com/mosl/mobile/coredata/util/encryptor/AESEncryptor.kt` (package `com.mosl.shared.Encryptor`). **Not changed.**

- Algorithm: `AES/CBC/PKCS5Padding`
- `encrypt(String): String`: AES-encrypts the text and returns Base64 without line breaks. Returns `""` on failure.
- `decrypt(String): ByteArray?`: removes `\n`, `\r`, `Output` and `:` from the server text, Base64-decodes it and AES-decrypts it. Returns `null` on failure.

## 4. Changes made (step by step)

The same flow was restored in **both** interceptor files.

### Step 1: Restore the import (release file)

```kotlin
import okhttp3.RequestBody.Companion.toRequestBody
```

### Step 2: Encrypt the request body

```kotlin
var isEncrypted = false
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

Only requests that have a body (POST) are encrypted. GET requests without a body go through unchanged, as in the original code.

### Step 3: Keep the cache-date logic

The code that reads the response `Date` header and:

- sets `scheduleDate`, `corporateScheduleDate`, `notificationDate` and `bytesDate` for `GetScheduleAPI`, `GetCorporateSchedule`, `NotificationHistory` and `GetbyteDetails`
- deletes stale `scheduleData` / `corporateScheduleData`

works exactly as before. It was moved into a private `updateCacheDates()` function so `intercept()` is easier to read.

### Step 4: Decrypt the response body

```kotlin
val responseBody = response.body
if (!isEncrypted || responseBody == null) return response

val rawBody = responseBody.string()
val decrypted = try { encryptor.decrypt(rawBody) } catch (e: Exception) { null }
val newBody = decrypted?.toResponseBody(jsonMediaType)
    ?: rawBody.toResponseBody(jsonMediaType)
return response.newBuilder().body(newBody).build()
```

### Step 5: Fix a bug in the old fallback (improvement over the original code)

In the original code, when decryption failed (returned `null` or threw), it did `return response`. By then `response.body.string()` had already been read, and an OkHttp body can be read **only once**, so Retrofit would fail with `IllegalStateException: closed`.

The new code keeps the raw text (`rawBody`). If decryption fails, for example because the server returned a plain-text error page, it builds a new body from that text, so the app still receives the server's real response.

### Step 6: Logging

- **Release:** all `Log.i` calls that printed request/response bodies and headers were **removed**. Release builds no longer write API data to Logcat.
- **Debug:** logs under the tag `EncryptionInterceptor`:
  - `REQUEST <method> <url>` with the **plain-text** body before encryption
  - `RESPONSE <code> <url>` with the **decrypted** body
  - a **warning** `Could not decrypt, passing raw body: ...` if decryption fails

## 5. Interceptor order and what each log shows (debug)

`DebugDataModule.kt` order for the internal API client:
`HeaderInterceptor` → `HttpLoggingInterceptor` → **`EncryptionInterceptor`** → `HttpLoggingInterceptor` → network

- The first `HttpLoggingInterceptor` (before encryption) shows the **plain** request and the **decrypted** response.
- The second `HttpLoggingInterceptor` (after encryption) shows the **encrypted** request and the **encrypted** response. This is expected now.
- To read the plain JSON, filter Logcat by the tag `EncryptionInterceptor`.

## 6. Verification

- [x] `:core_data:compileDebugKotlin` and `:core_data:compileReleaseKotlin` build successfully (with JDK 17).
- [ ] Confirm with the backend team that the API endpoints used by this app expect **encrypted** requests and send **encrypted** responses. If the server still runs in plain-text mode, POST requests will fail.
- [ ] Run the debug build. In Logcat (tag `EncryptionInterceptor`), check for `Decrypted body:` lines and no `Could not decrypt` warnings.
- [ ] Test login, schedule, corporate schedule, notifications and bytes screens end to end.
- [ ] Run the release build and check that no API bodies appear in Logcat.

## 7. Build note

On this branch, Gradle must run with **JDK 17**. With Android Studio's bundled JDK 21, `:mosl_api:compileKotlin` fails with `Unknown Kotlin JVM target: 21`, because the Kotlin version used here does not support JVM target 21. From the command line:

```powershell
$env:JAVA_HOME = "C:\Users\dhanashreeraskar\.jdks\ms-17.0.20"
.\gradlew.bat assembleDebug
```

In Android Studio: **Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK → 17**.
