# Health Wearable

A simple Jetpack Compose Android app that reads heart rate and sleep records from Health Connect.

Samsung Health and other can sync data into Health Connect. The app reads from Health Connect so it does not need Samsung's or other 3rd party SDK policy approval.

1. Enable Health data sharing in Health Connect.
2. Open this app.
3. Grant heart rate and sleep read permission.
4. Tap **Sync**.

## What is included

- Permission/onboarding screen that asks the user to permit health data access.
- Health Connect availability and update handling.
- Sync button to read the latest 14 days of heart rate and sleep data.
- Populate/Remove demo data buttons that write tagged random heart, sleep, steps, and water records to Health Connect and delete only those demo records.
- Debug Health Connect button that shows readable heart/sleep counts and data origins over multiple time ranges.
- Dashboard for average heart rate, min/max/last heart rate, sleep duration, sessions, samples, and last sync time.
- Reset button that clears only this app's local cache, useful for testing the no-data state.
- Android 14 Health permission rationale activity.

## Build

```bash
./gradlew :app:assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```
![video](https://github.com/user-attachments/assets/ea822128-b2e4-42ea-a09f-6d46193ec144)

![img](./preview.webp)