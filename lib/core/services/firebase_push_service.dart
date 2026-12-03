import 'dart:async';
import 'dart:io';

import 'package:firebase_core/firebase_core.dart';
import 'package:firebase_messaging/firebase_messaging.dart';
import 'package:flutter/foundation.dart';
import 'package:permission_handler/permission_handler.dart';

import 'app_notification_service.dart';
import 'permission_service.dart';

/// Top-level handler for FCM messages received while the app is killed/backgrounded.
///
/// Campaigns that include a `notification` payload are still shown by the OS.
/// This handler exists so data-only messages do not crash the isolate and so
/// Firebase is ready if a later campaign needs background work.
@pragma('vm:entry-point')
Future<void> firebaseMessagingBackgroundHandler(RemoteMessage message) async {
  try {
    if (Firebase.apps.isEmpty) {
      await Firebase.initializeApp();
    }
  } catch (error, stackTrace) {
    debugPrint('[FirebasePush] background init failed: $error');
    debugPrint('$stackTrace');
  }
  if (kDebugMode) {
    debugPrint(
      '[FirebasePush] background message id=${message.messageId} '
      'title=${message.notification?.title}',
    );
  }
}

/// Registers this install with Firebase Cloud Messaging so Console campaigns
/// (and topic/token sends) can reach the device.
///
/// No-ops when Android `google-services.json` / iOS `GoogleService-Info.plist`
/// are missing, so local builds without Firebase still start.
class FirebasePushService {
  FirebasePushService._();

  static final FirebasePushService instance = FirebasePushService._();

  static const androidCampaignChannelId = 'fcm_campaigns';

  bool _initialized = false;
  String? _lastToken;
  StreamSubscription<String>? _tokenSub;
  StreamSubscription<RemoteMessage>? _foregroundSub;
  StreamSubscription<RemoteMessage>? _openedSub;

  String? get lastToken => _lastToken;

  bool get isReady => _initialized && _lastToken != null;

  Future<void> initialize() async {
    if (_initialized) return;
    if (kIsWeb) return;

    try {
      if (Firebase.apps.isEmpty) {
        await Firebase.initializeApp();
      }
    } catch (error, stackTrace) {
      final text = error.toString();
      final missingNativeChannel = text.contains('channel-error') ||
          text.contains('Unable to establish connection on channel');
      if (missingNativeChannel) {
        debugPrint(
          '[FirebasePush] Firebase.initializeApp failed because the native '
          'Firebase plugin is not registered in this build. Do a full stop and '
          'rebuild (hot reload is not enough). On iOS, TimedPluginRegistrant '
          'must include FLTFirebaseCorePlugin. error=$error',
        );
      } else {
        debugPrint(
          '[FirebasePush] Firebase.initializeApp failed — confirm '
          'android/app/google-services.json and '
          'ios/Runner/GoogleService-Info.plist are present. error=$error',
        );
      }
      debugPrint('$stackTrace');
      return;
    }

    FirebaseMessaging.onBackgroundMessage(firebaseMessagingBackgroundHandler);

    final messaging = FirebaseMessaging.instance;
    await messaging.setForegroundNotificationPresentationOptions(
      alert: true,
      badge: true,
      sound: true,
    );

    // Do not prompt here. Onboarding / Settings already request notification
    // permission; we only sync the FCM authorization state when already allowed.
    final allowed = await PermissionService.checkNotification() ||
        (await PermissionService.notificationStatus()).isLimited;
    if (allowed) {
      await messaging.requestPermission(
        alert: true,
        badge: true,
        sound: true,
        provisional: false,
      );
      await _refreshToken();
    } else if (kDebugMode) {
      debugPrint('[FirebasePush] notification permission not granted yet');
    }

    _tokenSub?.cancel();
    // Console "Send test message" still uses the FCM registration token.
    // ignore: deprecated_member_use
    _tokenSub = messaging.onTokenRefresh.listen((token) {
      _lastToken = token;
      if (kDebugMode) {
        debugPrint('[FirebasePush] token refreshed (${token.length} chars)');
      }
    });

    _foregroundSub?.cancel();
    _foregroundSub = FirebaseMessaging.onMessage.listen(_onForegroundMessage);

    _openedSub?.cancel();
    _openedSub = FirebaseMessaging.onMessageOpenedApp.listen(_onOpenedMessage);

    final initial = await messaging.getInitialMessage();
    if (initial != null) {
      _onOpenedMessage(initial);
    }

    _initialized = true;
    if (kDebugMode) {
      debugPrint(
        '[FirebasePush] ready platform=${Platform.operatingSystem} '
        'token=${_lastToken == null ? "pending" : "present"}',
      );
    }
  }

  /// Call after the user grants notification permission (onboarding / settings).
  Future<void> onNotificationPermissionGranted() async {
    if (!_initialized && Firebase.apps.isEmpty) {
      await initialize();
      return;
    }
    if (Firebase.apps.isEmpty) return;
    try {
      await FirebaseMessaging.instance.requestPermission(
        alert: true,
        badge: true,
        sound: true,
      );
      await _refreshToken();
    } catch (error) {
      debugPrint('[FirebasePush] permission sync failed: $error');
    }
  }

  Future<void> _refreshToken() async {
    try {
      // Console campaigns and "Send test message" use the FCM registration
      // token. The newer FID register() API needs an extra Firebase flag and
      // is not required for campaign delivery.
      // ignore: deprecated_member_use
      final token = await FirebaseMessaging.instance.getToken();
      _lastToken = token;
      if (kDebugMode) {
        if (token == null) {
          debugPrint('[FirebasePush] FCM token null');
        } else {
          // Full token so Console → Messaging → "Send test message" can target
          // this device only. Do not log this in release builds.
          debugPrint('[FirebasePush] FCM token ($token)');
        }
      }
    } catch (error) {
      debugPrint('[FirebasePush] getToken failed: $error');
    }
  }

  Future<void> _onForegroundMessage(RemoteMessage message) async {
    final display = campaignDisplayText(
      title: message.notification?.title,
      body: message.notification?.body,
    );
    if (display == null) return;
    await AppNotificationService.instance.showPushCampaign(
      title: display.title,
      body: display.body,
      payload: message.data['payload']?.toString(),
    );
  }

  /// Shared by the foreground presenter and unit tests.
  @visibleForTesting
  static ({String title, String body})? campaignDisplayText({
    String? title,
    String? body,
  }) {
    final trimmedTitle = title?.trim() ?? '';
    final trimmedBody = body?.trim() ?? '';
    if (trimmedTitle.isEmpty && trimmedBody.isEmpty) return null;
    return (
      title: trimmedTitle.isNotEmpty ? trimmedTitle : 'Deen Focus',
      body: trimmedBody,
    );
  }

  void _onOpenedMessage(RemoteMessage message) {
    if (kDebugMode) {
      debugPrint(
        '[FirebasePush] opened message id=${message.messageId} data=${message.data}',
      );
    }
    final payload = message.data['payload']?.toString();
    AppNotificationService.handleNotificationPayload(payload);
  }
}
