# AGIC Conference – Client App: Functionality

> Branch: `feature_dev_client_local_artifact_updated`
> Application ID: `com.mosl.agicapp` (app name: **Motilal Oswal Conferences**)

This document covers the **Client** version of the Motilal Oswal AGIC (Annual Global Investor Conference) Android app. Conference attendees use it to see their own meeting schedule with corporates, the full conference overview, panel/track sessions, their e-ID card, the event PDF, schedule-change notifications, and the feedback form.

The same build serves more than one kind of user. The **`role`** returned at login decides which bottom tabs appear:

| Role | Who | Home screen |
|---|---|---|
| `Client` | Fund / investor attendees (main audience of this build) | Schedule |
| `Corporate` | Corporate company representatives | Corporate Schedule |
| anything else | Fallback | Schedule |

---

## Table of Contents

1. [At a Glance](#1-at-a-glance)
2. [User Journey](#2-user-journey)
3. [Screens and Features (Active)](#3-screens-and-features-active)
   - 3.1 [Splash](#31-splash-screen)
   - 3.2 [Login](#32-login)
   - 3.3 [Main Screen (Home Shell)](#33-main-screen-home-shell)
   - 3.4 [Bottom Tabs per Role](#34-bottom-tabs-per-role)
   - 3.5 [Schedule Tab](#35-schedule-tab)
   - 3.6 [Overview Tab](#36-overview-tab)
   - 3.7 [Panel Tab](#37-panel-tab)
   - 3.8 [ID Card Tab](#38-id-card-tab)
   - 3.9 [PDF Tab](#39-pdf-tab)
   - 3.10 [Notification Tab](#310-notification-tab)
   - 3.11 [Feedback Tab](#311-feedback-tab)
   - 3.12 [Corporate Schedule (Corporate role)](#312-corporate-schedule-corporate-role)
   - 3.13 [Bytes (fallback role only)](#313-bytes-fallback-role-only)
   - 3.14 [Contact RM Dialog](#314-contact-rm-dialog)
   - 3.15 [Representatives Dialogs](#315-representatives-dialogs)
   - 3.16 [Add to Calendar](#316-add-to-calendar)
   - 3.17 [Logout](#317-logout)
4. [Features Present in Code but Not Reachable](#4-features-present-in-code-but-not-reachable)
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
| Target user | Conference client (fund/investor). Corporate users are also supported by role |
| Login | 5-digit unique ID + device ID (no password, no OTP) |
| Client tabs | **Schedule**, **Overview**, **Panel**, **ID Card**, **PDF**, **Notification**, **Feedback** |
| Conference days | Tabs **DAY 1 / DAY 2 / DAY 3** (Overview can be cut to 2 days through Remote Config `tabSize`) |
| Backend | Production `https://agic.motilaloswal.com/AGIC_MobileAPI/api/`, UAT `https://agic.motilaloswal.com/ConfMobileAPI_UAT/api/` |
| Tech stack | Kotlin + Java, MVP (Presenter/View contracts), Dagger 2 (dagger-android), RxJava 2, Retrofit + OkHttp + Moshi/Gson, Groupie (RecyclerView), Data Binding, Glide, Firebase (Messaging, Remote Config, Crashlytics) |
| Orientation | Portrait only |
| Target / min SDK | 35 / 21 |

---

## 2. User Journey

```
App launch
   │
   ▼
SplashActivity  ── shows "App Version : x.y.z(code)", checks network,
   │               fetches Remote Config, may show Update dialog
   │
   ├── user already logged in ──────────────┐
   │                                        ▼
   └── not logged in ─► LoginActivity ─► MOSLCommonActivity (Home shell)
                        (5-digit ID)          │
                                              ├── Toolbar: logo, fund name, client name,
                                              │            Call (Contact RM), Logout
                                              │
                                              └── Bottom tabs (Client role):
                                                    Schedule → ScheduleFragment   (home)
                                                    Overview → OverviewFragment
                                                    Panel    → PanelFragment
                                                    ID Card  → IdCardFragment
                                                    PDF      → PdfFragment (dialog)
                                                    Notification → NotificationHistoryFragment
                                                    Feedback → FeedbackFragment (enabled from Day 2)
```

---

## 3. Screens and Features (Active)

### 3.1 Splash Screen
`app/src/main/java/com/mosl/mobile/splash/SplashActivity.kt`

- Shows the conference branding and the app version (`App Version : <versionName>(<versionCode>)`).
- Waits **2 seconds** if a splash image URL is cached from Remote Config, otherwise checks the network straight away.
- Network check:
  - **Online:** fetches Firebase Remote Config (see §6) and **waits for it**:
    - App version equals `android.version` → continues.
    - Version differs and `isMandatory = true` → **force update** dialog with only **Update**. It opens `appLink` and closes the app.
    - Version differs and `isMandatory = false` → **optional update** dialog with **Update / Continue**.
  - **Offline and logged in:** shows a toast saying the app needs the network, then continues to Home. Cached data is shown there.
  - **Offline and not logged in:** shows a **Retry / Exit** dialog up to two times, then an Exit-only alert.
- Routing:
  - Logged in → `MOSLCommonActivity`. If launched from a notification, the `category` extra is passed along.
  - Not logged in → `LoginActivity`.

### 3.2 Login
`login/LoginActivity.kt`, `login/LoginPresenter.kt`, `login/LoginFormInput.kt`, `app_user/.../login/LoginRepositoryImpl.kt`

- Header text *"Annual Global Investor Conference"* and *"Access permitted to registered users only"*.
- One input field: the client's **5 Digit Id** (unique code).
- Submit with the **Login** button or the keyboard **Done** action.
- Validation: an empty ID shows *"Please enter your 5 digit id to Login"*.
- The device ID (`ANDROID_ID`) is sent with the ID.
- **Third-party keyboard check:** on every `onResume`, if the default keyboard is not a system app, an *"A third-party keyboard is enable"* alert appears and **Okay** closes the app. This is an anti-keylogger measure.
- **API:** `POST GetClientDetails`, with request `{ UniqueID, DeviceID }`.
- On success, the response is mapped to a `User` and saved locally (`user_info` pref). The `User` fields are:
  - `clientId`, `clientName`, `emailId`
  - `fundId`, `fundName`
  - `contactName1..3`, `contactMobile1..3` (the client's RM contacts)
  - `day`: comma-separated conference dates (used to enable Feedback)
  - `role`: `Client` / `Corporate` / other
  - `clientIDCard`: the e-ID card image as a **Base64** string
- On failure, a custom alert dialog shows the server or network error message.
- There is no password or token. The client's identity in later API calls is just `clientId`, sent in the request body as `ClientID`.

### 3.3 Main Screen (Home Shell)
`core/MOSLCommonActivity.kt`, layout `activity_commonbase.xml`

| Element | Behaviour |
|---|---|
| Toolbar logo | Two logos cross-fade every 20 s (first after 5 s) while online |
| Fund name / Client name | `user.fundName` and `user.clientName`, each scrolls as a marquee if long |
| Call icon | Shown only if the user has at least one RM contact number. Opens the Contact RM dialog (see §3.14) |
| Logout icon | Opens the logout confirmation (see §3.17) |
| Bottom tabs | Depend on the role (see §3.4). The selected tab icon is tinted blue |
| Start page | `ScreenNavigatorImpl.openHome()`: Corporate → Corporate Schedule, everyone else → Schedule. From a push notification → Notification History |
| Badges | Notification tab shows the unread count (`notificationPending`). Feedback tab shows **1** while feedback is pending and Feedback is enabled |
| Network loss | An indefinite *"Network Not Available"* snackbar appears and is dismissed when the connection returns |
| Back button | Closes the drawer or progress bar, or goes back in the fragment stack. At the root, press back twice within 2 s to exit (*"Please click back again to exit"*) |

### 3.4 Bottom Tabs per Role

| # | Client | Corporate | Other (fallback) |
|---|---|---|---|
| 0 | Schedule | Schedule (Corporate Schedule) | Schedule |
| 1 | Overview | Feedback *(enabled from Day 2)* | Overview |
| 2 | Panel | Notification | Panel |
| 3 | ID Card | PDF | Bytes |
| 4 | PDF | | PDF |
| 5 | Notification | | |
| 6 | Feedback *(enabled from Day 2)* | | |

**Feedback enablement** (`compareDate()`): the Feedback tab is enabled only when today is **after** the first date in `user.day`. In practice it becomes usable from the second conference day.

### 3.5 Schedule Tab
`schedule/ScheduleFragment.kt`, `SchedulePresenter.kt`, `ItemSchedule.kt`, `data/.../schedule/ScheduleRepositoryImpl.kt`

**Purpose:** today's personal meeting list for the logged-in client.

- **API:** `POST GetScheduleAPI` with `{ ClientID, schedule = today's date, timestamp = "New" or the last schedule date }`.
- Meetings are **sorted by start time**.
- **Each row shows:**
  - Time range (start – end)
  - Corporate (company) name
  - First corporate representative as *"Name - Designation"*, plus a **"...N More"** link that opens the Representatives dialog
  - Venue (room no.)
  - **Meeting-type icon**: 1-1, 2-1, 3-1, 4-1, Small Group, Workshop, or the default icon
- **Live indicator:** the meeting running right now gets a **blinking blue dot**. Other meetings show an orange dot.
- **Tap on the time** → **Add to Calendar** confirmation (see §3.16).
- **Side effects of the response:**
  - `PDFLink` is saved (used by the PDF tab).
  - `feedbackPending` drives the Feedback badge.
  - `notificationPending` drives the Notification badge.
- **Empty state:** the server message. **Error state:** error view with Retry.
- **Offline:** the last good response is cached as JSON in `@ScheduleData` and shown if the API fails.

### 3.6 Overview Tab
`overviewpager/OverviewFragment.kt`, `OverviewPresenter.kt`, `overview/OverviewChildFragment.kt`, `ItemOverview.kt`

**Purpose:** the client's full conference schedule across all days.

- **Tabs:** DAY 1 / DAY 2 / DAY 3. If Remote Config `tabSize` is `"2"`, only DAY 1 / DAY 2 are shown.
- **Each row shows:**
  - Corporate name
  - First representative's name, plus **"...N More"**
  - Start time and end time
  - Room no.
  - Meeting-type icon
- **Empty day:** *"No data available for the day"*.
- **Error state:** an icon for network, service or no-data errors, the error message, and a **Retry** button (hidden for no-data).
- **API:** `POST GetClientIDOver` with `{ ClientID = clientId, Over = "Over" }`.
- **Response structure:** `{ Day1[], Day2[], Day3[] }`. Each item has:
  - `Day`, `scheduled_date`, `dayid`
  - `corporate_Name`, `CompanyName`
  - `start_time`, `end_time`
  - `Nature_of_meeting`
  - `Rep[] {NAME, DESIGNATION}`
  - `room_no`
- **Offline:** cached as JSON in `@OverViewData`.

### 3.7 Panel Tab
`panelpager/PanelFragment.kt`, `PanelPresenter.kt`, `panel/PanelChildFragment.kt`, `ItemPanelList.kt`

**Purpose:** panel discussions / speaker sessions for each conference day.

- **Tabs:** always DAY 1 / DAY 2 / DAY 3.
- **Each row shows:**
  - Speaker photo (circle-cropped). The image is loaded from `https://galaxy.motilaloswal.com/Conference/` + `PanelImagePath`
  - Speaker name
  - Session time
  - Designation
- **Tap on the designation or the "more" icon** → expands/collapses the **speaker introduction**.
- **Tap on the name or time** → **Add to Calendar** (see §3.16).
- **Empty day:** *"Thank you for participating"*.
- **API:** `POST GetPanelDetails` (no body).
- **Offline:** cached as JSON in `@PanelData`.

### 3.8 ID Card Tab
`idcard/IdCardFragment.kt`, layout `fragment_icard.xml`

**Purpose:** the client's **e-ID card** for entry at the venue.

- The image comes from the login response (`ClientIDCard`, Base64). It is decoded and shown as a bitmap. **No API call** is made, so it works offline.
- The screen sets **`FLAG_SECURE`**, which blocks screenshots and screen recording.

### 3.9 PDF Tab
`pdf/PdfFragment.kt` (dialog), tab handling in `MOSLCommonActivity.tabSelectedListner`

- The PDF tab does not open a page. It opens a dialog.
- If no PDF link has been received yet → alert *"PDF file Not yet uploaded"*.
- Otherwise a confirmation dialog explains: *"The Pdf you are about to download is as of 12 AM last night and will not contain any changes you may have made today. The most updated schedule will be shown on the app."*
  - **OK** (online) → opens the `PDFLink` in the browser.
  - **OK** (offline) → toast that the PDF needs the network.
  - **Cancel** → closes the dialog.
- The link comes from the `PDFLink` field of the Schedule (or Corporate Schedule) response.

### 3.10 Notification Tab
`notification/NotificationHistoryFragment.kt`, `NotificationPresenter.kt`, `ItemNotificationChild.kt`

**Purpose:** history of changes to the user's meetings.

- Header text: *"The changes will reflect in your live schedule"*. The column header shows **Corporate** for clients and **Fund** for corporates.
- **Pull-to-refresh** supported.
- **Row types** (from `type`):

  | Type | Shown as |
  |---|---|
  | `meeting created` | **New Meeting**: corporate name + date/time (e.g. *"12th 10:30 AM"*) |
  | `meeting updated` | **New** and **Previous**: corporate name with the new and old date/time |
  | `meeting deleted` | **Cancelled Meeting**: corporate name + date/time |
  | anything else | Plain `message` text |

- **"(N Reps)"** link opens a dialog listing `clientList`.
- Opening the tab successfully resets the unread count to 0 and clears the badge.
- **API:** `POST NotificationHistory` with `{ ClientID, Role }`.
- **Offline:** cached as JSON in `@NotificationData`.

### 3.11 Feedback Tab
`feedback/FeedbackFragment.kt`, `FeedbackPresenter.kt`, `feedback/item/*`

- **Enabled** only from the day after the first conference date (see §3.4).
- If feedback was already submitted (`@FeedbackPendingStatus == "false"`), the screen shows *"Thank you we have received your valuable feedback"* straight away.
- Otherwise it loads a **dynamic form** from `POST GetFeedbackQuestions` with `{ ClientID, Role }`. Question types:
  - `rating` → rating bar
  - `options` → checkboxes
  - `input` (and any unknown type) → text field
- **Submit** sends `POST SubmitFeedback` with `{ userId, role, answers[] }`. On success the status is set to `false`, the badge is cleared and the thank-you message is shown.

### 3.12 Corporate Schedule (Corporate role)
`corporatepager/CorporatePagerFragment.kt`, `corporateschedule/CorporateScheduleFragment.kt`

- Home screen for users whose role is `Corporate`.
- Slot-wise schedule per day (DAY 1 / DAY 2 / DAY 3) with the attending **funds and their representatives**.
- **Search** box filters locally by fund or client name. Tapping a search result jumps to that day and slot.
- Response also provides `PDFLink`, `feedbackPending`, `notificationPending` (same as Schedule).
- **API:** `POST GetCorporateSchedule` with `{ ClientID, timestamp }`. Cached in `@CorporateScheduleData`.

### 3.13 Bytes (fallback role only)
`bytes/BytesFragment.kt`

- Shown only to users whose role is neither `Client` nor `Corporate`.
- Short text updates grouped by date, with pull-to-refresh.
- **API:** `POST GetbyteDetails`.

### 3.14 Contact RM Dialog
`contactrm/ContactDialogFragment.kt`, `ContactDialogPresenter.kt`

- Opened from the **Call** icon in the toolbar.
- Lists the RM contacts from login (`contactName1..3` / `contactMobile1..3`). Entries with no number are left out.
- Tapping an entry asks for confirmation (**Yes / No**), then opens the phone dialer.

### 3.15 Representatives Dialogs
`schedule/ScheduleRepDialogFragment.kt`, `overview/OverviewRepDialogFragment.kt`, `notification/NotificationRepsDialogFragment.kt`

- Open from the **"...N More"** / **"(N Reps)"** links.
- List every representative's **name and designation** (or name only for notifications), with a close (X) button.

### 3.16 Add to Calendar
`shared/.../AGICAppUtils.addToCalendart()`

- Available from the Schedule (tap time) and Panel (tap name/time) rows.
- A confirmation dialog shows the title, date, start time and end time. **Yes** opens the device calendar's *insert event* screen with title, description and location filled in.

### 3.17 Logout
`MOSLCommonActivity.logoutCustomer()` / `doLogout()`

1. A confirmation dialog appears (*"Do you want to logout?"*), with **Logout / Cancel** buttons.
2. All system notifications from the app are cleared.
3. `POST TokenDeregistration` is called with `{ fcmToken, appId (UUID), platform: "Android", clientId }`. API errors are ignored, so logout always goes ahead.
4. The user session (`user_info`, `pdf_link`) and all cached data preferences are cleared (schedule, overview, panel, bytes, corporate schedule, notifications, notification count, feedback status, splash URL, and so on).
5. The app returns to the **Login** screen.

---

## 4. Features Present in Code but Not Reachable

These are registered in `menu/MenuGetter.kt` or the manifest, but no tab, menu or button in the Client UI opens them.

| Page ID | Screen | Notes |
|---|---|---|
| 6 | **Overview Child** (direct) | Only used inside the Overview pager |
| 7 | **Panel Child** (direct) | Only used inside the Panel pager |
| 8 | **Notes** (`notes/`) | Empty stub |
| – | **Newsletter / Brochure** (`newsletter/NewsLetterActivity`) | Expandable brochure list. API `GetBroucherDetails`. The route from Splash is commented out |
| – | **Demo** (`demo/`) | Leftover MVVM template (`QMS2API/api/Login/authorize`). Not used |
| – | **Side drawer** (`drawermenu/DrawerMenuView`) | `openMenuDrawer()` is wired to toolbar navigation clicks, but the drawer has no content |

---

## 5. Push Notifications (FCM)

`service/MessageReceiverIntentService.kt`, `fcm/FcmTokenSyncHelper.kt`

- **On a new token:** the app subscribes to the FCM topic **`agic`** and stores the token in the `@FcmToken` pref.
- **On a message:** the app reads the data-payload keys `title`, `message`, and `category`, and shows a high-priority notification on channel `my_channel_01`.
- **On tap:** the app opens `MOSLCommonActivity` with the `category` extra. `ActivityNavigationHelper.loadIntent()` then opens **Notification History** (see §11 for a tab-highlight problem).
- **Token registration:** `GetTokenForClient` exists in `FcmTokenSyncHelper`, but its call site in `setupObservables()` is commented out. The backend only learns the token at logout (deregistration), so clients rely on the **topic** broadcast.

---

## 6. Firebase Remote Config

`data/RemoteConfigModel.kt`, `SplashActivity.checkVersion()`

- **Key:** `agic_init`. The value is a JSON string, cached in the `@RemoteConfigData` pref.
- **Minimum fetch interval:** 1 hour.
- **Schema:**

  ```json
  {
    "splash": "...", "logo": "...", "conferenceLogo": "...",
    "year": "...", "conferenceName": "...", "tabSize": "2|3",
    "android": { "version": "...", "releaseNote": "...", "isMandatory": true, "appLink": "..." }
  }
  ```

- **Used in this build:**
  - `android.*` → force / optional **update dialog** on Splash.
  - `tabSize` → number of day tabs in **Overview**.
  - `splash` → stored as `@ImageSplashUrl` (only used for the 2 s splash delay; image loading is commented out).
- **Not used:** `logo`, `conferenceLogo`, `year`, `conferenceName` (Glide loading on Login and Home is commented out).

---

## 7. Backend APIs

Base URLs: production `https://agic.motilaloswal.com/AGIC_MobileAPI/api/`, internal (UAT) `https://agic.motilaloswal.com/ConfMobileAPI_UAT/api/`.
Defined in `service/mosl_api/src/main/java/com/mosl/data/api/AGICApi.kt`.

| Endpoint | Request | Used by | Active in Client UI |
|---|---|---|---|
| `POST GetClientDetails` | `{UniqueID, DeviceID}` | Login | ✅ |
| `POST GetScheduleAPI` 🕓 | `{ClientID, schedule, timestamp}` | Schedule | ✅ |
| `POST GetClientIDOver` 🕓 | `{ClientID, Over}` | Overview | ✅ |
| `POST GetPanelDetails` 🕓 | – | Panel | ✅ |
| `POST NotificationHistory` 🕓 | `{ClientID, Role}` | Notification | ✅ |
| `POST GetFeedbackQuestions` | `{ClientID, Role}` | Feedback | ✅ |
| `POST SubmitFeedback` | `{userId, role, answers[]}` | Feedback | ✅ |
| `POST TokenDeregistration` | `{fcmToken, appId, platform, clientId}` | Logout | ✅ |
| `POST GetCorporateSchedule` 🕓 | `{ClientID, timestamp}` | Corporate Schedule | ✅ (Corporate role) |
| `POST GetbyteDetails` 🕓 | `{ByteTimeStamp, ScheduleTimeStamp, ClientId}` | Bytes | ✅ (fallback role) |
| `POST GetTokenForClient` | `{fcmToken, appId, platform, clientId}` | FCM token sync | ❌ (call commented out) |
| `POST GetBroucherDetails` | – | Newsletter | ❌ |
| `POST QMS2API/api/Login/authorize` | `{authType, password, employeeId, ipAddress}` | Demo | ❌ |

🕓 = sends the header `Cache-For: 240`, which `CacheInterceptor` turns into a 4-hour HTTP cache (`Cache-Control: max-age`).

**Common response wrapper** (`BaseResponseAgic<T>`): `Message`, `Response` ("true" means success), `IsActive`, `Data`, `PDFLink`, `notificationPending`, `feedbackPending`.

**Networking extras** (`core_data`):
- `HeaderInterceptor`, `EncodingInterceptor`, and `CacheInterceptor`.
- `EncryptionInterceptor`, which also records server `Date` headers for the schedule cache.
- Certificate pinning through `CertPinProviderImpl` (per flavour).

---

## 8. Local Storage and Caching

**User session:** SharedPreferences file `<package>.user_manager`.

| Key | Content |
|---|---|
| `user_info` | Logged-in `User` (JSON), including the Base64 ID card |
| `pdf_link` | Event PDF URL |
| `news_letter_state` | Newsletter skipped flag |

**Offline data caches:** each one holds the last successful response as JSON, uses a qualifier annotation from the `annotations/` module, and is cleared on logout.

| Annotation | Used for |
|---|---|
| `@ScheduleData`, `@LastScheduleDate` | Schedule |
| `@OverViewData` | Overview |
| `@PanelData` | Panel |
| `@NotificationData`, `@LastNotificationDate`, `@NotificationCount` | Notifications and badge |
| `@FeedbackPendingStatus` | Feedback state and badge |
| `@CorporateScheduleData`, `@LastCorporateScheduleDate` | Corporate Schedule |
| `@LastBytesData`, `@LastBytesDate` | Bytes |
| `@RemoteConfigData`, `@ImageSplashUrl` | Remote config |
| `@FcmToken`, `@FcmTokenRequest` | FCM token |

---

## 9. Architecture and Modules

**Pattern:** MVP. Each feature has a `Contract` (View interface), a `Presenter` (RxJava streams wrapped in a `UiModel` with progress, success, and failure states), and a `Fragment`. Data flows `Fragment ⇄ Presenter → Repository (domain interface) → RepositoryImpl (data) → AGICApi (Retrofit)`, with a Mapper converting API models into domain models.

**DI:** Dagger 2 with dagger-android. `ActivityBuilder`, `FragmentProvider`, and a `*Module` per feature. The `debug` and `release` source sets each provide their own `ApplicationComponent` and `MOSLApplicationImpl`.

**Navigation:**
- Bottom tabs carry a `NavigationConstants` page ID as their tag. `MOSLCommonActivity.navigateTo()` → `ScreenNavigatorImpl.openPage()`.
- `menu/MenuGetter.kt` maps page IDs to fragments. `AppFragmentResolver` and the `navigator` artifact perform the fragment transactions.

| Page ID | Constant | Fragment |
|---|---|---|
| 1 | `NAVIGATE_TO_SCHEDULE` | `ScheduleFragment` |
| 2 | `NAVIGATE_TO_OVERVIEW` | `OverviewFragment` |
| 3 | `NAVIGATE_TO_PANEL` | `PanelFragment` |
| 4 | `NAVIGATE_TO_BYTES` | `BytesFragment` |
| 5 | `NAVIGATE_TO_PDF` | `PdfFragment` (shown as dialog) |
| 6 | `NAVIGATE_TO_OVERVIEW_CHILD` | `OverviewChildFragment` |
| 7 | `NAVIGATE_TO_PANEL_CHILD` | `PanelChildFragment` |
| 8 | `NAVIGATE_TO_NOTES` | `NotesFragment` |
| 9 | `NAVIGATE_TO_NOTIFICATION` | `NotificationHistoryFragment` |
| 10 | `NAVIGATE_TO_CORPORATE_SCHEDULE` | `CorporatePagerFragment` |
| 11 | `NAVIGATE_TO_FEEDBACK` | `FeedbackFragment` |
| 12 | `NAVIGATE_TO_IDCARD` | `IdCardFragment` |

| Module | Role |
|---|---|
| `app` | Client application: activities, fragments, presenters, DI wiring |
| `app_user` | Login repository, `UserManager`, user cache and prefs |
| `domain` | Repository interfaces and domain models |
| `data` | Repository implementations and mappers |
| `service/mosl_api` | Retrofit API interface (`AGICApi`) and request/response models |
| `service/mock_data` | Mock API implementation |
| `core_data` | OkHttp/Retrofit setup, interceptors, encryption, preference DI |
| `core_ui` | Shared UI base classes, strings, locale manager |
| `shared` | Utilities: date formats, device ID, add-to-calendar, and so on |
| `annotations` | Dagger qualifiers for preferences |
| `mosl_artifact/*` | Local copies of Motilal Oswal in-house libraries: `appcore`, `appcoreui`, `navigator`, `moslcommons`, `groupie_extensions`, `validator`, `rx_preferences`, `debugview`, and others |
| `barcode` | ZXing barcode scanner (not used by Client screens) |

---

## 10. Build Variants and Configuration

| Flavour | App ID | Version (from `version.properties`) | Signing |
|---|---|---|---|
| `internal` (UAT) | `com.mosl.agicapp.internal` | `name` / `code` (1.0.3 / 3) | `uat` alias in `agicapp.jks` |
| `production` | `com.mosl.agicapp` | `prodName` / `prodCode` (1.0.12 / 1012) | `prod` alias in `agicapp.jks` |

- **Build types:**
  - `debug`: suffix `.debug`, Crashlytics off, debug drawer and Stetho included.
  - `release`: Crashlytics on, minify off.
- **Generated flag:** `BuildConfig.LOGOUT_ON_UPDATE` comes from `clearUserLogin` / `prodClearUserLogin`.
- **Git SHA / timestamp:** the `gitSha()` / `gitTimestamp()` build fields are commented out (latest commit).
- **SDK:** compile/target 35, min 21.
- **Java/Kotlin:** Java 17, Kotlin JVM toolchain 17.
- **APK name:** `app-<variant>-<versionName>.apk`.
- **Signing secrets:** read from `keystore.properties`.

---

## 11. Known Issues and Observations

These were found while reviewing the code. Items 1–6 affect the **Client** role directly.

1. **Wrong tab indexes after the ID Card tab was added.** For the Client role, Notification is tab 5 and Feedback is tab 6, but `MOSLCommonActivity` still uses the old positions:
   - `setNotificationUpdate()` puts the **unread badge on tab 3 (ID Card)**.
   - `FeedbackBadgeVisiblity()` puts the **feedback badge on tab 2 (Panel)**.
   - `setNotificationTab()` selects **tab 3 (ID Card)**. On a cold start from a push, Notification History opens but the ID Card tab is highlighted. When the app is already open (`onNewIntent`), the push tap **navigates to ID Card** instead of Notification History.

   The Corporate indexes (Feedback 1, Notification 2) are correct.
2. **Notification crash on Android 12+.** `MessageReceiverIntentService` builds its `PendingIntent` with only `FLAG_UPDATE_CURRENT`. With `targetSdk 35`, Android requires `FLAG_IMMUTABLE` or `FLAG_MUTABLE`, so showing a push notification throws `IllegalArgumentException`.
3. **Splash can get stuck.** When online, navigation only happens inside the Remote Config success callback. If the fetch fails or `agic_init` is empty, `initializeApp()` is never called and the user stays on the splash screen.
4. **`FLAG_SECURE` is never cleared.** `IdCardFragment` sets it on the activity window, so after opening ID Card, screenshots are blocked on every other tab until the activity is recreated.
5. **ID Card has no fallback.** If `ClientIDCard` is empty the screen is blank with no message. If the string is not valid Base64, `Base64.decode` throws and the app crashes.
6. **Crash risk on empty lists.** `ItemOverview` reads `rep[0]` without checking, so a meeting without representatives crashes the Overview tab.
7. **Panel retry may stop working.** `PanelPresenter` applies `applyUiModel()` after `switchMap` instead of inside it. After one API error the stream ends, so later Retry clicks do nothing.
8. **Panel ignores `tabSize`.** Overview shows 2 days when `tabSize = "2"`, but Panel always shows 3.
9. **Add to Calendar.** `addToCalendart()` passes the start and end times as Strings (the calendar expects epoch milliseconds) and sets `EXTRA_EVENT_ALL_DAY = true`. The event is likely saved as all-day without the correct times.
10. **Feedback checkbox.** Unchecking an option does not remove it from the answers, because the remove call doesn't match the stored entry. The option is submitted as selected. There is also no check for unanswered questions before **Submit**.
11. **FCM token is never registered.** The `GetTokenForClient` sync call is commented out. Only topic (`agic`) pushes reach clients, so the backend cannot target an individual device.
12. **No API authentication.** Requests carry only `clientId` in the body. `AuthorizationInterceptor` is a no-op.
13. **Third-party keyboard check is strict.** Any non-system default keyboard closes the app at Login, including common keyboards such as SwiftKey on devices where it is not preinstalled.
14. **Internal flavour override.** `minSdkVersion 21` in the `internal` flavour has a *"Remove below lines before giving UAT release"* TODO.
