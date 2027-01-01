# CalorieMate

An Android app, in Bengali, for one day at a glance: food and calories, water, sleep, exercise, GPS walks and steps.

- **Food**: write what you ate; your own server asks an AI for the calories. You can correct every number, and a meal seen before needs no second request.
- **Walks**: distance, speed and calories from GPS, also with the screen off. The route never leaves the phone.
- **Steps**: optional all-day count with the phone's step sensor.
- **Missed days**: pick any date of the past year and fill it in. At 23:30 a notification names what the day still lacks.
- **Week**: means, totals and small charts for seven days at a time.
- **Two people**: invite one other phone by QR or link. Each sees the other's days, and messages disappear five minutes after sending. Both are sealed with a key only the two phones hold.
- **Sync**: each day is encrypted on the phone (AES-256-GCM) and sent to the owner's own notebook server. Without a connection it waits on the phone.

The app holds no server address, account or API key. All of that comes from a pairing code made by the owner's server.

## Build

`.github/workflows/build-apk.yml` runs the unit tests, builds an unsigned release APK and uses it on an emulated Android 12 phone (`ci/phone.py`), including a simulated walk. Results go to the `ci-output` branch. The release is signed elsewhere; the signing key is not in this repository.

Walking calories use the 2024 Adult Compendium of Physical Activities. All calorie figures are estimates, not medical advice.
