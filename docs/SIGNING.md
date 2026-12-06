# Signing the release APK

The release APK is signed by the CI with secrets stored in GitHub. No key, password or keystore ever goes into this repository.

## How the CI signs

The `Release APK` workflow (`.github/workflows/release.yml`) reads four repository secrets:

| Secret | Content |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | the keystore file, base64-encoded |
| `RELEASE_KEYSTORE_PASSWORD` | the keystore password |
| `RELEASE_KEY_ALIAS` | the key alias |
| `RELEASE_KEY_PASSWORD` | the key password |

It decodes the keystore into the runner's temporary folder, exports `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`, and Gradle picks them up (`signingConfigs` in `app/build.gradle.kts`). Without them, the release build is simply left unsigned.

Each run publishes two signed APKs with their SHA-256 checksums: the universal one, and an `-arm64` one restricted to 64-bit phones (built with `-Pabi=arm64`, about half the size).

## Creating a keystore (once)

```sh
keytool -genkeypair -v -keystore release.jks -alias calc -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.jks > release.jks.b64   # value of RELEASE_KEYSTORE_BASE64
```

- Keep `release.jks` and its passwords **outside the repository**, in a password manager or an encrypted backup.
- Losing the key means users cannot update in place: every later APK would need a fresh install, which wipes the app.
- Never commit `release.jks`, `release.jks.b64`, `keystore.properties` or any file holding the passwords.

## Signing locally

```sh
export RELEASE_STORE_FILE=/path/outside/the/repo/release.jks
export RELEASE_STORE_PASSWORD=...
export RELEASE_KEY_ALIAS=calc
export RELEASE_KEY_PASSWORD=...
./gradlew :app:assembleRelease                 # universal
./gradlew :app:assembleRelease -Pabi=arm64     # 64-bit phones only
```

Then check the signature and compute the checksum:

```sh
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
sha256sum app/build/outputs/apk/release/app-release.apk
```

For test builds on an emulator, an unsigned release APK can be signed with the debug keystore instead (`~/.android/debug.keystore`, alias `androiddebugkey`, password `android`). Such an APK must never be distributed.
