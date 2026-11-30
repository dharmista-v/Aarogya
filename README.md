# Aarogya

An Android app for tracking **calories in vs. calories out**, with a daily analysis of the difference.
Food can be logged from photos, typed descriptions or a built-in food list; calories burned come from
WHOOP, a base-burn estimate, or activities you log yourself. Much of the AI runs on the phone.

## Screenshots

Captured on the Android emulator with sample data.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/day.png" width="250" alt="Day screen with calories left, in, out, deficit and carbs, protein, fibre"><br><sub><b>Day</b>: balance and nutrients</sub></td>
    <td align="center"><img src="docs/screenshots/day-sleep.png" width="250" alt="Day screen with WHOOP sleep stages and the supplements checklist"><br><sub><b>Day</b>: sleep and supplements</sub></td>
    <td align="center"><img src="docs/screenshots/day-meals.png" width="250" alt="Day screen meals with nutrients and a logged activity"><br><sub><b>Day</b>: meals and activities</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/add-food.png" width="250" alt="Add food sheet with a typed meal split into items with units"><br><sub><b>Add food</b>: typed meal split into items</sub></td>
    <td align="center"><img src="docs/screenshots/common-foods.png" width="250" alt="Add food sheet listing common foods with an Add button each"><br><sub><b>Add food</b>: common foods, one tap</sub></td>
    <td align="center"><img src="docs/screenshots/foods.png" width="250" alt="Foods tab listing every logged food with nutrients and Gemini or Manual tags"><br><sub><b>Foods</b>: everything logged</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/trends-week.png" width="250" alt="Trends this week with a 7-day in vs out chart and weekly averages"><br><sub><b>Trends</b>: this week</sub></td>
    <td align="center"><img src="docs/screenshots/trends-sleep.png" width="250" alt="Trends sleep card with average sleep and nights, and the daily balance list"><br><sub><b>Trends</b>: sleep and daily balance</sub></td>
    <td align="center"><img src="docs/screenshots/trends-overall.png" width="250" alt="Trends overall with estimated weight change, nutrients and weekly in vs out"><br><sub><b>Trends</b>: overall</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/trends-overall2.png" width="250" alt="Overall food types and activities breakdown"><br><sub><b>Trends</b>: food types and activities</sub></td>
    <td align="center"><img src="docs/screenshots/chat.png" width="250" alt="Chat answering questions about the day, sleep and nutrients from the data"><br><sub><b>Chat</b>: answers from your data</sub></td>
    <td align="center"><img src="docs/screenshots/weight.png" width="250" alt="Weight tab with latest weight, changes and a 90-day chart"><br><sub><b>Weight</b>: from Google Health</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/weight-pin.png" width="250" alt="Weight tab locked behind a PIN"><br><sub><b>Weight</b>: protected by a PIN</sub></td>
    <td align="center"><img src="docs/screenshots/settings.png" width="250" alt="Settings with daily targets and meal reminders"><br><sub><b>Settings</b>: targets and reminders</sub></td>
    <td align="center"><img src="docs/screenshots/supplements.png" width="250" alt="Settings supplements list with times and reminder switches"><br><sub><b>Supplements</b>: daily reminders</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/backup.png" width="250" alt="Backup settings with Google backup and the file backup"><br><sub><b>Backup</b>: Google and file backup</sub></td>
    <td align="center"><img src="docs/screenshots/backup-restore.png" width="250" alt="Restore confirmation with the backup date and food count"><br><sub><b>Restore</b>: confirm before replacing</sub></td>
    <td></td>
  </tr>
</table>

**Pixel Watch** (Wear OS emulator, sample data)

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/watch-today.png" width="180" alt="Watch app with today's deficit, sleep and a Log food button"><br><sub><b>Today</b>: balance, sleep, log food</sub></td>
    <td align="center"><img src="docs/screenshots/watch-food.png" width="180" alt="Watch app listing today's foods and supplements"><br><sub><b>Food and supplements</b></sub></td>
    <td align="center"><img src="docs/screenshots/watch-trends.png" width="180" alt="Watch app with a 7-day calorie chart"><br><sub><b>Last 7 days</b></sub></td>
    <td align="center"><img src="docs/screenshots/watch-tile.png" width="180" alt="Watch tile with today's deficit and sleep"><br><sub><b>Tile</b></sub></td>
  </tr>
</table>

## Features

**Logging food**
- **Photos**: Gemini lists every food in the photo with a portion and calorie estimate. Offline or
  when Gemini is off, on-device models suggest dishes instead (a ~2,000-dish recognizer and SmolVLM).
- **Text**: "2 rotis and a bowl of dal" is split into items instantly; SmolLM2 or Gemini handles
  descriptions the rule parser can't place.
- **Food list**: ~250 common foods, including many Indian and Mexican dishes.
- **Quantities in any unit**: the food's own unit (taco, roti, fillet), weight (g, kg, oz, lb) or
  volume (ml, L, fl oz, cup, tbsp, tsp).
- **Background queue**: save without waiting; unclassified entries are retried up to 5 times, then
  offered as on-device suggestions or a "describe it" box.

**Tabs**
- **Day**: calories left, in / out / net, a daily analysis, and the day's meals and activities.
- **Foods**: every food ever logged, with search, edit, bulk delete, full-screen photos, and a tag for
  how each was classified (Gemini / LLM / Manual).
- **Weight**: weight in kg from the Google Health API, behind a 4-digit PIN.
- **Trends**: *This week* (7-day chart and daily balance) or *Overall* (weekly in/out, balance,
  day-of-week, food types, meals, top foods).
- **Chat**: ask about your data, including sleep. Common questions are answered exactly from your
  numbers; the on-device model gets each of the last 7 days (in, out, net, sleep) as context. Anything
  else goes to an on-device model (SmolLM2 or Gemma 3), picked from the top of the Chat tab.

**Also**
- WHOOP sync on every app open for measured daily burn, workouts and sleep (time asleep, stages,
  performance), shown on the Day screen and in Trends.
- Meal reminders that only fire if that meal isn't logged yet.
- Supplement reminders: add supplements with a dose and time in Settings; the notification has
  **Done** and **Snooze 5 min**, and the Day screen shows what you took with a 7-day record.
- One tracking time zone (default US Central) so travel doesn't shift days.
- Status dots for WHOOP and Google Health next to the app name.
- A home-screen widget with today's deficit or surplus (in minus out), updated as you log.
- A Wear OS app for Pixel Watch: today's balance, today's foods, a 7-day trend, a supplements
  checklist (ticks sync back to the phone) and a tile. **Log food** takes speech or typing and sends
  it to the phone, where Gemini works out the calories. Reminders with Done / Snooze also show on the
  watch.
- Backup: automatic Google backup of your data and settings (restored on reinstall or a new phone),
  plus an optional file backup in Drive that also keeps meal photos.

## Building

Requirements: Android Studio with its bundled JDK, Android SDK 37, a device or emulator on Android 8.0+
(`minSdk 26`).

```sh
./gradlew :app:assembleDebug          # build
./gradlew :app:installDebug           # install on a connected device
./gradlew :app:testDebugUnitTest      # unit tests
./gradlew :wear:assembleDebug         # Wear OS app (wear/build/outputs/apk/debug/wear-debug.apk)
```

### Pixel Watch
The watch app has the same package name as the phone app and must be signed with the same key (both
debug builds from one machine are), or the two won't see each other. To install it:
1. On the watch: **Settings → System → About → Versions**, tap **Build number** 7 times, then
   **Settings → Developer options → Wireless debugging** on.
2. Tap **Pair new device** and run `adb pair <ip:port> <code>` with what the watch shows, then
   `adb connect <ip:port>` with the address under Wireless debugging.
3. `adb -s <ip:port> install -r wear/build/outputs/apk/debug/wear-debug.apk`.

Open Aarogya on the phone once to send today's numbers; after that the phone updates the watch
whenever you log something.

Debug builds include `arm64-v8a` and `x86_64`; release builds are `arm64-v8a` only to keep the APK
small (ONNX Runtime's native library is ~34 MB per ABI).

## Configuration

Secrets go in `local.properties` (git-ignored, never committed). Every key is optional; the related
feature shows setup instructions in Settings until it's configured.

```properties
GEMINI_API_KEY=...            # Google AI Studio key, for photo/text analysis
GEMINI_MODEL=gemini-3.8-flash # optional; falls back to gemini-3.5-flash-lite when overloaded
WHOOP_CLIENT_ID=...
WHOOP_CLIENT_SECRET=...
```

Keys in `local.properties` are compiled into the app, so anyone with the APK can extract them. That's
fine for personal use; a public release should call these APIs through a small backend instead.

### WHOOP
Create an app at [developer-dashboard.whoop.com](https://developer-dashboard.whoop.com) with redirect
URI `aarogya://whoop-callback` and scopes `read:cycles`, `read:workout`, `read:sleep`, `offline`. New WHOOP apps are
limited to 10 connected users until approved.

### Google Health (weight)
Sign-in uses Android's built-in Google authorization, so no secret ships in the app. In your Google
Cloud project:
1. Enable the **Google Health API**.
2. Add the scope `https://www.googleapis.com/auth/googlehealth.health_metrics_and_measurements.readonly`.
3. Create an **Android** OAuth client with package `com.example.aarogya` and your signing key's SHA-1
   (`keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`).
4. Keep the app in *Testing* and add your account as a test user (Google Health scopes are
   restricted; public apps need Google's security review).
5. Sign in to the Google Health app on the phone once, then **Weight → Connect Google Health**.

`UNREGISTERED_ON_API_CONSOLE` during sign-in means the package name or SHA-1 doesn't match the
Android client.

### Google backup (automatic)
Android's own backup copies the database and settings to your Google account about once a day
(end-to-end encrypted, so the phone needs a screen lock) and restores them when Aarogya is reinstalled
or set up on a new phone. Check it in Android **Settings → System → Backup**. Meal photos are left out
to stay under Google's 25 MB per-app limit; account tokens, the PIN and model downloads are never
copied. Rules are in `app/src/main/res/xml/data_extraction_rules.xml`.

### Google Drive (file backup, with photos)
No setup needed. **Settings → Backup → Choose backup file** opens the system file picker; choose
Google Drive and a folder. The app gets access to that one file only and overwrites it on each
backup (Drive keeps earlier versions for a while). To restore, tap **Restore** and pick the file.
WHOOP and Google Health links and the Weight PIN are not backed up.

Backup deliberately doesn't use a Drive sign-in scope: Google sign-in on Android returns one token
carrying every scope the app has been granted, and the Google Health API rejects tokens that include
non-Health scopes.

### On-device models
Downloaded from Settings on demand (not bundled):

| Model | Size | Used for |
|---|---|---|
| SmolLM2 360M / 135M (ONNX int8) | 365 / 137 MB | meal text parsing, chat |
| Gemma 3 1B / 270M (ONNX 4-bit) | 860 / 324 MB | meal text parsing, chat |
| SmolVLM 256M (ONNX int8) | 263 MB | describing plate photos |
| AIY food classifier (TFLite) | 21 MB | naming dishes in photos |

## Project structure

```
app/src/main/java/com/example/aarogya/
├── data/          SQLite store, food table, parser, units, analysis, chat answers, PIN, time zone
├── llm/           tokenizers, SmolLM2 / Gemma 3 and SmolVLM ONNX runners, model downloads
├── vision/        photo storage and ML Kit labeling
├── gemini/        Gemini REST client (photo and text → foods with calories)
├── classify/      background classification queue (WorkManager)
├── whoop/         WHOOP OAuth and sync
├── googlehealth/  Google Health weight sync
├── backup/        Google Drive backup and restore
├── reminders/     meal reminder alarms and notifications
├── watch/         sends today's numbers to the Wear OS app, receives supplement ticks
├── ui/            Compose screens and components
├── MainActivity.kt, MainViewModel.kt, AarogyaApp.kt
app/src/main/assets/foods.csv   nutrition table (kcal per 100 g, serving size)
wear/                           Wear OS app: balance, supplements checklist, tile
```

Built with Kotlin, Jetpack Compose (Material 3), plain SQLite, ONNX Runtime, ML Kit and WorkManager.

## Limitations

- Calories are estimates. Food-list values assume typical home preparation; Gemini's are its own
  estimates. Volume units assume about 1 g per ml, and a cup is 240 ml.
- The on-device LLMs are small: reliable for naming foods and amounts, not for calorie numbers or
  advice. Chat answers from them are marked "may be inaccurate". Gemma 3 is used under Google's
  Gemma Terms of Use.
- Photos sent to Gemini leave the device; the Settings switch turns this off.
- Carbs, protein and fibre come only from Gemini, so foods logged from the food list or on-device
  models have none.
- The package name is still the template's `com.example.aarogya`.
