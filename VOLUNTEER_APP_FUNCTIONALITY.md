# AGIC Conference – Volunteer App: Functionality

> Branch: `feature_dev_volunteer_local_artifacts_updated`
> Application ID: `com.mosl.mobile.volunteer` (app name: **Volunteer- Motilal Oswal Conference**)

This document covers the **Volunteer** version of the Motilal Oswal AGIC (Annual Global Investor Conference) Android app. Volunteers stand at the meeting rooms during the conference and use the app to **check in clients (fund representatives) for corporate meetings**. The volunteer picks the corporate they are assigned to and scans the client's **QR code**. The app then shows the client's meeting details, and the volunteer marks whether the client is **allowed** into the meeting (Yes / No).

---

## Table of Contents

1. [At a Glance](#1-at-a-glance)
2. [User Journey](#2-user-journey)
3. [Screens and Features (Active)](#3-screens-and-features-active)
   - 3.1 [Splash](#31-splash-screen)
   - 3.2 [Login](#32-login)
   - 3.3 [Main Screen (Home Shell)](#33-main-screen-home-shell)
   - 3.4 [Corporate List](#34-corporate-list-home)
   - 3.5 [QR Code Scan](#35-qr-code-scan)
   - 3.6 [Attendance Details (Allow / Deny)](#36-attendance-details-allow--deny)
   - 3.7 [Logout](#37-logout)
4. [Features Present in Code but Not Reachable](#4-features-present-in-code-but-not-reachable-in-the-volunteer-ui)
5. [Push Notifications (FCM)](#5-push-notifications-fcm)
6. [Firebase Remote Config](#6-firebase-remote-config)
7. [Backend APIs](#7-backend-apis)
8. [Local Storage and Caching](#8-local-storage-and-caching)
9. [Architecture and Modules](#9-architecture-and-modules)
10. [Build Variants and Configuration](#10-build-variants-and-configuration)
11. [Known Issues and Observations](#11-known-issues-and-observations)

---

## 1. At a Glance

| Item | Detail |
|---|---|
| Target user | Conference volunteer assigned to one or more corporates |
| Login | 5-character ID (sent as both `EmpId` and `Password`), no OTP |
| Main screens | **Corporate List** → **QR Code Scan** → **Attendance Details** (Allow? Yes / No) |
| Core action | Scan a client's QR code and record whether they are allowed into the corporate meeting |
| Permissions | Internet, network state, **Camera** |
| Backend | Production: `https://agic.motilaloswal.com/AGIC_MobileApi/api/`, UAT: `https://agic.motilaloswal.com/ConfMobileAPI_UAT/api/` |
| Tech stack | Kotlin + Java, MVP (Presenter/View contracts), Dagger 2 (dagger-android), RxJava 2, Retrofit + OkHttp + Moshi/Gson, Groupie (RecyclerView), Data Binding, ZXing barcode scanner (`me.dm7.barcodescanner`), Firebase (Messaging, Remote Config, Crashlytics) |
| Orientation | Portrait only |

---

## 2. User Journey

```
App launch
   │
   ▼
SplashActivity  ── shows app version, checks network
   │
   ├── user already logged in ──────────────┐
   │                                        ▼
   └── not logged in ─► LoginActivity ─► MOSLCommonActivity (Home shell)
                         (enter 5-digit ID)  │
                                             ▼
                                   Corporate List (home)
                                             │  tap a corporate
                                             ▼
                                   QR Code Scan (camera)
                                             │  QR read → GetClientMeeting
                                             ▼
                                   Attendance Details
                                   Fund / Client / Status / Slot
                                   "Allow ?"  [Yes] [No]
                                             │  SubmitClientAttendance
                                             ▼
                                   back to Corporate List
```

---

## 3. Screens and Features (Active)

### 3.1 Splash Screen
`app/src/main/java/com/mosl/mobile/volunteer/splash/SplashActivity.kt`

- Shows the conference branding and the app `versionName`.
- Delay: 2 s if a splash image URL is cached, otherwise **0 s**. The splash URL is only filled by Remote Config, which is commented out, so in practice there is no delay.
- Network check:
  - **Online:** goes straight on. `checkVersion()` no longer fetches Remote Config (the code is commented out).
  - **Offline and logged in:** shows a toast saying the app needs the network, then continues to Home.
  - **Offline and not logged in:** shows a **Retry / Exit** dialog up to two times, then an Exit-only alert.
- Routing:
  - Logged in → `MOSLCommonActivity`. If launched from a notification, the `category` extra is passed along.
  - Not logged in → `LoginActivity`.

### 3.2 Login
`login/LoginActivity.kt`, `login/LoginPresenter.kt`, `login/LoginFormInput.kt`, `app_user/.../login/LoginRepositoryImpl.kt`

- Screen content: logo, banner, *"Annual Global Investor Conference"* title, one input field with the hint **"5 Digit Id"** (max length 5), a **Login** button, and the note *"Access permitted to registered users only"*.
- A password field exists in the layout but is `gone`. The same ID is used as the password.
- Submit with the **Login** button or the keyboard **Done** action.
- Validation: an empty ID shows *"Please enter your 5 digit id to Login"*.
- **API:** `POST GetVolunteerCorporate` with request `{ EmpId, Password }`. Both fields carry the entered ID. No device ID is sent.
- **Response:** a list of corporates assigned to this volunteer: `{ CorpDate, CompanyName, company_id, ShortName }`.
- The response is mapped to a `Volunteer` and saved locally (`user_info` pref):
  - `corporateList: List<CorporateModel>`, where each item has `corporateName`, `corpDate`, `companyId`, `shortName`
  - `message`, the server message
  - `empCode`, which is always empty because the mapper never sets it
- After login:
  - **Corporate list empty and the server sent a message:** the message is shown in an alert. Tapping **OK** runs a silent logout, which clears the saved user, and the volunteer stays on the Login screen.
  - **Otherwise:** the app opens Home.
- On failure, a custom alert dialog shows the server or network error message.

### 3.3 Main Screen (Home Shell)
`core/MOSLCommonActivity.kt`, layout `activity_commonbase.xml`

| Element | Behaviour |
|---|---|
| Toolbar | A plain white toolbar. The logos (`img_logo`, `img_logo_temp`) and fund name are `gone`. The name text view is never filled. The call icon is `gone`. |
| Logout icon | A red logout icon at the top right, over the content. Shown on the Corporate List and hidden on the Scan and Attendance Details screens (`toggleAppBarVisibility`). |
| Start page | **Corporate List** (`NAVIGATE_TO_CORPORATE_LIST_FRAGMENT` = 14). `openHome()` also goes here. |
| Network loss | An indefinite *"Network Not Available"* snackbar appears and is dismissed when the connection returns |
| Back button | Closes the drawer or progress bar, or lets the current screen handle back (see §3.5 and §3.6). At the root, press back twice within 2 s to exit (*"Please click back again to exit"*) |
| FCM token sync | When the FCM token changes, it is sent to `GetTokenForClient` (see §5) |

### 3.4 Corporate List (Home)
`attendance/corporateqr/CorporateNamesListFragment.kt`, `ItemCorporateName.kt`, layouts `fragment_attendance_corporate_list.xml`, `item_attendance_corporate_name.xml`, `header_attendance.xml`

**Purpose:** lets the volunteer choose which corporate's meeting they are checking clients in for.

- A header with the conference logo (`top_logo`), then a list of corporates.
- The list comes from the **saved login response** (`userManager.getUser().corporateList`). No API call is made on this screen, so the list only changes after logging in again.
- Each row shows the corporate's **short name** (`ShortName`).
- Tapping a row opens **QR Code Scan** with `EXTRA_COMPANY_ID` (`company_id`) and `EXTRA_CORPORATE_NAME` (full `CompanyName`). It is not added to the back stack.
- If the list is empty, the screen is blank. There is no empty-state message.

### 3.5 QR Code Scan
`attendance/corporateqr/QrCodeScanFragment.kt`, `QrCodeScanPresenter.kt`, layout `fragment_qr_code_scan.xml`

**Purpose:** reads the client's QR code (their unique ID) and looks up their meeting with the selected corporate.

- A full-screen camera preview (`ZXingScannerView`). The logout icon is hidden.
- **Camera permission:** requested when the screen opens (`CheckPermissionHelper`). If it is denied, a dialog says *"Camera permission is required to Continue."* with **Yes** (ask again) and **No**.
- The camera starts in `onResume` and stops in `onPause` / `onDestroyView`.
- **On a successful scan:**
  1. The camera stops.
  2. **API:** `POST GetClientMeeting` with `{ UniqueId = QR text, CompanyId }`.
  3. On success, the result (`ClientDetails`) is saved to the `client_details` pref, replacing any previous one, and the app opens **Attendance Details** with the company ID and name.
  4. On failure, an error popup is shown.
- **Back:** returns to the Corporate List (`openHome()`).
- The layout has a *"Thank You for Marking your presence"* text view, but it stays `gone` and is never used.

### 3.6 Attendance Details (Allow / Deny)
`attendance/attendancedetails/AttendanceDetailsFragment.kt`, `AttendanceDetailsPresenter.kt`, `ClientModelMapper.kt`, layout `fragment_attendance_details.xml`

**Purpose:** shows who the scanned client is and lets the volunteer allow or deny them into the meeting.

- The logout icon is hidden.
- Reads the saved `ClientDetails` from the `client_details` pref.
- **If the response has a `Message`** (for example, the client has no meeting with this corporate): an alert shows the message. Tapping **OK** goes back to the QR Code Scan for the same corporate.
- **Otherwise** it shows:

| Label | Value | Colour |
|---|---|---|
| (title) | Corporate name (from the selected corporate) | – |
| Fund Name | `FundName` | – |
| Client Name | `ClientName` | – |
| Status | `Status`, for example *Registered* / *Unregistered* | **Green** if `Registered`, otherwise **red** |
| Slot | `StartTime-EndTime`, formatted `HH:mm a` from `yyyy-MM-dd'T'HH:mm:ss` | **NA** in red if the times or status are missing, or the status is `Unregistered` |
| Allow ? | **Yes** / **No** buttons | – |

- **Yes** or **No** calls **API** `POST SubmitClientAttendance` with:
  - `UserId`, `ClientID`, `FundID`, `CompanyID`
  - `Status`, `MeetingID`, `StartTime`, `EndTime`
  - `IsAllowed` = **1** for Yes, **0** for No
- On success, the saved client details are cleared and the app returns to the **Corporate List**. A toast with the server message is built but never shown (see §11).
- On failure, an error popup is shown and the volunteer can tap Yes / No again.
- **Back:** reopens QR Code Scan for the same corporate.

**Client details fields** (`GetClientMeeting` → `Data`): `UserID`, `ClientID`, `ClientName`, `FundID`, `FundName`, `CompanyID`, `CompanyName`, `Status`, `MeetingID`, `StartTime`, `EndTime`, `Message`, `IsAllowed`.

### 3.7 Logout
`MOSLCommonActivity.logoutCustomer()` / `doLogout()`, `LoginRepositoryImpl.logout()`

1. A confirmation dialog appears, with **Logout / Cancel** buttons.
2. All system notifications from the app are cleared.
3. `POST TokenDeregistration` is called with `{ fcmToken, appId (ANDROID_ID), platform: "Android", clientId: "13708" }`. The client ID is **hard-coded** (see §11). API errors are ignored, so logout always goes ahead.
4. The user session (`user_info`, `pdf_link`) is cleared, along with the shared data caches (schedule, overview, panel, bytes, corporate schedule, notifications, feedback status, and so on).
5. The app returns to the **Login** screen.

---

## 4. Features Present in Code but Not Reachable in the Volunteer UI

The Volunteer app was built from the shared AGIC codebase (Client / Corporate / RM). These screens are still compiled and registered in `menu/MenuGetter.kt`. However, the Volunteer UI has **no tab, menu, or button that opens them**. There are no bottom tabs, the side drawer is empty, and `ActivityNavigationHelper.loadIntent()` is never called.

| Page ID | Screen | What it does |
|---|---|---|
| 1 | **Schedule** (`schedule/`) | Today's meetings for the logged-in client, with Add to Calendar. API `GetScheduleAPI`. |
| 2 / 6 | **Overview / Time Wise** (`overviewpager/`, `overview/`) | RM meetings grouped by time slot per day. API `GetRMDaywiseData`. |
| 12 / 13 | **RM Client Wise** (`rmclientwisepager/`, `rmclientwise/`) | RM meetings grouped by fund → representative. API `GetRMClientwiseData`. |
| 3 / 7 | **Panel Discussions** (`panelpager/`, `panel/`) | Speakers per day. API `GetPanelDetails`. |
| 4 | **Bytes** (`bytes/`) | Short text updates grouped by date. API `GetbyteDetails`. |
| 5 | **PDF** (`pdf/`) | Downloads the event PDF with `DownloadManager`. |
| 8 | **Notes** (`notes/`) | Empty stub. |
| 9 | **Notification History** (`notification/`) | Meeting create / update / cancel notifications. API `NotificationHistory`. |
| 10 | **Corporate Schedule** (`corporatepager/`, `corporateschedule/`) | Corporate users' slot-wise schedule with search. API `GetCorporateSchedule`. |
| 11 | **Feedback** (`feedback/`) | Dynamic rating / checkbox / text form. APIs `GetFeedbackQuestions`, `SubmitFeedback`. |
| – | **Newsletter / Brochure** (`newsletter/NewsLetterActivity`) | Brochure list. API `GetBroucherDetails`. Not opened from Splash. |
| – | **Contact RM** (`contactrm/`) | RM phone list dialog. The toolbar call icon is `gone`. |
| – | **Demo** (`demo/`) | Leftover MVVM template (`QMS2API/api/Login/authorize`). Not used. |
| – | **Debug dashboard / playground** (`src/debug/`) | Debug-only screens from the debug drawer. |

---

## 5. Push Notifications (FCM)

`service/MessageReceiverIntentService.kt`, `fcm/FcmTokenSyncHelper.kt`

- **On a new token:** the app subscribes to the FCM topic **`agic`** and stores the token in the `@FcmToken` pref.
- **Token registration:** unlike the RM app, this call is **active**. `MOSLCommonActivity.setupObservables()` watches the token pref and calls `POST GetTokenForClient` with `{ fcmToken, appId, platform: "Android", clientId: user.empCode }`. The request is skipped if it matches the last successful one. Note that `empCode` is always empty for volunteers (see §11).
- **On a message:** the app reads the data-payload keys `title`, `message`, and `category`, and shows a high-priority notification on channel `my_channel_01`.
- **On tap:** the app opens `MOSLCommonActivity` with the `category` extra. It always lands on the **Corporate List**, because notification routing (`loadIntent`) is not wired up.

---

## 6. Firebase Remote Config

`data/RemoteConfigModel.kt`, `SplashActivity.checkVersion()`

- The fetch code (key `agic_init`, 1-hour minimum interval) is **commented out** in `SplashActivity`, so nothing is fetched on this branch.
- Screens still parse `@RemoteConfigData` (the header image, banner, and logos), but every place that uses it (Glide loads in Login, Corporate List, Attendance Details, and the toolbar) is commented out. The images are hard-coded drawables instead (see commit *"enable image hardcode"*).

---

## 7. Backend APIs

Base URLs (per flavour, `app/src/<flavour>/.../ApiBaseUrlImpl.kt`):
- `internal` (UAT): `https://agic.motilaloswal.com/ConfMobileAPI_UAT/api/`
- `production`: `https://agic.motilaloswal.com/AGIC_MobileApi/api/`

Defined in `service/mosl_api/src/main/java/com/mosl/data/api/AGICApi.kt`.

| Endpoint | Request | Used by | Active in Volunteer UI |
|---|---|---|---|
| `POST GetVolunteerCorporate` | `{EmpId, Password}` | Login | ✅ |
| `POST GetClientMeeting` | `{UniqueId, CompanyId}` | QR Code Scan | ✅ |
| `POST SubmitClientAttendance` | `{UserId, ClientID, FundID, CompanyID, Status, MeetingID, StartTime, EndTime, IsAllowed}` | Attendance Details | ✅ |
| `POST GetTokenForClient` | `{fcmToken, appId, platform, clientId}` | FCM token sync | ✅ |
| `POST TokenDeregistration` | `{fcmToken, appId, platform, clientId}` | Logout | ✅ |
| `POST GetScheduleAPI` 🕓 | `{ClientID, schedule, timestamp}` | Schedule | ❌ |
| `POST GetRMDaywiseData` 🕓 / `POST GetRMClientwiseData` 🕓 | `{ClientID}` | RM overview | ❌ |
| `POST GetCorporateSchedule` 🕓 | `{ClientID, timestamp}` | Corporate Schedule | ❌ |
| `POST GetPanelDetails` 🕓 | – | Panel | ❌ |
| `POST GetbyteDetails` 🕓 | `{ByteTimeStamp, ScheduleTimeStamp, ClientId}` | Bytes | ❌ |
| `POST NotificationHistory` 🕓 | `{ClientID, Role}` | Notification History | ❌ |
| `POST GetFeedbackQuestions` / `POST SubmitFeedback` | – | Feedback | ❌ |
| `POST GetBroucherDetails` | – | Newsletter | ❌ |
| `POST GetClientIDOver` / `GET GetRMDaywiseData?ClientId=` | – | Legacy overview | ❌ |
| `POST QMS2API/api/Login/authorize` | – | Demo | ❌ |

🕓 = sends the header `Cache-For: 240`, which `CacheInterceptor` turns into a 4-hour HTTP cache. None of the active Volunteer APIs are cached.

**Common response wrapper** (`BaseResponseAgic<T>`): `Message`, `Response` ("true" means success), `IsActive`, `Data`, `PDFLink`, `notificationPending`, `feedbackPending`. If `Message` is null, the `message` getter returns *"An Error Occurred"*.

**Networking extras** (`core_data`): `HeaderInterceptor`, `EncodingInterceptor`, `CacheInterceptor`, `EncryptionInterceptor`, and certificate pinning through `CertPinProviderImpl` (per flavour).

**Mock API** (`service/mock_data`): `getClientMeeting` and `submitClientAttendance` are `TODO()`, so the mock cannot be used for the Volunteer flow.

---

## 8. Local Storage and Caching

**User session:** SharedPreferences file `<package>.user_manager` (`app_user/.../helper/PrefStore.kt`).

| Key | Content |
|---|---|
| `user_info` | Logged-in `Volunteer` (JSON), including the assigned corporate list |
| `client_details` | The last scanned client's `ClientDetails` (JSON). Written after a scan and cleared after attendance is submitted |
| `pdf_link` | Event PDF URL (unused) |
| `news_letter_state` | Newsletter skipped flag (unused) |

**Shared data caches** (qualifier annotations in `annotations/`): `@OverViewData`, `@ScheduleData`, `@CorporateScheduleData`, `@PanelData`, `@LastBytesData`, `@NotificationData`, `@FeedbackPendingStatus`, `@RemoteConfigData`, `@ImageSplashUrl`, and so on. The Volunteer screens do not use them. They are only reset on logout.

**Offline behaviour:** the Corporate List works offline because it comes from the saved login. Scanning and submitting attendance need the network. There is no offline queue.

---

## 9. Architecture and Modules

**Pattern:** MVP. Each feature has a `Contract` (View interface), a `Presenter` (RxJava streams wrapped in a `UiModel` with progress, success, and failure states), and a `Fragment`. Volunteer data flows like this:

```
QrCodeScanFragment / AttendanceDetailsFragment
   ⇄ QrCodeScanPresenter / AttendanceDetailsPresenter
   → AttendanceRepository (domain)
   → AttendanceRepositoryImpl + AttendanceMapper (data)
   → AGICApi (Retrofit)
```

Login uses `LoginPresenter → LoginRepository → LoginRepositoryImpl (app_user) → AGICApi`, and `LoginMapper.mapToCorporateModel()` builds the `Volunteer`.

**DI:** Dagger 2 with dagger-android. `FragmentProvider` registers `CorporateNamesListFragment`, `QrCodeScanFragment` (with `QrCodeScanModule`), and `AttendanceDetailsFragment` (with `AttendanceDetailsModule`). The `debug` and `release` source sets each provide their own `ApplicationComponent` and `MOSLApplicationImpl`.

**Navigation:** `menu/MenuGetter.kt` maps page IDs to fragments. The Volunteer pages are:

| ID | Constant | Fragment |
|---|---|---|
| 14 | `NAVIGATE_TO_CORPORATE_LIST_FRAGMENT` | `CorporateNamesListFragment` |
| 15 | `NAVIGATE_TO_QR_CODE_SCAN_FRAGMENT` | `QrCodeScanFragment` |
| 16 | `NAVIGATE_TO_ATTENDANCE_DETAILS_FRAGMENT` | `AttendanceDetailsFragment` |

All Volunteer navigation uses `addToStack = false`. Back handling is done by each fragment's `onBackPressed()`: Details → Scan → Corporate List.

| Module | Role |
|---|---|
| `app` | Volunteer application: activities, fragments, presenters, DI wiring (`com.mosl.mobile.volunteer`) |
| `app_user` | Login repository, `UserManager`, `Volunteer` / `CorporateModel` models, user and client prefs |
| `domain` | Repository interfaces and domain models (`attendance/AttendanceRepository`, `ClientDetailsModel`) |
| `data` | Repository implementations and mappers (`attendance/AttendanceRepositoryImpl`, `AttendanceMapper`) |
| `service/mosl_api` | Retrofit API interface (`AGICApi`) and request/response models (`attendance/`, `login/`) |
| `service/mock_data` | Mock API implementation (Volunteer calls not implemented) |
| `core_data` | OkHttp/Retrofit setup, interceptors, encryption, preference DI |
| `core_ui` | Shared UI base classes, strings (including the Volunteer labels), locale manager |
| `shared` | Utilities: date formats, `CheckPermissionHelper` (camera), device ID, and so on |
| `annotations` | Dagger qualifiers for preferences |
| `barcode/*` | ZXing scanner `.aar`s (`barcodescanner`, `core`, `zxingembeded`), used by QR Code Scan |
| `mosl_artifact/*` | Local copies of Motilal Oswal in-house libraries: `appcore`, `appcoreui`, `navigator`, `moslcommons`, `groupie_extensions`, `validator`, `rx_preferences`, `debugview`, and others |

---

## 10. Build Variants and Configuration

| Flavour | App ID | App name (release) | Version (from `version.properties`) | Signing |
|---|---|---|---|---|
| `internal` (UAT) | `com.mosl.mobile.volunteer.internal` | *(UAT) Volunteer - Motilal Oswal Conference* | `name` / `code` (0.0.03 / 3) | `uat` alias in `agicapp.jks` |
| `production` | `com.mosl.mobile.volunteer` | *Volunteer- Motilal Oswal Conference* | `prodName` / `prodCode` (1.0.2 / 1002) | `prod` alias in `agicapp.jks` |

- **Build types:**
  - `debug`: suffix `.debug`, app name prefixed with *(D)*, Crashlytics off, debug drawer and Stetho included.
  - `release`: Crashlytics on, minify off.
- **Generated flag:** `BuildConfig.LOGOUT_ON_UPDATE` comes from `clearUserLogin` / `prodClearUserLogin` (both `false`).
- **`internal` flavour:** `minSdkVersion 21` override, marked *TODO remove before UAT release*.
- **Java/Kotlin:** Java 17, Kotlin JVM toolchain 17.
- **APK name:** `app-<variant>-<versionName>.apk`.
- **Signing secrets:** read from `keystore.properties`.

---

## 11. Known Issues and Observations

These were found while reviewing the code. Items 1–9 affect the **active** Volunteer flow.

1. **Success toast is never shown.** `AttendanceDetailsFragment.renderAttendanceMarked()` calls `Toast.makeText(...)` without `.show()`. The volunteer gets no confirmation that attendance was saved. The screen just returns to the Corporate List.
2. **Hard-coded client ID on logout.** `TokenDeregistration` always sends `clientId = "13708"` (in both `MOSLCommonActivity` and `LoginActivity`), not the volunteer's ID.
3. **Volunteer ID is never stored.** `Volunteer.empCode` defaults to `""` and `mapToCorporateModel()` never sets it. So `GetTokenForClient` registers the FCM token with an empty `clientId`.
4. **"Message" check depends on the server sending an empty message.** Attendance Details shows an error alert whenever `ClientDetails.message` is not empty. The value comes from `BaseResponseAgic.message`, which turns a null `Message` into *"An Error Occurred"*. If the server ever omits `Message` on success, every valid scan will show an error.
5. **Scanner does not restart after an error.** The camera stops as soon as a QR code is read. If `GetClientMeeting` fails, the error popup is shown but the camera is only restarted in `onResume`. The volunteer has to leave and return (or background the app) to scan again.
6. **Extra steps for every client.** After Yes / No, the app returns to the **Corporate List**, not the scanner. The volunteer has to tap the corporate again before each scan.
7. **Login with an empty corporate list.** The `Volunteer` is saved before the "empty list + message" check. If the app is killed before the alert's **OK** is tapped, the next launch treats the volunteer as logged in and shows an empty Corporate List.
8. **Corporate list never refreshes.** It only comes from the login response. If corporate assignments change during the conference, the volunteer must log out and in again.
9. **Toolbar is mostly empty.** The logos, fund name, and volunteer name are hidden or never set. Only the floating logout icon is visible on the home screen.
10. **Unused fields.** `CorporateModel.corpDate` and the `confDate` in `QrCodeScanEvent` are never used. `tv_success_message` in the scan layout is never shown.
11. **Notification tap does not route anywhere.** `ActivityNavigationHelper.loadIntent()` is never called, so tapping a push always opens the Corporate List.
12. **Remote config disabled.** The fetch and all image loading are commented out. Images are hard-coded.
13. **No API authentication.** The login ID is sent as both `EmpId` and `Password`. Later calls carry no token. `AuthorizationInterceptor` is a no-op.
14. **Leftover shared code.** The RM, Client, and Corporate screens (§4), the Demo module, and their APIs are still compiled into the Volunteer APK. This makes the app bigger and includes the known bugs listed in `RM_APP_FUNCTIONALITY.md` §11 (items 5–9), but none of it can be reached.
15. **Navigation map gap.** `MenuGetter.isHandled()` is still missing `NAVIGATE_TO_RM_CLIENT_CHILD` (13). This is harmless for the Volunteer flow.
