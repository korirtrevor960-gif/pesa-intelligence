# Windows setup (Windows 10 64-bit, 8 GB RAM)

Everything below is for a physical-phone workflow. No emulator is needed.

## 1. Quickest path: let GitHub build the APK

Every push to `main` runs the **Android** workflow. Open the repo on GitHub, go to **Actions**, open the latest run and download the **pesa-intelligence-debug-apk** artifact (a zip containing `app-debug.apk`). Copy it to your phone and install. This needs nothing installed on your PC.

## 2. Local Android build

1. **JDK 17**: install Eclipse Temurin 17 (https://adoptium.net). Verify: `java -version` shows 17.
2. **Android Studio** (current stable): install, then open **More Actions > SDK Manager** and install:
   - Android SDK Platform **35**
   - Android SDK Build-Tools **35.0.0** (or latest 35.x)
   - Android SDK Platform-Tools (provides `adb`)
3. **Environment variables** (Settings > System > About > Advanced system settings > Environment Variables):
   - `ANDROID_HOME` = `C:\Users\<you>\AppData\Local\Android\Sdk`
   - Add `%ANDROID_HOME%\platform-tools` to `Path`.
4. **Memory tip for 8 GB**: close the browser while building. Gradle is already limited to 2 GB in `android/gradle.properties`.
5. Build (from the repo's `android` folder, in Command Prompt):
   ```
   gradlew.bat test
   gradlew.bat assembleDebug
   ```
   Output: `android\app\build\outputs\apk\debug\app-debug.apk`

## 3. Install on your phone

1. On the phone: Settings > About phone > tap **Build number** 7 times, then Settings > Developer options > enable **USB debugging**.
2. Connect by USB and accept the fingerprint prompt on the phone.
3. `adb devices` should list the phone, then:
   ```
   adb install -r android\app\build\outputs\apk\debug\app-debug.apk
   ```
   Or copy the APK to the phone and open it (allow "Install unknown apps" for your file manager).

Debug builds install as `ke.pesa.intelligence.debug`, so they can sit beside a future release build.

## 4. Signed release APK (later phases)

You create and keep your own signing key; it is never stored in git.
```
keytool -genkeypair -v -keystore pesa-release.jks -alias pesa -keyalg RSA -keysize 2048 -validity 10000
```
Create `android\keystore.properties` (git-ignored):
```
storeFile=pesa-release.jks
storePassword=...
keyAlias=pesa
keyPassword=...
```
Then `gradlew.bat assembleRelease`. **Back up the .jks file and passwords**: losing them means you cannot update installed copies.

## 5. Backend (Python)

1. Install **Python 3.12** from python.org (tick "Add to PATH").
2. From the `backend` folder:
   ```
   python -m venv .venv
   .venv\Scripts\activate
   pip install -r requirements-dev.txt
   pytest -q
   ```
3. Run locally with SQLite (no database install needed):
   ```
   set PESA_DATABASE_URL=sqlite:///./pesa_dev.db
   uvicorn app.main:app --reload
   ```
   Open http://127.0.0.1:8000/api/v1/docs
4. **PostgreSQL / Docker**: Docker Desktop on 8 GB RAM is heavy (needs WSL2). Prefer SQLite for development and use Docker or a Linux server only for deployment. To use Docker: copy `.env.example` to `.env`, fill in the secrets, then `docker compose up --build`.

## 6. Android 13+ note (needed from Phase 2)

Sideloaded apps cannot receive SMS until you allow restricted settings: Settings > Apps > Pesa Intelligence > ⋮ menu > **Allow restricted settings**, then grant the SMS permission inside the app. Exact menu names vary by phone brand.
