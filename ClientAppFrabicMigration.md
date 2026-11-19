# Client App: Fabric → Firebase Crashlytics Migration

> Branch: `feature_dev_client_local_artifact_updated` (Client app, `com.mosl.agicapp`)
> Date: 11 Nov 2026

This guide records every change made to move the Client app from the shut-down **Fabric Crashlytics** to **Firebase Crashlytics**. Use it as a checklist when you apply the same migration to the RM and Volunteer branches.

---

## 1. The Problem

Gradle sync failed with:

```
Could not GET 'https://maven.fabric.io/public/io/fabric/tools/gradle/1.31.0/gradle-1.31.0.jar'.
Received status code 403 from server: Forbidden
```

**Why it happens:**
- Google shut down Fabric in November 2020. Its Maven repository `https://maven.fabric.io/public` now permanently returns **403 Forbidden**.
- The project still loaded the Fabric Gradle plugin `io.fabric.tools:gradle:1.31.0` and the Fabric Crashlytics SDK `com.crashlytics.sdk.android:crashlytics:2.10.1` from that repository.
- It used to work only because the jars were already in the local Gradle cache (`~/.gradle/caches`). As soon as the cache no longer had them (cache cleaned, new machine, `--refresh-dependencies`), the sync failed.
- Re-syncing, "Invalidate Caches", or using a VPN **cannot** fix this. The server is closed for good.
- Fabric Crashlytics had already stopped accepting crash reports, so the old SDK wasn't reporting anything anyway.

**Fix:** replace Fabric with **Firebase Crashlytics**, which is hosted on Google's Maven repository. The app already uses Firebase (`google-services.json`, Messaging, Remote Config), so no new Firebase project setup is needed.

---

## 2. Summary of Changes

| # | File | Change |
|---|---|---|
| 1 | `buildSrc/src/main/java/androidDependencies.kt` | Removed the Fabric plugin and version. Added the Firebase Crashlytics Gradle plugin. Switched the SDK to `firebase-crashlytics` |
| 2 | `build.gradle` (root) | Removed the `maven.fabric.io` repo (×2) and the Fabric classpath. Added the Crashlytics classpath. Removed a duplicate `googleServices` line |
| 3 | `app/build.gradle` | `io.fabric` plugin → `com.google.firebase.crashlytics`. Replaced Fabric-only `ext` flags in the debug build type |
| 4 | `app/src/main/AndroidManifest.xml` | Removed the `io.fabric.ApiKey` meta-data |
| 5 | `app/proguard-crashlytics.pro` | Removed the Fabric (`com.crashlytics.**`) rules |
| 6 | `app/src/debug/java/com/mosl/mobile/MOSLApplicationImpl.kt` | `Fabric.with(...)` → `FirebaseCrashlytics.setCrashlyticsCollectionEnabled(...)` |
| 7 | `app/src/release/java/com/mosl/mobile/MoslApplicationImpl.kt` | Removed `Fabric.with(...)` and the Fabric imports |
| 8 | `app/src/release/java/com/mosl/mobile/CrashlyticsTree.java` | `Crashlytics.log/logException` → `FirebaseCrashlytics.log/recordException` |
| 9 | `app/src/release/java/com/mosl/mobile/CrashlyticsHelper.kt` | **Deleted**. It used Fabric Answers, which has no Firebase equivalent, and all its callers were commented out |

---

## 3. Step-by-Step Changes

### Step 1: `buildSrc/src/main/java/androidDependencies.kt`

All dependency coordinates live here, so start with this file.

**1a. Remove the Fabric version** in `object Versions`:
```kotlin
// REMOVED
const val fabric = "1.31.0"
```

**1b. Update the Crashlytics Gradle plugin version** in `object Versions`. The constant already existed but wasn't used. 2.9.9 supports AGP 8.x:
```kotlin
// BEFORE
const val firebaseCrashlytics = "2.9.1"
// AFTER
const val firebaseCrashlytics = "2.9.9"
```

**1c. Replace the plugin coordinate** in `object PluginsDependencies`:
```kotlin
// BEFORE
const val fabricPlugin = "io.fabric.tools:gradle:${Versions.fabric}"
// AFTER
const val firebaseCrashlyticsPlugin =
    "com.google.firebase:firebase-crashlytics-gradle:${Versions.firebaseCrashlytics}"
```

**1d. Replace the SDK** in `object FirebaseDependencies`:
```kotlin
// BEFORE
const val crashlytics = "com.crashlytics.sdk.android:crashlytics:2.10.1"
// AFTER
const val crashlytics = "com.google.firebase:firebase-crashlytics:18.3.7"
```
> `app/build.gradle` already has `implementation FirebaseDependencies.crashlytics`, so that line doesn't change.

---

### Step 2: Root `build.gradle`

**2a. Remove the Fabric repository.** It appears twice: once in `buildscript { repositories { } }` and once in `allprojects { repositories { } }`.
```groovy
// REMOVED (both places)
maven {
  url 'https://maven.fabric.io/public'
}
```

**2b. Replace the classpath** in `buildscript { dependencies { } }`. The duplicate `googleServices` line was also removed:
```groovy
// BEFORE
classpath PluginsDependencies.googleServices
classpath PluginsDependencies.fabricPlugin
classpath PluginsDependencies.googleServices

// AFTER
classpath PluginsDependencies.googleServices
classpath PluginsDependencies.firebaseCrashlyticsPlugin
```

---

### Step 3: `app/build.gradle`

**3a. Swap the plugin.** It must be applied after `com.google.gms.google-services`, which is already the case:
```groovy
// BEFORE
apply plugin: 'io.fabric'
// AFTER
apply plugin: 'com.google.firebase.crashlytics'
```

**3b. Debug build type.** `ext.enableCrashlytics` and `ext.alwaysUpdateBuildId` were Fabric-only flags. They are replaced by the Firebase equivalent, which skips uploading the mapping file for debug builds:
```groovy
// BEFORE
debug {
    applicationIdSuffix '.debug'
    multiDexEnabled true
    ext.alwaysUpdateBuildId = false
    ext.enableCrashlytics = false
    manifestPlaceholders = [crashlyticsEnabled: false]
}

// AFTER
debug {
    applicationIdSuffix '.debug'
    multiDexEnabled true
    firebaseCrashlytics {
        mappingFileUploadEnabled false
    }
    manifestPlaceholders = [crashlyticsEnabled: false]
}
```
> `manifestPlaceholders = [crashlyticsEnabled: ...]` stays as it is. Firebase Crashlytics still reads the `firebase_crashlytics_collection_enabled` manifest flag (debug = off, release = on).

---

### Step 4: `app/src/main/AndroidManifest.xml`

Firebase uses `google-services.json` instead of a Fabric API key, so the Fabric API key was removed:
```xml
<!-- REMOVED -->
<meta-data
    android:name="io.fabric.ApiKey"
    android:value="dda79f66330d41eeba7f4fcf83cfc3d519aaf942"/>
```
This was **kept**:
```xml
<meta-data
    android:name="firebase_crashlytics_collection_enabled"
    android:value="${crashlyticsEnabled}" />
```

---

### Step 5: `app/proguard-crashlytics.pro`

Removed the Fabric-specific rules and the old docs link. The rules Firebase recommends (keep annotations, source file/line numbers, and exception classes) were kept:
```proguard
# REMOVED
## https://docs.fabric.io/android/crashlytics/dex-and-proguard.html
-keep class com.crashlytics.** { *; }
-dontwarn com.crashlytics.**
```

---

### Step 6: Debug `MOSLApplicationImpl.kt`
`app/src/debug/java/com/mosl/mobile/MOSLApplicationImpl.kt`

```kotlin
// REMOVED imports
import com.crashlytics.android.Crashlytics
import com.crashlytics.android.core.CrashlyticsCore
import io.fabric.sdk.android.Fabric
// ADDED import
import com.google.firebase.crashlytics.FirebaseCrashlytics

// BEFORE
val core = CrashlyticsCore.Builder().disabled(BuildConfig.DEBUG).build()
Fabric.with(this, Crashlytics(), core)

// AFTER
FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(!BuildConfig.DEBUG)
```
Firebase Crashlytics initialises itself automatically through a ContentProvider, so there is nothing like `Fabric.with(...)`. The call above keeps the old behaviour of not reporting crashes from debug builds.

---

### Step 7: Release `MoslApplicationImpl.kt`
`app/src/release/java/com/mosl/mobile/MoslApplicationImpl.kt`

```kotlin
// REMOVED
import com.crashlytics.android.Crashlytics
import io.fabric.sdk.android.Fabric
...
Fabric.with(this, Crashlytics())
```
Nothing replaces it. Initialisation is automatic, and the `CrashlyticsTree` Timber tree that is planted still forwards logs (Step 8).

---

### Step 8: `CrashlyticsTree.java`
`app/src/release/java/com/mosl/mobile/CrashlyticsTree.java`

| Fabric (old) | Firebase (new) |
|---|---|
| `import com.crashlytics.android.Crashlytics;` | `import com.google.firebase.crashlytics.FirebaseCrashlytics;` |
| `Crashlytics.log(message)` | `FirebaseCrashlytics.getInstance().log(message)` |
| `Crashlytics.logException(t)` | `FirebaseCrashlytics.getInstance().recordException(t)` |

The filtering logic is unchanged: only WARN/ERROR are logged, and network, validation, and service exceptions are not reported.

---

### Step 9: Deleted `CrashlyticsHelper.kt`
`app/src/release/java/com/mosl/mobile/CrashlyticsHelper.kt`

This file wrapped **Fabric Answers** (`Answers.getInstance().logCustom(CustomEvent)`). Answers was shut down along with Fabric and has no Crashlytics equivalent. Its only callers were already commented out:
- `app/src/main/java/com/mosl/mobile/dashboard/ActivityNavigationHelper.kt` (`logActionFromAppShortcut`)
- `app/src/main/java/com/mosl/mobile/MOSLApplication.kt` (`LowMemory` event)

> If custom events are needed again, use **Firebase Analytics**: `FirebaseAnalytics.getInstance(context).logEvent("name", bundle)`, with dependency `com.google.firebase:firebase-analytics`.

---

## 4. Verification

After the changes, run:

```bash
./gradlew --refresh-dependencies :app:assembleProductionDebug :app:assembleProductionRelease
```

- `--refresh-dependencies` makes Gradle re-download everything, which proves nothing is still served from the old Fabric cache.
- Both **debug** and **release** must be built, because each has its own `MOSLApplicationImpl` (Steps 6–8).
- Use **JDK 17**: AGP 8.1 requires it. Android Studio's bundled JBR works (`C:\Program Files\Android\Android Studio\jbr`). The system `java` on this machine is Java 8, which will not work.

Check that no Fabric references remain:
```bash
grep -rn -i "fabric\|com\.crashlytics" --include=*.kt --include=*.java --include=*.gradle --include=*.xml --include=*.pro .
```
The only expected match is a code comment in `MoslApplicationImpl.kt`. Matches in `mosl_artifact/flashbar` are unrelated: "Flashbar" is a UI library.

**Result on this branch:** _see §6_

### Confirming crashes reach Firebase (manual, optional)
1. Install a **release** build. Debug builds have collection disabled.
2. Temporarily add `throw RuntimeException("Test Crash")` behind a button, run the app, let it crash, and reopen the app (reports are sent on the next launch).
3. Check **Firebase Console → Crashlytics** for the `com.mosl.agicapp` app. The first report can take a few minutes.
4. Remove the test crash.

---

## 5. Applying This to Other Branches (RM / Volunteer)

The RM branch (`feature_rm_view_dev_local_artifacts`) and the Volunteer branches have the **same Fabric setup**, so repeat Steps 1–9. Differences to watch for:
- The package path differs. For example, the RM app uses `app/src/debug/java/com/mosl/mobile/rm/MOSLApplicationImpl.kt` and `app/src/release/java/com/mosl/mobile/rm/...`.
- The plugin order in `app/build.gradle` may differ. Make sure `com.google.firebase.crashlytics` comes **after** `com.google.gms.google-services`.
- Search before you start, and repeat the search when you finish:
  ```bash
  grep -rn -i "fabric\|com\.crashlytics" --include=*.kt --include=*.java --include=*.gradle --include=*.xml --include=*.pro .
  ```

---

## 6. Build Result
