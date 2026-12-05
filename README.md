# Jagan's Family Connect – Android app (WebView)

Loads https://rudraradha.github.io/JaganFamilyconnect/ inside a native Android app.
The website and its backend are not modified.

**Change the website URL:** `app/src/main/java/com/jagan/familyconnect/AppConfig.kt` → `WEBSITE_URL`
(extra in-app domains go in `EXTRA_ALLOWED_HOSTS`).

## 1. Open the project
1. Install Android Studio (latest stable) from https://developer.android.com/studio
2. File → Open → select the `JagansFamilyConnect` folder.
3. Wait for "Gradle sync" to finish (first time downloads Gradle + the Android SDK 35; accept any prompts).
   If Android Studio offers to update the Android Gradle Plugin, you can accept.

## 2. Debug APK (quickest, for testing)
Menu: **Build → Build Bundle(s) / APK(s) → Build APK(s)** → click **locate** in the popup.
File: `app/build/outputs/apk/debug/app-debug.apk`

Command line (after Android Studio has synced once): `./gradlew assembleDebug`

## 3. Release APK (for daily use / sharing)
**a) Create a signing key (once). Back it up – you need the same key for every future update.**
Build → Generate Signed App Bundle / APK → APK → Create new… (or from a terminal:
`keytool -genkeypair -v -keystore jagan-family-connect.jks -keyalg RSA -keysize 2048 -validity 10000 -alias familyconnect`)

**b) Tell Gradle about it:** copy `keystore.properties.example` to `keystore.properties`, fill in the
file name, passwords and alias. Keep the `.jks` file in the project root. Never share or upload these files.

**c) Build:** Build → Generate Signed App Bundle / APK → APK → release, or `./gradlew assembleRelease`
File: `app/build/outputs/apk/release/app-release.apk`

(If you skip step b, the release build is signed with the debug key: fine for your own phone, not for Google Play.)

## 4. Install on your Android phone
1. Copy the APK to the phone (USB, Google Drive, WhatsApp to yourself, email…).
2. Open it from the Files app. When asked, allow "Install unknown apps" for that app (Settings → Apps → Special access).
3. Tap Install → Open.
Or with USB debugging on: `adb install -r app-release.apk`

## 5. When the website changes
Website content/design/features: **nothing to do.** The app loads the live site, so a normal GitHub Pages
update appears the next time the app opens or reloads.
Rebuild the APK only when you change the URL, name, icon, permissions or app code:
1. Edit the file, 2. in `app/build.gradle.kts` raise `versionCode` (2, 3, …) and `versionName`,
3. build the release APK with the SAME keystore, 4. install it over the old app (data and login are kept).

## Limitations
- Web "push" notifications / the Notification API do not work in a WebView. The 🔔 inside the site works as a normal page element. Real phone notifications need Firebase Cloud Messaging plus changes to the website/backend.
- Pages that need Google/Facebook sign-in popups often refuse to run in a WebView (Google blocks it). Email/password login is unaffected.
- Links to other websites open in the phone's browser by design.
- Files created in the page with JavaScript (blob) are saved with a generated name.
- The app needs internet; there is no offline mode unless the website itself provides one.

## Build the APK without installing anything (GitHub)
1. Create a new GitHub repository (e.g. `JagansFamilyConnectApp`) and upload ALL files from this folder, including the hidden `.github` folder.
2. Open the repository → **Actions** tab → **Build Android APK** → **Run workflow** (it also runs automatically on every upload).
3. When the run shows a green tick (about 5 minutes), open it and download **Jagans-Family-Connect-APK** under *Artifacts*. Unzip it to get `app-debug.apk`.
