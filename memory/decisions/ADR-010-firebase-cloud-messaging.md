# ADR-010: Firebase Cloud Messaging for Console campaigns

## Status
Accepted — 2026-11-06

## Context
DeenFocus previously used only local notifications (`flutter_local_notifications`)
for prayer, Focus, wrap-up, and Cycle Mode. Firebase Console notification
campaigns cannot reach a device without the FCM SDK and a registered token.
Product asked for campaign delivery without replacing the local scheduler.

## Decision
Add FlutterFire `firebase_core` + `firebase_messaging` as an optional push
layer:

- `FirebasePushService` initializes Firebase, registers the FCM token after
  notification permission is granted, and shows foreground campaign alerts
  through `AppNotificationService.showPushCampaign` on channel `fcm_campaigns`.
- Background / killed campaigns with a `notification` payload are displayed by
  the OS using the Android default channel / iOS APNs.
- Missing `android/app/google-services.json` or
  `ios/Runner/GoogleService-Info.plist` makes init a no-op so builds without
  Firebase still run. The Google Services Gradle plugin applies only when the
  Android JSON exists.
- Do not add Auth, Firestore, Analytics, or Crashlytics in this ADR.

## Consequences
- Operators must place the real Firebase config files (see `*.example`) and
  upload an APNs key/certificate to the Firebase iOS app for production pushes.
- iOS requires the Push Notifications capability (`aps-environment`) and
  `remote-notification` background mode.
- Users who deny notification permission never receive campaigns (same as
  local alerts).
- Local prayer/Focus scheduling stays on `AppNotificationService`; FCM does
  not replace it.
