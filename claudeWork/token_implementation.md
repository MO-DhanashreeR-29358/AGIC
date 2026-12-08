# Re-enable API request encryption and response decryption

- App: **Volunteer** (package `com.mosl.mobile.volunteer`)
- Branch: `feature_dev_volunteer_local_artifacts_updated`
- Date: 2026-12-08

## 1. The problem

API traffic was being sent and received as **plain JSON**. AES encryption of request bodies and decryption of response bodies had been switched off for an earlier requirement.

## 2. Where it was disabled

Two build-type copies of the same interceptor:

- `core_data/src/debug/java/com/mosl/mobile/volunteer/coredata/interceptor/EncryptionInterceptor.kt`
- `core_data/src/release/java/com/mosl/mobile/volunteer/coredata/interceptor/EncryptionInterceptor.kt`

In both files:

1. The original `intercept()` (encrypt request, then decrypt response) was commented out with `/* ... */`.
2. A replacement `intercept()` sent the request **unchanged**, read the response **unchanged**, and only updated the cache-date preferences.
3. The **release** file also printed full request bodies, headers and response bodies with `Log.i("API_REQUEST"/"API_RESPONSE", ...)` in **release** builds.

The interceptor is still registered in the OkHttp clients, so **no Dagger/module change was needed**:

- `core_data/src/main/java/com/mosl/mobile/volunteer/coredata/DataModule.kt`: `provideOkHttpClient` and `provideInternalAPIOkHttpClient` (release)
- `core_data/src/debug/java/com/mosl/mobile/volunteer/coredata/DebugDataModule.kt`: same two providers (debug)

## 3. How encryption works (`AESEncryptor`)

File: `core_data/src/main/java/com/mosl/mobile/volunteer/coredata/util/encryptor/AESEncryptor.kt` (package `com.mosl.shared.Encryptor`). **Not changed.**

- Algorithm: `AES/CBC/PKCS5Padding`
- `encrypt(String): String`: AES-encrypts the text and returns Base64 without line breaks. Returns `""` on failure.
- `decrypt(String): ByteArray?`: removes `\n`, `\r`, `Output` and `:` from the server text, Base64-decodes it and AES-decrypts it. Returns `null` on failure.

## 4. Changes made (step by step)

The same flow was restored in **both** interceptor files.

### Step 1: Remove the pass-through code

Deleted the commented-out old block and the plain-text `intercept()`. The old version is still in git history.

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

## 5. Interceptor order and what each log shows

Debug (`DebugDataModule.kt`), internal API client:
`HeaderInterceptor` → `HttpLoggingInterceptor` → **`EncryptionInterceptor`** → `HttpLoggingInterceptor` → `ApiFileLoggingInterceptor` → network

Release (`DataModule.kt`):
`HeaderInterceptor` → **`EncryptionInterceptor`** → `ApiFileLoggingInterceptor` → network

- Interceptors **before** `EncryptionInterceptor` see the **plain** request and the **decrypted** response.
- Interceptors **after** it, including the second `HttpLoggingInterceptor` and **`ApiFileLoggingInterceptor` (the daily API log file)**, see the **encrypted** request and the **encrypted** response. This is expected now.
- To read plain JSON in debug, filter Logcat by the tag `EncryptionInterceptor`.
- If the API log file should hold plain JSON instead, move `.addInterceptor(apiFileLoggingInterceptor)` **above** `.addInterceptor(encryptionInterceptor)` in both modules. That would write unencrypted API data to a file on the device, so decide this with the security requirements in mind.

## 6. Verification

- [x] `:core_data:compileDebugKotlin` and `:core_data:compileReleaseKotlin` build successfully (JDK 17, Gradle 8.5).
- [ ] Confirm with the backend team that the volunteer API endpoints expect **encrypted** requests and send **encrypted** responses. If the server still runs in plain-text mode, POST requests will fail.
- [ ] Run the debug build. In Logcat (tag `EncryptionInterceptor`), check for `Decrypted body:` lines and no `Could not decrypt` warnings.
- [ ] Test login and the main volunteer screens end to end.
- [ ] Run the release build and check that no API bodies appear in Logcat.

## 7. Build notes for this branch

- Use **JDK 17**. Android Studio's bundled JDK 21 can fail with `Unknown Kotlin JVM target: 21`.
- `gradle/wrapper/gradle-wrapper.jar` is **not in the working folder** (it is not tracked in git, on this branch or on `master`), so `gradlew.bat` fails with `ClassNotFoundException: org.gradle.wrapper.GradleWrapperMain`. Android Studio builds are not affected. For command-line builds, either regenerate the wrapper with `gradle wrapper --gradle-version 8.5`, or run the cached Gradle 8.5 directly:

  ```powershell
  $env:JAVA_HOME = "C:\Users\dhanashreeraskar\.jdks\ms-17.0.20"
  & (Get-ChildItem "$env:USERPROFILE\.gradle\wrapper\dists\gradle-8.5-bin\*\gradle-8.5\bin\gradle.bat").FullName assembleDebug
  ```
