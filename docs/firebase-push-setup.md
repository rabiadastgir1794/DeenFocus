# Firebase push (Console campaigns)

DeenFocus registers for Firebase Cloud Messaging so **Firebase Console
notification campaigns** can reach installs. Local prayer/Focus alerts are
unchanged.

## 1. Firebase Console

1. Create or open a Firebase project.
2. Add Android app with package `com.rnr.deenfocus`. Download
   `google-services.json` → place at `android/app/google-services.json`.
3. Add iOS app with bundle id `com.rnr.deenfocus`. Download
   `GoogleService-Info.plist` → place at `ios/Runner/GoogleService-Info.plist`
   and add it to the Runner target in Xcode if Xcode does not pick it up.
4. **iOS APNs:** Project settings → Cloud Messaging → upload your Apple APNs
   auth key (`.p8`) or certificates. Without this, iOS campaigns never leave
   Firebase.
5. Enable Push Notifications for the Runner target in Xcode (Signing &
   Capabilities). Release archives should use the production APNs environment.

Example stubs: `android/app/google-services.json.example` and
`ios/Runner/GoogleService-Info.plist.example`.

## 2. Verify on a device

1. Install a build that includes the real config files.
2. Grant notification permission in onboarding (or Settings).
3. In debug logs, look for `[FirebasePush] ready` and an FCM token length.
4. Firebase Console → Messaging → New campaign → Notification → send a test
   to that FCM token (or to the app).

## 3. Behaviour

| App state | Campaign with notification title/body |
| --- | --- |
| Foreground | Shown via local notifications (`fcm_campaigns` channel) |
| Background / killed | Shown by the OS |

Data-only messages are not shown as alerts.
