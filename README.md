# Hisaab

An offline expense manager for Android. It tracks spending and income from bank SMS (optional) or manual
entry, shows where the money goes, and makes monthly reports. Everything stays on the phone: the app has no
internet permission, no ads and no analytics.

- **SMS:** the text of bank messages (ones that became transactions and ones the parser couldn't read) is kept
  in the encrypted database. OTPs, offers and personal messages are never kept. The inbox is never changed.
- **Receipts:** a photo, image or shared payment screenshot can fill in an expense and its items, each with its own category. It's read on the
  phone by a bundled model, and the image isn't kept.
- **Storage:** an encrypted SQLCipher database whose key is protected by Android Keystore.
- **Backups:** files you save yourself, optionally password-protected. See [docs/BACKUP_FORMAT.md](docs/BACKUP_FORMAT.md).

## Build

Needs Android Studio, whose bundled JDK (JBR 21) is used; no separate Java install.

```sh
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"   # Windows Git Bash
./gradlew :app:assembleRelease          # signed if ~/.keystores/hisaab/keystore.properties exists
./gradlew :app:testDebugUnitTest :sms-parser:test
./gradlew :app:connectedDebugAndroidTest   # database encryption tests, needs a device or emulator
```

Building, signing, the baseline profile and reproducibility are covered in [docs/RELEASE.md](docs/RELEASE.md).
The design and decisions are in [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md).

## Modules

- `:app`: the Android app (Compose, Room + SQLCipher, Hilt).
- `:sms-parser`: pure-Kotlin bank SMS parser with a corpus of test messages.
- `:baselineprofile`: generates the startup baseline profile. It isn't shipped.

## Licence

Hisaab is free software under the [GNU General Public License v3.0 or later](LICENSE) (GPL-3.0-or-later).
