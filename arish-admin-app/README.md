# Arish Admin (Android)

আরিশ পাবলিকেশনের অ্যাডমিন অ্যাপ। অর্ডার ও বই অ্যাপের নিজস্ব স্ক্রিনে চলে; বাকি সব সেকশন অ্যাপের ভেতরেই
ওয়েবসাইটের অ্যাডমিন পেজ হিসেবে খোলে (আলাদা লগইন লাগে না)।

## How it stays separate from the website

- No website file, database table or server setting belongs to this app. It signs in over HTTPS and submits the
  same admin forms a browser does, so validation, stock rules and logs stay on the website.
- If a page changes and the app cannot read it, the app shows an error and a button to open the web version.
- A change is never silently sent twice. If no reply arrives, the app says so and asks you to check.
- Actions in the app are real: cancelling, deleting or changing stock changes the live shop, as in the web panel.

## Layout

- `core/` – site client and page parsers (plain Kotlin, no Android)
- `app/` – screens, notifications, in-app web pages

## Build and test

Needs JDK 17+, Android SDK 35 and Gradle 8.14.

    gradle :core:test :app:testDebugUnitTest      # no website needed
    gradle :app:connectedDebugAndroidTest         # phone or emulator
    gradle :app:assembleDebug

Full tests need a LOCAL copy of the site with test data (never the live site):
`ARISH_TEST_URL=http://127.0.0.1:8099 gradle :core:test` and
`gradle -ParishSite=http://127.0.0.1:8099 :app:testDebugUnitTest`.

## Signed release

Updates install over the old app only when signed with the same key. Keep the key file and password safe and out of git.

    export ARISH_KEYSTORE=/path/arish-release.jks ARISH_KEYSTORE_PASSWORD=…
    gradle :app:assembleRelease

Raise `versionCode` and `versionName` in `app/build.gradle.kts` for each update.
