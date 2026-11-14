# Hisaab

Offline-first Android expense tracker for F-Droid. Plan and as-built notes: `docs/IMPLEMENTATION_PLAN.md`.

## Build

Java isn't installed separately; use Android Studio's JBR.

```sh
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew.bat :app:testDebugUnitTest :sms-parser:test   # all unit tests
./gradlew.bat :app:assembleRelease                      # → app/build/outputs/apk/release/hisaab-release.apk
```

- Signing secrets: `~/.keystores/hisaab/keystore.properties` (outside the repo, never commit). Without it the output is `hisaab-release-unsigned.apk`.

## Versioning

- Semantic `versionName` in `app/build.gradle.kts`, starting at `0.0.1`. Patch for fixes, minor for features.
- `versionCode` goes up by 1 on every release, never reused.
- Each release: bump both, add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, update `docs/fdroid/app.hisaab.yml` (versionName, versionCode, commit tag `v<versionName>`).

## Rules

- No `INTERNET` permission, analytics or network libraries.
- Money is `Long` minor units (paise). No floating point except to place pixels.
- `:sms-parser` is pure JVM: no Android imports.
- Room schema changes: bump the version in `HisaabDatabase`, add a migration to `hisaabMigrations`, commit the exported schema in `app/schemas`, and cover it in `MigrationTest`. Never use destructive fallback.
- Built-in merchant rules (`DefaultSeed`): a future migration may insert only newly added rules, so built-in rules the user deleted don't return.
- SMS text: only what `SmsTextPolicy` allows. Never log SMS text, amounts or account numbers. Text goes into backups only when the backup has a password.
- PennyWise (AGPL) is a reference for ideas only. Never copy its code, regexes or keyword lists.
