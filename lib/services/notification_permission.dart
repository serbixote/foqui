import 'dart:io' show Platform;

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_local_notifications/flutter_local_notifications.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:timezone/data/latest.dart' as tzdata;

/// Whether this phone can post the alert that ends a focus session.
///
/// The names match Screen Time: granted, still to ask, refused, or a host
/// that has no prompt to show.
enum NotificationPermission {
  granted,
  denied,
  notDetermined,
  unavailable,
  unknown;

  static NotificationPermission fromRaw(String? raw) {
    switch (raw) {
      case 'granted':
        return NotificationPermission.granted;
      case 'denied':
        return NotificationPermission.denied;
      case 'notDetermined':
        return NotificationPermission.notDetermined;
      case 'unavailable':
        return NotificationPermission.unavailable;
      default:
        return NotificationPermission.unknown;
    }
  }

  bool get isGranted => this == NotificationPermission.granted;
}

final localNotificationsProvider = Provider<FlutterLocalNotificationsPlugin>((
  ref,
) {
  return FlutterLocalNotificationsPlugin();
});

final notificationAccessProvider = Provider<NotificationAccess>((ref) {
  return NotificationAccess(
    notifications: ref.watch(localNotificationsProvider),
  );
});

final notificationPermissionProvider =
    AsyncNotifierProvider<
      NotificationPermissionNotifier,
      NotificationPermission
    >(NotificationPermissionNotifier.new);

class NotificationPermissionNotifier
    extends AsyncNotifier<NotificationPermission> {
  @override
  Future<NotificationPermission> build() {
    return ref.read(notificationAccessProvider).status();
  }

  Future<NotificationPermission> request() async {
    final status = await ref.read(notificationAccessProvider).request();
    state = AsyncData(status);
    return status;
  }

  Future<void> refresh() async {
    state = AsyncData(await ref.read(notificationAccessProvider).status());
  }
}

/// Reads and asks for local notification permission.
///
/// iOS reports a real denied state. Android only learns a permanent refusal
/// after a prompt has already come back no, so that fact is remembered here.
class NotificationAccess {
  NotificationAccess({
    FlutterLocalNotificationsPlugin? notifications,
    MethodChannel? channel,
  }) : _notifications = notifications ?? FlutterLocalNotificationsPlugin(),
       _channel = channel ?? const MethodChannel('foqui/session_signals');

  final FlutterLocalNotificationsPlugin _notifications;
  final MethodChannel _channel;

  bool get _supported => !kIsWeb && (Platform.isIOS || Platform.isAndroid);

  Future<NotificationPermission> status() async {
    if (!_supported) return NotificationPermission.unavailable;
    try {
      final raw = await _channel.invokeMethod<String>('notificationPermission');
      if (raw != null && raw != 'unknown') {
        return NotificationPermission.fromRaw(raw);
      }
    } catch (error, stack) {
      debugPrint('notificationPermission failed: $error\n$stack');
    }
    return _statusFromPlugin();
  }

  Future<NotificationPermission> request() async {
    if (!_supported) return NotificationPermission.unavailable;
    final granted = await _ask();
    if (granted == false) {
      try {
        await _channel.invokeMethod<void>('markNotificationPrompted');
      } catch (error, stack) {
        debugPrint('markNotificationPrompted failed: $error\n$stack');
      }
    }
    return status();
  }

  Future<bool> openSettings() async {
    if (!_supported) return false;
    try {
      await ensureLocalNotificationsReady(_notifications);
    } catch (error, stack) {
      debugPrint('Could not prepare notifications: $error\n$stack');
    }
    try {
      final opened = Platform.isIOS
          ? await _ios?.openAppNotificationSettings()
          : await _android?.openAppNotificationSettings();
      return opened ?? false;
    } catch (error, stack) {
      debugPrint('Could not open notification settings: $error\n$stack');
      return false;
    }
  }

  Future<bool?> _ask() async {
    try {
      await ensureLocalNotificationsReady(_notifications);
      if (Platform.isIOS) {
        return await _ios?.requestPermissions(alert: true, sound: true);
      }
      return await _android?.requestNotificationsPermission();
    } catch (error, stack) {
      debugPrint('Could not request notification permission: $error\n$stack');
      return null;
    }
  }

  Future<NotificationPermission> _statusFromPlugin() async {
    try {
      if (Platform.isIOS) {
        final options = await _ios?.checkPermissions();
        if (options == null) return NotificationPermission.unknown;
        if (options.isEnabled && options.isAlertEnabled) {
          return NotificationPermission.granted;
        }
        return NotificationPermission.notDetermined;
      }
      final enabled = await _android?.areNotificationsEnabled();
      if (enabled == null) return NotificationPermission.unknown;
      return enabled
          ? NotificationPermission.granted
          : NotificationPermission.notDetermined;
    } catch (error, stack) {
      debugPrint('Could not check notification permission: $error\n$stack');
      return NotificationPermission.unknown;
    }
  }

  IOSFlutterLocalNotificationsPlugin? get _ios => _notifications
      .resolvePlatformSpecificImplementation<
        IOSFlutterLocalNotificationsPlugin
      >();

  AndroidFlutterLocalNotificationsPlugin? get _android => _notifications
      .resolvePlatformSpecificImplementation<
        AndroidFlutterLocalNotificationsPlugin
      >();
}

var _notificationsReady = false;

/// Prepares the plugin without asking for permission.
///
/// The prompt waits until the home banner or the session gate asks for it.
Future<void> ensureLocalNotificationsReady(
  FlutterLocalNotificationsPlugin notifications,
) async {
  if (_notificationsReady) return;
  tzdata.initializeTimeZones();
  await notifications.initialize(
    settings: const InitializationSettings(
      android: AndroidInitializationSettings('@drawable/ic_stat_focus'),
      iOS: DarwinInitializationSettings(
        requestAlertPermission: false,
        requestBadgePermission: false,
        requestSoundPermission: false,
        defaultPresentAlert: true,
        defaultPresentBadge: false,
        defaultPresentSound: true,
        defaultPresentBanner: true,
        defaultPresentList: true,
      ),
    ),
  );
  _notificationsReady = true;
}
