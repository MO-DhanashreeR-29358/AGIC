# AGIC Conference – RM App: Functionality

> Branch: `feature_rm_view_dev_local_artifacts`
> Application ID: `com.mosl.mobile.rm` (app name: **Motilal Oswal Conferences**)

This document covers the **RM (Relationship Manager)** version of the Motilal Oswal AGIC (Annual Global Investor Conference) Android app. RMs use it during the conference to see the meetings planned between their clients (funds and investors) and corporates. They can view the meetings by time slot or by client.

---

## Table of Contents

1. [At a Glance](#1-at-a-glance)
2. [User Journey](#2-user-journey)
3. [Screens and Features (Active)](#3-screens-and-features-active)
   - 3.1 [Splash](#31-splash-screen)
   - 3.2 [Login](#32-login)
   - 3.3 [Main Screen (Home Shell)](#33-main-screen-home-shell)
   - 3.4 [Time Wise Tab](#34-time-wise-tab-day-wise-overview)
   - 3.5 [Client Wise Tab](#35-client-wise-tab)
   - 3.6 [Representatives Dialog](#36-representatives-dialog)
   - 3.7 [Logout](#37-logout)
4. [Features Present in Code but Not Reachable](#4-features-present-in-code-but-not-reachable-in-the-rm-ui)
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
| Target user | Motilal Oswal Relationship Manager (RM) |
| Login | Employee code / unique code + device ID (no password, no OTP) |
| Main screens | **Time Wise** (meetings grouped by time slot) and **Client Wise** (meetings grouped by fund → fund representative) |
| Conference days | Tabs **DAY 1 / DAY 2 / DAY 3** |
| Backend | `https://agic.motilaloswal.com/AGIC_MobileAPI/api/` |
| Tech stack | Kotlin + Java, MVP (Presenter/View contracts), Dagger 2 (dagger-android), RxJava 2, Retrofit + OkHttp + Moshi/Gson, Groupie (RecyclerView), Data Binding, Glide, Firebase (Messaging, Remote Config, Crashlytics) |
| Orientation | Portrait only |

---

## 2. User Journey

```
App launch
   │
   ▼
SplashActivity  ── shows "App Version : x.y.z(code)", waits 4 s, checks network
   │
   ├── user already logged in ──────────────┐
   │                                        ▼
   └── not logged in ─► LoginActivity ─► MOSLCommonActivity (Home shell)
                         (enter code)        │
                                             ├── Bottom tab 1: "Time Wise"   → OverviewFragment
                                             ├── Bottom tab 2: "Client Wise" → RmClientOverviewFragment
                                             └── Toolbar: RM name + Logout icon
```

---

## 3. Screens and Features (Active)

### 3.1 Splash Screen
`app/src/main/java/com/mosl/mobile/rm/splash/SplashActivity.kt`

- Shows the conference branding and the app version (`App Version : <versionName>(<versionCode>)`).
- After a **4-second** delay it checks the network:
  - **Online:** fetches Firebase Remote Config in the background (see §6) and continues straight away.
  - **Offline and logged in:** shows a toast saying the app needs the network, then continues to Home. Cached data is shown there.
  - **Offline and not logged in:** shows a **Retry / Exit** dialog up to two times, then an Exit-only alert.
- Routing:
  - Logged in → `MOSLCommonActivity`. If launched from a notification, the `category` extra is passed along.
  - Not logged in → `LoginActivity`.

### 3.2 Login
`login/LoginActivity.kt`, `login/LoginPresenter.kt`, `app_user/.../login/LoginRepositoryImpl.kt`

- One input field: the RM's **unique code / employee code**.
- Submit with the **Login** button or the keyboard **Done** action.
- Validation: an empty code shows an error message.
- The device ID (`ANDROID_ID`) is sent with the code.
- **API:** `POST GetRMData`, with request `{ EmpId, DeviceID }`.
- On success, the first record of `Data` is mapped to an `RmUser` and saved locally (`user_info` pref). The `RmUser` fields are:
  - `empCode`
  - `name`
  - `fundId`, `fundName`
  - `roomNo`
  - `companyName`
  - `contactName1..3`
  - `message`
- On failure, a custom alert dialog shows the server or network error message.
- There is no password or token. The RM's identity in later API calls is just `empCode`, sent in the request body as `ClientID`.

### 3.3 Main Screen (Home Shell)
`core/MOSLCommonActivity.kt`, layout `activity_commonbase.xml`

| Element | Behaviour |
|---|---|
| Toolbar logo | Two logos cross-fade every 20 s (first after 5 s) while online |
| RM name | `user.name`, scrolls as a marquee if it is long |
| Logout icon | Opens the logout confirmation (see §3.7) |
| Bottom tabs | **Time Wise** → Overview, **Client Wise** → RM Client Overview |
| Start page | Time Wise (`NAVIGATE_TO_OVERVIEW`) |
| Network loss | An indefinite *"network unavailable"* snackbar appears and is dismissed when the connection returns |
| Back button | Closes the drawer or progress bar, or goes back in the fragment stack. At the root, press back twice within 2 s to exit (*"Please click back again to exit"*) |

### 3.4 Time Wise Tab (Day-wise Overview)
`overviewpager/OverviewFragment.kt`, `OverviewPresenter.kt`, `overview/OverviewChildFragment.kt`, `ExpandableOverViewAdapter.kt`

**Purpose:** shows every meeting that involves the RM's clients, grouped by **time slot** for each conference day.

- **Tabs:** DAY 1 / DAY 2 / DAY 3.
- **Each day** is an expandable list. Only one slot is open at a time.
  - **Slot header:** the meeting slot time (`MeetingSlotTime`).
  - **Meeting rows** under the slot:
    - Fund name
    - Room no.
    - Corporate (company) name
    - Client name
    - First corporate representative's name, plus a **"...N More"** link that opens the Representatives dialog
    - **Meeting-type icon**: 1-1, 2-1, 3-1, 4-1, Small Group, Workshop, or the default icon
- **Sorting:** slots by meeting time; meetings within a slot by fund name.
- **Empty state:** *"No data available for the day."*
- **Error state:** an icon for network, service or no-data errors, the error message, and a **Retry** button.
- **API:** `POST GetRMDaywiseData` with `{ ClientID = empCode }`.
- **Response structure:** `AGICMeeting[] → { MeetingDay ("Day1"/"Day2"/"Day3"), MeetingSlot[] → { MeetingSlotTime, Meeting[] } }`.
- **Meeting fields:**
  - `Empcode`, `Name`
  - `fund_id`, `fund_name`
  - `client_id`, `client_name`
  - `company_name`, `room_no`
  - `contact_name1`
  - `start_time`
  - `Nature_of_meeting`
  - `rep[] {NAME, DESIGNATION}`
  - `MeetingLastModified`
- **Offline:** the last good response is cached as JSON in `@OverViewData` and shown if the API fails.

> `fragment_overview.xml` also contains Day-wise / Client-wise toggle buttons, but that container is `gone`. The bottom tab handles that switch instead.

### 3.5 Client Wise Tab
`rmclientwisepager/RmClientOverviewFragment.kt`, `rmclientwise/RmClientWiseFragment.kt`, `ExpandableClientViewAdapter.kt`

**Purpose:** the same meetings as Time Wise, regrouped by **client fund → fund representative**.

- **Tabs:** DAY 1 / DAY 2 / DAY 3.
- **Each day** is an expandable list of **funds**, sorted by name. Only one fund is open at a time.
  - Inside a fund, there is one block per **fund representative** (`FundRepresentativeName`).
  - Each block lists that person's meetings. Each meeting row shows:
    - Slot time
    - Room no.
    - Corporate name
    - First corporate representative, plus **"...N More"**
    - Meeting-type icon
- Empty and error states are the same as Time Wise.
- **API:** `POST GetRMClientwiseData` with `{ ClientID = empCode }`.
- **Response structure:** `AGICMeeting[] → { MeetingDay, FundList[] → { FundID, FundName, FundRepresentative[] → { FundRepresentativeName, MeetingSlot[] → { MeetingSLotTime, MeetingList[] } } } }`.
- **Meeting fields:**
  - `CorporateName`
  - `room_no`
  - `start_time`
  - `Nature_of_meeting`
  - `CorporateRep[] {Name, Designation}`
  - …

### 3.6 Representatives Dialog
`overview/OverviewRepDialogFragment.kt`, layout `fragment_schedule_rep_dialog.xml`

- Opens from the **"...N More"** link on a meeting row.
- Titled **"Representatives"**, with a close (X) button.
- Lists every corporate representative's **name and designation**.

### 3.7 Logout
`MOSLCommonActivity.logoutCustomer()` / `doLogout()`

1. A confirmation dialog appears (*"Do you want to logout?"*), with **Logout / Cancel** buttons.
2. All system notifications from the app are cleared.
3. `POST TokenDeregistration` is called with `{ fcmToken, appId (ANDROID_ID), platform: "Android", clientId: empCode }`. API errors are ignored, so logout always goes ahead.
4. The user session (`user_info`, `pdf_link`) and all cached data preferences are cleared (schedule, overview, panel, bytes, corporate schedule, notifications, feedback status, and so on).
5. The app returns to the **Login** screen.

---

## 4. Features Present in Code but Not Reachable in the RM UI

These screens are fully or partly built and registered in navigation (`menu/MenuGetter.kt`). However, the current RM UI has **no tab, menu, or button that opens them**. This is because the RM shell only adds two bottom tabs, the side drawer is empty, and `ActivityNavigationHelper.loadIntent()` is never called. They appear to be shared with the Client/Corporate versions of the app, or kept for later use.

| Page ID | Screen | What it does |
|---|---|---|
| 1 | **Schedule** (`schedule/`) | Today's meetings for the logged-in user, sorted by time. Each row shows time, company, representative, venue (room), and meeting type. The current or next meeting has a blinking blue dot. Tapping the time offers **Add to Calendar**. API `GetScheduleAPI` also returns `PDFLink`, `feedbackPending`, and `notificationPending`. |
| 3 / 7 | **Panel Discussions** (`panelpager/`, `panel/`) | Speakers per day: photo, name, time, and designation. The speaker intro expands, and the name or time offers **Add to Calendar**. API `GetPanelDetails`. |
| 4 | **Bytes** (`bytes/`) | Short text updates grouped by date. Pull-to-refresh, plus one automatic refresh after 120 s. API `GetbyteDetails`. |
| 5 | **PDF** (`pdf/`) | Confirmation dialog, then downloads the event PDF (`PDFLink`) with `DownloadManager`. |
| 8 | **Notes** (`notes/`) | Empty stub. |
| 9 | **Notification History** (`notification/`) | Lists created, updated, and cancelled meeting notifications, showing new and previous times, with a "(N Reps)" dialog. API `NotificationHistory`. |
| 10 | **Corporate Schedule** (`corporatepager/`, `corporateschedule/`) | Corporate users' slot-wise schedule with attendee funds and representatives, plus local **search** by fund or client name. API `GetCorporateSchedule`. |
| 11 | **Feedback** (`feedback/`) | Dynamic form with **rating**, **options (checkbox)**, and **input (text)** questions. APIs `GetFeedbackQuestions` and `SubmitFeedback`. |
| – | **Newsletter / Brochure** (`newsletter/NewsLetterActivity`) | Expandable brochure list with images and headlines, plus "Skip to login". API `GetBroucherDetails`. The route from Splash is commented out. |
| – | **Contact RM** (`contactrm/`) | Dialog listing RM names and numbers, which opens the dialer. The toolbar call icon is commented out. |
| – | **Demo** (`demo/`) | Leftover MVVM template (`QMS2API/api/Login/authorize`). Not used. |

Role-based home routing (`ScreenNavigatorImpl.openHome()`) would send `roomNo == "Corporate"` users to Corporate Schedule and everyone else to Schedule. It is not used in the RM flow.

---

## 5. Push Notifications (FCM)

`service/MessageReceiverIntentService.kt`, `fcm/FcmTokenSyncHelper.kt`

- **On a new token:** the app subscribes to the FCM topic **`agic`** and stores the token in the `@FcmToken` pref.
- **On a message:** the app reads the data-payload keys `title`, `message`, and `category`, and shows a high-priority notification on channel `my_channel_01`.
- **On tap:** the app opens `MOSLCommonActivity` with the `category` extra. In the current RM build this lands on **Time Wise**, not on Notification History (see §11).
- **Token registration:** `GetTokenForClient` exists in `FcmTokenSyncHelper`, but its call site is commented out. So the backend only learns the token at logout (deregistration), and RMs rely on the **topic** broadcast.

---

## 6. Firebase Remote Config

`data/RemoteConfigModel.kt`, `SplashActivity.checkVersion()`

- **Key:** `agic_init`. The value is a JSON string, cached in the `@RemoteConfigData` pref.
- **Minimum fetch interval:** 1 hour.
- **Schema:**

  ```json
  {
    "splash": "...", "logo": "...", "conferenceLogo": "...",
    "year": "...", "conferenceName": "...", "tabSize": ...,
    "android": { "version": "...", "releaseNote": "...", "isMandatory": true, "appLink": "..." }
  }
  ```

- **Current usage:** the value is fetched and stored, but the splash image, header logos, and **force/optional update dialog** are all commented out. Navigation does not wait for the fetch.

---

## 7. Backend APIs

Base URL (internal and production flavours): `https://agic.motilaloswal.com/AGIC_MobileAPI/api/`
Defined in `service/mosl_api/src/main/java/com/mosl/data/api/AGICApi.kt`.

| Endpoint | Request | Used by | Active in RM UI |
|---|---|---|---|
| `POST GetRMData` | `{EmpId, DeviceID}` | Login | ✅ |
| `POST GetRMDaywiseData` 🕓 | `{ClientID}` | Time Wise tab | ✅ |
| `POST GetRMClientwiseData` 🕓 | `{ClientID}` | Client Wise tab | ✅ |
| `POST TokenDeregistration` | `{fcmToken, appId, platform, clientId}` | Logout | ✅ |
| `POST GetTokenForClient` | `{fcmToken, appId, platform, clientId}` | FCM token sync | ❌ (call commented out) |
| `POST GetScheduleAPI` 🕓 | `{ClientID, schedule, timestamp}` | Schedule | ❌ |
| `POST GetCorporateSchedule` 🕓 | `{ClientID, timestamp}` | Corporate Schedule | ❌ |
| `POST GetPanelDetails` 🕓 | – | Panel | ❌ |
| `POST GetbyteDetails` 🕓 | `{ByteTimeStamp, ScheduleTimeStamp, ClientId}` | Bytes | ❌ |
| `POST NotificationHistory` 🕓 | `{ClientID, Role}` | Notification History | ❌ |
| `POST GetFeedbackQuestions` | `{ClientID, Role}` | Feedback | ❌ |
| `POST SubmitFeedback` | `{userId, role, answers[]}` | Feedback | ❌ |
| `POST GetBroucherDetails` | – | Newsletter | ❌ |
| `POST GetClientIDOver` / `GET GetRMDaywiseData?ClientId=` | `{ClientID, Over}` | Legacy overview | ❌ |
| `POST QMS2API/api/Login/authorize` | `{authType, password, employeeId, ipAddress}` | Demo | ❌ |

🕓 = sends the header `Cache-For: 240`, which `CacheInterceptor` turns into a 4-hour HTTP cache (`Cache-Control: max-age`).

**Common response wrapper** (`BaseResponseAgic<T>`): `Message`, `Response` ("true" means success), `IsActive`, `Data`, `PDFLink`, `notificationPending`, `feedbackPending`.

**Networking extras** (`core_data`):
- `HeaderInterceptor`, `EncodingInterceptor`, and `CacheInterceptor`.
- `EncryptionInterceptor`, which also records server `Date` headers for the schedule cache.
- Certificate pinning through `CertPinProviderImpl` (per flavour).
- An extended read timeout (latest commit).

---

## 8. Local Storage and Caching

**User session:** SharedPreferences file `<package>.user_manager`.

| Key | Content |
|---|---|
| `user_info` | Logged-in `RmUser` (JSON) |
| `pdf_link` | Event PDF URL |
| `news_letter_state` | Newsletter skipped flag |

**Offline data caches:** each one holds the last successful response as JSON, uses a qualifier annotation from the `annotations/` module, and is cleared on logout.

| Annotation | Used for |
|---|---|
| `@OverViewData` | Time Wise / Client Wise |
| `@ScheduleData`, `@LastScheduleDate` | Schedule |
| `@CorporateScheduleData`, `@LastCorporateScheduleDate` | Corporate Schedule |
| `@PanelData` | Panel |
| `@LastBytesData`, `@LastBytesDate` | Bytes |
| `@NotificationData`, `@LastNotificationDate`, `@NotificationCount` | Notifications |
| `@FeedbackPendingStatus` | Feedback |
| `@RemoteConfigData`, `@ImageSplashUrl` | Remote config |

---

## 9. Architecture and Modules

**Pattern:** MVP. Each feature has a `Contract` (View interface), a `Presenter` (RxJava streams wrapped in a `UiModel` with progress, success, and failure states), and a `Fragment`. Data flows `Fragment ⇄ Presenter → Repository (domain interface) → RepositoryImpl (data) → AGICApi (Retrofit)`, with a Mapper converting API models into domain models.

**DI:** Dagger 2 with dagger-android. `ActivityBuilder`, `FragmentProvider`, and a `*Module` per feature. The `debug` and `release` source sets each provide their own `ApplicationComponent` and `MOSLApplicationImpl`.

**Navigation:**
- `menu/MenuGetter.kt` maps page IDs (`constants/NavigationConstants.kt`) to fragments.
- `AppFragmentResolver` and `ScreenNavigatorImpl` drive fragment transactions through the `navigator` artifact.

| Module | Role |
|---|---|
| `app` | RM application: activities, fragments, presenters, DI wiring |
| `app_user` | Login repository, `UserManager`, user cache and prefs |
| `domain` | Repository interfaces and domain models |
| `data` | Repository implementations and mappers |
| `service/mosl_api` | Retrofit API interface (`AGICApi`) and request/response models |
| `service/mock_data` | Mock API implementation |
| `core_data` | OkHttp/Retrofit setup, interceptors, encryption, preference DI |
| `core_ui` | Shared UI base classes, strings, locale manager |
| `shared` | Utilities: date formats, device ID, add-to-calendar, and so on |
| `annotations` | Dagger qualifiers for preferences |
| `mosl_artifact/*` | Local copies of Motilal Oswal in-house libraries: `appcore`, `appcoreui`, `navigator`, `moslcommons`, `groupie_extensions`, `validator`, `rx_preferences`, `flashbar`, `tableview`, `tokenmanager`, `debugview`, and others |
| `barcode` | ZXing barcode scanner (not used by RM screens) |

---

## 10. Build Variants and Configuration

| Flavour | App ID | Version (from `version.properties`) | Signing |
|---|---|---|---|
| `internal` (UAT) | `com.mosl.mobile.rm.internal` | `name` / `code` (1.0.3 / 3) | `uat` alias in `agicapp.jks` |
| `production` | `com.mosl.mobile.rm` | `prodName` / `prodCode` (1.0.1 / 1001) | `prod` alias in `agicapp.jks` |

- **Build types:**
  - `debug`: suffix `.debug`, Crashlytics off, debug drawer and Stetho included.
  - `release`: Crashlytics on, minify off.
- **Generated flag:** `BuildConfig.LOGOUT_ON_UPDATE` comes from `clearUserLogin` / `prodClearUserLogin`.
- **Java/Kotlin:** Java 17, Kotlin JVM toolchain 17.
- **APK name:** `app-<variant>-<versionName>.apk`.
- **Signing secrets:** read from `keystore.properties`.

---

## 11. Known Issues and Observations

These were found while reviewing the code. Items 1–4 affect the **active** RM screens; the rest are in code that is currently unreachable.

1. **Shared cache key between tabs.** Time Wise and Client Wise both write to `@OverViewData` with different JSON types. When offline, a tab can read the other tab's data, which may fail to parse or show wrong data.
2. **Crash risk on empty lists.** Overview and Client-wise rows read `rep[0]` / `meeting[0]` without checking. `OverviewPagerMapper` falls back to `AGICMeeting[2]` when the days don't match. If the server returns empty or partial data, the app can crash.
3. **Notification tap does not open Notification History.** `ActivityNavigationHelper.loadIntent()` is never called, so tapping a push always opens Time Wise.
4. **FCM token is never registered.** The `GetTokenForClient` sync call is commented out. Only topic (`agic`) pushes reach RMs.
5. **Corporate Schedule would crash.** `CorporatePagerFragment.pagerSelection()` and `CorporateScheduleFragment` split an empty `dayArr = ""` and read index `[1]` / `[2]`, which throws `IndexOutOfBoundsException`. The slot RecyclerView binding is also commented out.
6. **Add to Calendar.** `AGICAppUtils.addToCalendart()` passes the start and end times as Strings (the calendar expects epoch milliseconds) and sets `EXTRA_EVENT_ALL_DAY = true`. The event is likely saved as all-day without the correct times.
7. **Feedback checkbox.** Unchecking an option does not remove it from the answers, because the remove call doesn't match the stored entry. The option is submitted as selected.
8. **Bytes duplicates.** `lastBytesDate` is never saved, so every fetch sends `"New"` and appends the same items to the cache again.
9. **Navigation map gap.** `MenuGetter.isHandled()` is missing `NAVIGATE_TO_RM_CLIENT_CHILD` (13), so the resolver returns `null` for that ID.
10. **Remote config not applied.** The splash image, logos, and force-update dialog are commented out.
11. **No API authentication.** Requests carry only `empCode` in the body. `AuthorizationInterceptor` is a no-op.
12. **Unused side drawer.** `DrawerMenuView` is not in any layout, and the toolbar has no navigation icon, so the drawer code (`openMenuDrawer()`) can never be used.
