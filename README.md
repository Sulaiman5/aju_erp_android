# AJU ERP — Android app (WebView shell)

A small native Android app that opens the web ERP. Every screen comes from the server, so a
change on the server reaches the app at once. A new APK is needed only when **this folder**
changes (name, icon, start URL, `MainActivity.java`).

| Setting | Where | Now |
|---|---|---|
| App name | `app/src/main/res/values/strings.xml` → `app_name` | AJU ERP |
| Start URL | `strings.xml` → `start_url` | `http://192.168.0.41:8081/aju-erp/` |
| User-Agent suffix | `strings.xml` → `user_agent_suffix` | `AJUERPAndroid` |
| Package ID | `app/build.gradle` → `applicationId` (and `namespace`) | `com.asl.ajuerp` |
| Icon | `app/src/main/res/mipmap-*/ic_launcher*.png` | from `aju-erp.png` |

Java · Gradle 8.5 · JDK 17 · compileSdk/targetSdk 34 · minSdk 24 (Android 7.0+).

## What the app does
- `http://` servers work (`usesCleartextTraffic="true"`).
- Login stays after the app is closed (cookies saved on pause).
- Pull down at the top of a page to reload.
- File inputs open the file picker or the camera.
- PDF / Excel / report downloads go to the phone's **Download** folder (with the login cookie).
- No network → "Cannot reach the server" screen with **Retry**.
- **Back button**: goes back through ERP pages, but never back to Login. On Home (or the page right
  after login), or when the previous page is Login: "Press back again to exit AJU ERP", and a
  second back within 2 seconds closes the app.
- The web pages see `AJUERPAndroid` in the User-Agent, so the ERP can tell it runs inside the app.
- Plain `http://` only: no PWA, no service worker, no HTTPS needed.

## Phone and server on the same network
`192.168.0.41` is a LAN address: the phone must be on the **same Wi-Fi / office network** as the
server PC, and Windows Firewall on the server must allow inbound TCP **8081**
(admin PowerShell: `New-NetFirewallRule -DisplayName "AJU ERP 8081" -Direction Inbound -Protocol TCP -LocalPort 8081 -Action Allow`).
Test first in the phone's Chrome: `http://192.168.0.41:8081/aju-erp/login` must open.
For use outside the office, put the public address in `start_url` and rebuild.

## Build the APK on GitHub (no Android Studio)

1. Create a repository on <https://github.com/new> (Private is fine), e.g. `aju-erp-android`.
2. Upload **the contents of this folder** (not the folder itself), so `app/`, `.github/`,
   `build.gradle`, `settings.gradle` sit at the top of the repository. Either:
   - **Web:** *Add file → Upload files*, drag everything in, *Commit changes*.
     The `.github` folder is hidden in Windows Explorer: turn on *View → Hidden items* first,
     or create `.github/workflows/build-apk.yml` with *Add file → Create new file* and paste it.
   - **Git:**
     ```
     cd D:\AJU-ERP-V1.0.0\aju_erp_android
     git init -b main
     git add .
     git commit -m "AJU ERP Android app"
     git remote add origin https://github.com/<you>/aju-erp-android.git
     git push -u origin main
     ```
3. Open the repository's **Actions** tab. "Build APK" starts by itself on every push to `main`
   (or click **Build APK → Run workflow**). It takes about 3–5 minutes.
4. Open the finished run (green tick) → scroll to **Artifacts** → download `AJU-ERP-apk-<n>`.
5. Unzip it: `AJU-ERP-1.0.<n>-release.apk`. Send it to the phone, open it, allow
   *Install unknown apps* when Android asks.

## Signing (do this once, before giving the app to users)
Without a keystore each cloud build is signed with a new throw-away key, so a phone must
**uninstall** the old app before installing a newer one (and loses its login). With your own
keystore, new APKs install over the old one.

1. Make a keystore once on your PC (keep the file and passwords safe, never upload the file):
   ```
   "C:\Program Files\Java\jdk-17\bin\keytool" -genkeypair -v -keystore aju-erp.jks -alias ajuerp -keyalg RSA -keysize 2048 -validity 10000
   ```
2. Turn it into text (PowerShell):
   ```
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("aju-erp.jks")) | Set-Clipboard
   ```
3. GitHub repository → **Settings → Secrets and variables → Actions → New repository secret**:
   `KEYSTORE_BASE64` (paste), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (`ajuerp`), `KEY_PASSWORD`.
4. Run the workflow again. From now on every APK has the same signature.

## Build on this PC (optional)
```
set JAVA_HOME=C:\Program Files\Java\jdk-17
gradlew.bat assembleRelease
```
APK: `app\build\outputs\apk\release\`. Needs the Android SDK path in `local.properties`
(`sdk.dir=C\:\\Android\\Sdk`; this file is not uploaded).
