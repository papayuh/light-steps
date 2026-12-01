# light steps

a step counter for android with one permission and no bloat.

- one runtime permission: physical activity, so it can read the phone's step-counter sensor. nothing else is requested at runtime.
- no internet permission. step counts never leave the phone. no account, no google play services.
- about 2,000 lines of kotlin (1,994 app, 907 test) and 6 libraries, all androidx: activity-compose, compose foundation, material3, compose ui, core-ktx, datastore.

works on android. built and tested on a pixel running grapheneos.

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1-today-seeded.png" width="200"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2-week-seeded.png" width="200"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3-month-seeded.png" width="200">

the screenshots use demo data, not real step counts.

## what it does

- today: steps so far, when the sensor last reported, progress toward a daily goal.
- history: week and month pages with daily average, best day, total and days at goal.
- settings: pick a daily goal (4,000 to 12,000), or reset today's count to 0.
- a home screen widget with today's steps and the goal bar.

## build

needs jdk 17 or newer and the android sdk (platform 35). the gradle wrapper downloads gradle.

```
./gradlew assembleDebug
```

the apk lands in `app/build/outputs/apk/debug/app-debug.apk`. it is signed with your own debug key at `~/.android/debug.keystore`, so no secret is needed. if that file does not exist, make it:

```
keytool -genkeypair -keystore ~/.android/debug.keystore -storepass android -keypass android \
  -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -validity 10000
```

`./gradlew assembleRelease` signs only with the release key, read from the `RELEASE_KEYSTORE_PATH`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` environment variables. without them it fails. the release key is not in this repo.

run the tests (plain jvm, no emulator or phone needed):

```
./gradlew testDebugUnitTest
```

the screenshot tests write png files to `app/evidence/`.

## install (android / grapheneos)

needs android 10 or newer. it has been run on a pixel with grapheneos and is untested elsewhere.

from the release page:

1. open https://github.com/papayuh/light-steps/releases on the phone and download the `.apk` from the newest release.
2. open it. allow your browser or file manager to install unknown apps when asked (on grapheneos and most phones this is a per-app toggle in settings).
3. open light steps and allow physical activity.
4. to update, download the newer apk and install it over the old one. step history stays.

with obtainium (updates itself):

1. install obtainium.
2. tap add app and paste `https://github.com/papayuh/light-steps`.
3. tap install. obtainium checks the release page for new versions.

release apks are signed with a dedicated release key. its certificate sha-256 fingerprint is:

```
86:D7:0B:D0:79:A2:B2:7B:A2:93:84:D7:5F:D4:E6:FA:D3:27:F9:F1:5C:EF:8A:F9:7F:DC:0D:D2:1F:98:6D:B9
```

it is also in the notes of each release. check it before installing with `apksigner verify --print-certs light-steps-<version>.apk`, or with appverifier on the phone. each release also has a `.sha256` checksum file for the apk.

a development build (signed with a debug key) and a release build cannot be installed over each other. android refuses an apk signed with a different key, and uninstalling first deletes the step history.

## permissions

| permission | why |
|---|---|
| physical activity (`ACTIVITY_RECOGNITION`) | the only runtime permission. needed to read the step-counter sensor. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_HEALTH` | android only keeps the step sensor counting while an app listens to it. a foreground service with a quiet notification keeps the listener alive. |
| `RECEIVE_BOOT_COMPLETED` | restarts counting after a reboot or an app update. |

no internet, no location, no notifications permission, no analytics. app backup is turned off.

the sensor batches readings for up to 15 minutes, so the app does not wake the phone on every step. opening the app asks the sensor for its pending readings.

## known limits

- the phone needs a hardware step-counter sensor. without one the today screen says counting is unavailable.
- counting starts after the first unlock following a reboot. the app does not run before unlock, so steps taken in that window may be missed.
- after midnight, the widget resets at the phone's next wake, not exactly at midnight.
- no launcher icon yet. android shows its default icon.

## licence

mit, see `LICENSE`. the selawik font is under the sil open font licence, see `SELAWIK_OFL_LICENSE.txt`.
