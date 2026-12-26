# Release guide and test report

## 1. Building a signed release

```sh
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew :app:assembleRelease
# → app/build/outputs/apk/release/hisaab-release.apk
```

- **Signing** reads `~/.keystores/hisaab/keystore.properties` (storeFile, storePassword, keyAlias, keyPassword).
  The keystore is `~/.keystores/hisaab/hisaab-release.jks`. Neither is in the project.
  - If the file is missing, the release APK is built unsigned (for F-Droid, which signs with its own key).
  - **Back the keystore up somewhere safe.** If it's lost, updates can no longer be signed with the same key.
- **Certificate SHA-256:** `c4098aa258340a9776a786d1c226e2310d6b506c02d153cd1447723877fd4d25`
- **Verify a build:**
  ```sh
  "$JAVA_HOME/bin/java" -jar "$ANDROID_HOME/build-tools/<ver>/lib/apksigner.jar" verify --print-certs -v hisaab-release.apk
  ```
  `keytool -printcert -jarfile` says "Not a signed jar" because the APK uses the v2 scheme only. That's expected.
- **App Bundle:** `./gradlew :app:bundleRelease` is for Play-style stores. Per-device downloads are about 8-9 MB,
  against 24.8 MB for the universal APK, which carries SQLCipher's native libraries for 4 ABIs.

## 2. Baseline profile

`app/src/release/generated/baselineProfiles/baseline-prof.txt` (checked in) lists the classes and methods used
during startup, onboarding and the main tabs. Android compiles them ahead of time on install, through
`profileinstaller`.

- **Regenerate** after big UI changes, on an emulator or device with API 33+:
  ```sh
  ./gradlew :app:generateReleaseBaselineProfile
  ```
  The journey is `baselineprofile/src/main/java/.../BaselineProfileGenerator.kt`. It uses a fresh install with no data.
- **Measured** on an API 36 emulator, as cold start (`am start -W` TotalTime, mean of 5 per run, 3 runs each):
  776-903 ms without the profile and 587-817 ms with it, so roughly 10-25% faster. The emulator is noisy;
  a real device gives steadier numbers.
- **No startup profile** (`includeInStartupProfile = false`). R8 uses a startup profile to reorder methods in
  `classes.dex`, but in testing that ordering changed from one clean build to the next, which breaks
  reproducible builds (section 3). The baseline profile alone gives most of the gain.

## 3. Reproducible builds

F-Droid can build the app from source and, if the result matches, ship the developer-signed APK.

What the project already does for this:
- `dependenciesInfo { includeInApk = false; includeInBundle = false }`, so there's no Google-encrypted dependency blob.
- All versions are pinned in `gradle/libs.versions.toml`, and the Gradle wrapper is pinned to 8.13.
- The baseline profile is a checked-in text file, so it's an input, not something generated at build time.
- No build timestamps, git hashes or machine paths go into `BuildConfig` or resources.
- R8 uses the default `proguard-android-optimize.txt` plus `app/proguard-rules.pro`.

To reproduce, use the same toolchain:

| Tool | Version |
|---|---|
| JDK | JetBrains Runtime 21.0.8 (bundled with Android Studio) |
| Gradle | 8.13 (wrapper) |
| Android Gradle Plugin | 8.11.1 |
| Kotlin | 2.2.0 |
| compileSdk / build-tools | 36 |

Then compare without the signature:
```sh
apksigcopier compare hisaab-release.apk --unsigned your-build.apk   # or diffoscope
```

**Checked here:** two `clean assembleRelease --no-build-cache` builds, with the Gradle daemon stopped between
them, gave byte-identical signed APKs (SHA-256 `cfab89c2…e21515`, same as section 5).

Known caveats:
- SQLCipher (`net.zetetic:sqlcipher-android`) ships prebuilt native `.so` files from Maven Central. They're
  copied byte for byte, so they don't affect reproducibility. F-Droid's scanner accepts Maven Central
  libraries, but its reviewers may ask about native code.
- Line endings: build from a checkout with LF endings (`git config core.autocrlf false`), or text resources
  may differ.
- `distributionSha256Sum` in `gradle/wrapper/gradle-wrapper.properties` has to change with the Gradle version. The
  checksums are published at https://gradle.org/release-checksums/.

## 4. F-Droid

- **Store listing:** `fastlane/metadata/android/en-US/` has the title, short and full descriptions,
  `changelogs/2.txt` (matching versionCode 2), the 512 px icon, a feature graphic and 8 phone screenshots of sample data.
- **Build recipe draft:** `docs/fdroid/app.hisaab.yml` (GPL-3.0-or-later, github.com/Kishan08/hisaab). Submit it to
  `fdroiddata`.
- **Anti-features:** none expected. There's no network, no tracking and no non-free dependencies.

**Before the first public release:**
1. Confirm the app name and package id. `app.hisaab` is permanent once published.
2. The first public release is 0.1.0 (versionCode 2; 0.0.1 was never published). Keep `versionCode` going up
   by one each release, adding `changelogs/<versionCode>.txt` each time.
3. Tag each release commit `v<versionName>` and push the tag.

## 5. Test report (2026-11-07, version 0.1.0, versionCode 1)

| Suite | Result |
|---|---|
| `:sms-parser:test` (JUnit, SMS corpus) | 33 passed, 0 failed |
| `:app:testDebugUnitTest` (JUnit + Robolectric) | 168 passed, 0 failed |
| `:app:connectedDebugAndroidTest` (SQLCipher on API 36 emulator) | 3 passed, 0 failed |

**Release APK:**
- `app-release.apk`, 24,657,426 bytes, SHA-256
  `cfab89c2134eac70c3f986356e0264c6a9ef076173ceada2bae1255638e21515`.
- Signed with v2. The certificate is as above.
- minSdk 26, targetSdk 36.
- Permissions: RECEIVE_SMS, READ_SMS, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, USE_BIOMETRIC,
  USE_FINGERPRINT, and the app's own non-exported receiver permission. **No INTERNET.**

**Checked by hand on the emulator (API 36), on the release build:**
- **First run:** onboarding with SMS found 27 sample messages and made 27 transactions. Without SMS, it goes
  straight to the app.
- **Accessibility:**
  - An automated pass over the main screens found no unlabelled controls (the "Add" button now has a name)
    and no touch targets under 48 dp. The donut legend rows were raised from 36 dp to 48 dp.
  - Colour contrast meets WCAG AA in light and dark themes: text pairs are 4.67:1 or better, and outlines
    are 4.4:1 against the 3:1 needed.
- **Font scale 200%:**
  - Tab labels stay on one line (they grow up to 1.5×).
  - Chart headers put their Monthly/Yearly switch under the title.
  - The transaction-type and lock-timeout pickers go two per row.
  - Home, transactions, insights, the editor and a report all read without clipped text.
- **Tablet (2560×1600, 320 dpi):** a navigation rail replaces the bottom bar, and content is capped at
  840 dp wide and centred.
- **Motion:** tabs cross-fade, and detail screens slide in and back out. The system "Remove animations"
  setting turns this off.
- **Reproducible build:** two clean builds were byte-identical (section 3).
- **Earlier phases:** checked in their own phases (reports, reminders, backups, encryption, app lock). See
  `IMPLEMENTATION_PLAN.md` sections 12.1 to 12.4.

Not covered by automated tests: Compose UI tests for whole flows. The flows were checked by hand as above.
