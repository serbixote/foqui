import 'dart:io' show Platform;

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_local_notifications/flutter_local_notifications.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:timezone/timezone.dart' as tz;

import '../l10n/tr.dart';
import 'notification_permission.dart';
import '../models/block_list.dart';
import '../models/focus_label.dart';
import '../models/focus_session.dart';

/// What the lock screen and the end alert should do for one session change.
enum SessionCueKind { running, paused, closed }

/// Whether the scheduled end alert should be replaced, removed, or left alone.
enum AlertAction { schedule, cancel, keep }

/// The lock-screen countdown and the alert that fires when a session ends.
class SessionCue {
  const SessionCue({
    required this.kind,
    required this.sessionId,
    required this.title,
    required this.emoji,
    required this.endsAt,
    required this.detail,
    required this.keepAlert,
    required this.finished,
    required this.finishedTitle,
    required this.finishedBody,
    required this.focusingTitle,
    required this.alertChannel,
    required this.countdownChannel,
    required this.blockingTitle,
    required this.blockListName,
    required this.startedAt,
    required this.progress,
    required this.status,
    this.pauseStartedAt,
    this.pauseEndsAt,
  });

  final SessionCueKind kind;
  final String sessionId;
  final String title;
  final String emoji;

  /// When the running session ends. Null for an open-ended session.
  final DateTime? endsAt;

  /// Pause time left. Empty while a running countdown is on screen.
  final String detail;

  /// A natural ending leaves the alert in place so it can still sound.
  final bool keepAlert;

  /// The session reached its planned end. The alert stays, and the lock
  /// screen countdown is removed.
  final bool finished;
  final String finishedTitle;
  final String finishedBody;
  final String focusingTitle;
  final String alertChannel;
  final String countdownChannel;

  /// Sentence shown above the lock-screen progress bar.
  final String blockingTitle;
  final String blockListName;

  /// Start of the clock. The lock screen fills its bar from here to [endsAt].
  final DateTime? startedAt;

  /// Frozen fill while paused, from 0 to 1. A running timer ignores this.
  final double? progress;

  /// When the current pause started and when it must end. The lock screen
  /// counts down between them. Null while the session is running.
  final DateTime? pauseStartedAt;
  final DateTime? pauseEndsAt;

  /// In progress, Paused, or Not started. The lock screen shows this under the title.
  final String status;

  Map<String, Object?> toMap() {
    return {
      'kind': kind.name,
      'sessionId': sessionId,
      'title': title,
      'emoji': emoji,
      'endsAt': endsAt?.millisecondsSinceEpoch,
      'detail': detail,
      'keepAlert': keepAlert,
      'finished': finished,
      'finishedTitle': finishedTitle,
      'finishedBody': finishedBody,
      'focusingTitle': focusingTitle,
      'countdownChannel': countdownChannel,
      'blockingTitle': blockingTitle,
      'blockListName': blockListName,
      'startedAt': startedAt?.millisecondsSinceEpoch,
      'progress': progress,
      'status': status,
      'pauseStartedAt': pauseStartedAt?.millisecondsSinceEpoch,
      'pauseEndsAt': pauseEndsAt?.millisecondsSinceEpoch,
    };
  }
}

/// Prize and celebration marks for a finished session.
const prizeEmojis = <String>['🏆', '🥇', '🏅', '🎖️', '🎉', '🥳', '🎊'];

/// Congratulation lines for a finished session.
const sessionAlertTitles = <String>[
  'session_alert_title_0',
  'session_alert_title_1',
  'session_alert_title_2',
  'session_alert_title_3',
  'session_alert_title_4',
  'session_alert_title_5',
];

/// One mark for [sessionId]. The same session keeps it, so a reschedule
/// does not swap the emoji.
String prizeEmojiFor(String sessionId) {
  return prizeEmojis[_variantIndex(sessionId, prizeEmojis.length, 17)];
}

/// The congratulation for [sessionId], without the prize mark.
String finishedAlertHeading(String sessionId) {
  final key =
      sessionAlertTitles[_variantIndex(
        sessionId,
        sessionAlertTitles.length,
        97,
      )];
  return tr(key);
}

/// The congratulation for [sessionId], with its prize mark.
String finishedAlertTitle(String sessionId) {
  return '${finishedAlertHeading(sessionId)} ${prizeEmojiFor(sessionId)}';
}

/// Short lines under a finished-session cheer. Each one fits on one row.
const sessionAlertBodies = <String>[
  'session_alert_body_0',
  'session_alert_body_1',
  'session_alert_body_2',
  'session_alert_body_3',
  'session_alert_body_4',
  'session_alert_body_5',
];

/// The body for [sessionId]. A reschedule keeps the same line.
String finishedAlertBody(String sessionId) {
  final key =
      sessionAlertBodies[_variantIndex(
        sessionId,
        sessionAlertBodies.length,
        53,
      )];
  return tr(key);
}

int _variantIndex(String id, int length, int salt) {
  if (id.isEmpty || length <= 1) return 0;
  var hash = salt & 0x7fffffff;
  for (final unit in id.codeUnits) {
    hash = (hash * 31 + unit) & 0x7fffffff;
  }
  return hash % length;
}

/// Stable notification id for [sessionId]. Dart's [String.hashCode] changes
/// between runs, so a later schedule would not replace the one already armed.
int notificationIdFor(String sessionId) {
  var hash = 17;
  for (final unit in sessionId.codeUnits) {
    hash = (hash * 31 + unit) & 0x7fffffff;
  }
  if (hash == 0) return 1;
  return hash;
}

/// [AlertAction.schedule] only for a running session that still has time left.
AlertAction alertActionFor(SessionCue cue, DateTime now) {
  final endsAt = cue.endsAt;
  if (cue.kind == SessionCueKind.running &&
      endsAt != null &&
      endsAt.isAfter(now)) {
    return AlertAction.schedule;
  }
  if (cue.kind == SessionCueKind.closed && cue.keepAlert) {
    return AlertAction.keep;
  }
  return AlertAction.cancel;
}

/// The signal for whatever session is on screen, including none.
SessionCue cueForForeground({
  required FocusSession? session,
  required List<FocusLabel> labels,
  required DateTime now,
}) {
  if (session == null || session.outcome == SessionOutcome.created) {
    return closedCue(
      session: session,
      labels: labels,
      keepAlert: true,
      finished: false,
    );
  }
  if (session.outcome == SessionOutcome.paused) {
    return _pausedCue(session, labels, now);
  }
  if (session.outcome == SessionOutcome.active) {
    final endsAt = session.endsAt;
    if (endsAt != null && !endsAt.isAfter(now)) {
      return closedCue(
        session: session,
        labels: labels,
        keepAlert: true,
        finished: true,
      );
    }
    return _runningCue(session, labels, now);
  }
  return closedCue(
    session: session,
    labels: labels,
    keepAlert: true,
    finished: false,
  );
}

/// Removes the countdown. [keepAlert] leaves a scheduled end alert alone.
SessionCue closedCue({
  required FocusSession? session,
  required List<FocusLabel> labels,
  required bool keepAlert,
  required bool finished,
}) {
  final copy = _copy(session, labels);
  return SessionCue(
    kind: SessionCueKind.closed,
    sessionId: session?.id ?? '',
    title: copy.title,
    emoji: copy.emoji,
    endsAt: session?.endsAt,
    detail: '',
    status: finished ? tr('session_finished') : tr('session_not_started'),
    keepAlert: keepAlert,
    finished: finished,
    finishedTitle: copy.finishedTitle,
    finishedBody: copy.finishedBody,
    focusingTitle: copy.focusingTitle,
    alertChannel: copy.alertChannel,
    countdownChannel: copy.countdownChannel,
    blockingTitle: copy.blockingTitle,
    blockListName: copy.blockListName,
    startedAt: copy.startedAt,
    progress: finished ? 1 : _fill(session, DateTime.now()),
  );
}

SessionCue _runningCue(
  FocusSession session,
  List<FocusLabel> labels,
  DateTime now,
) {
  final copy = _copy(session, labels);
  return SessionCue(
    kind: SessionCueKind.running,
    sessionId: session.id,
    title: copy.title,
    emoji: copy.emoji,
    endsAt: session.endsAt,
    detail: '',
    status: tr('session_in_progress'),
    keepAlert: false,
    finished: false,
    finishedTitle: copy.finishedTitle,
    finishedBody: copy.finishedBody,
    focusingTitle: copy.focusingTitle,
    alertChannel: copy.alertChannel,
    countdownChannel: copy.countdownChannel,
    blockingTitle: copy.blockingTitle,
    blockListName: copy.blockListName,
    startedAt: session.startedAt,
    progress: _fill(session, now),
  );
}

SessionCue _pausedCue(
  FocusSession session,
  List<FocusLabel> labels,
  DateTime now,
) {
  final copy = _copy(session, labels);
  final remaining = pauseRemaining(session, now);
  return SessionCue(
    kind: SessionCueKind.paused,
    sessionId: session.id,
    title: copy.title,
    emoji: copy.emoji,
    endsAt: session.endsAt,
    detail: formatRemaining(remaining),
    status: tr('session_paused'),
    keepAlert: false,
    finished: false,
    finishedTitle: copy.finishedTitle,
    finishedBody: copy.finishedBody,
    focusingTitle: copy.focusingTitle,
    alertChannel: copy.alertChannel,
    countdownChannel: copy.countdownChannel,
    blockingTitle: copy.blockingTitle,
    blockListName: copy.blockListName,
    startedAt: session.startedAt,
    progress: pauseFill(session, now),
    pauseStartedAt: session.pausedAt,
    pauseEndsAt: pauseEndsAt(session),
  );
}

class _Copy {
  const _Copy({
    required this.title,
    required this.emoji,
    required this.finishedTitle,
    required this.finishedBody,
    required this.focusingTitle,
    required this.alertChannel,
    required this.countdownChannel,
    required this.blockingTitle,
    required this.blockListName,
    required this.startedAt,
  });

  final String title;
  final String emoji;
  final String finishedTitle;
  final String finishedBody;
  final String focusingTitle;
  final String alertChannel;
  final String countdownChannel;
  final String blockingTitle;
  final String blockListName;
  final DateTime? startedAt;
}

_Copy _copy(FocusSession? session, List<FocusLabel> labels) {
  final label = session == null ? null : labelForId(session.labelId, labels);
  final title = label == null
      ? tr('session_focus_fallback')
      : localizedLabelName(id: label.id, name: label.name);
  return _Copy(
    title: title,
    emoji: label?.emoji ?? '',
    finishedTitle: finishedAlertTitle(session?.id ?? ''),
    finishedBody: finishedAlertBody(session?.id ?? ''),
    focusingTitle: tr('session_focusing'),
    alertChannel: tr('session_alert_channel'),
    countdownChannel: tr('session_countdown_channel'),
    blockingTitle: tr('live_blocking'),
    blockListName: session == null
        ? ''
        : blockListTitle(id: session.blockListId, name: session.blockListName),
    startedAt: session?.startedAt,
  );
}

/// How full the session bar is at [now]. Pause holds the session clock.
double? _fill(FocusSession? session, DateTime now) {
  if (session == null) return null;
  if (session.outcome == SessionOutcome.paused) return pauseFill(session, now);
  final endsAt = session.endsAt;
  if (endsAt == null) return null;
  final total = endsAt.difference(session.startedAt).inMilliseconds;
  if (total <= 0) return 1;
  final elapsed = now.difference(session.startedAt).inMilliseconds;
  return (elapsed / total).clamp(0.0, 1.0);
}

/// Applies a [SessionCue] to the system notification and the lock screen.
abstract class SessionSignals {
  Future<void> apply(SessionCue cue);
}

final sessionSignalsProvider = Provider<SessionSignals>((ref) {
  return PlatformSessionSignals(
    notifications: ref.watch(localNotificationsProvider),
  );
});

class PlatformSessionSignals implements SessionSignals {
  PlatformSessionSignals({FlutterLocalNotificationsPlugin? notifications})
    : _notifications = notifications ?? FlutterLocalNotificationsPlugin();

  final FlutterLocalNotificationsPlugin _notifications;
  final MethodChannel _channel = const MethodChannel('foqui/session_signals');
  int? _alertId;

  @override
  Future<void> apply(SessionCue cue) async {
    if (Platform.environment.containsKey('FLUTTER_TEST')) return;
    final action = alertActionFor(cue, DateTime.now());
    try {
      await _ensureReady();
      if (action == AlertAction.schedule) {
        final endsAt = cue.endsAt;
        if (endsAt != null) {
          await _requestPermission();
          await _schedule(cue, endsAt);
        }
      } else if (action == AlertAction.cancel) {
        await _cancelAlert(cue.sessionId);
      }
    } catch (error, stack) {
      debugPrint('Could not update the end alert: $error\n$stack');
    }
    if (kIsWeb || (!Platform.isIOS && !Platform.isAndroid)) return;
    try {
      await _channel.invokeMethod<void>('sync', cue.toMap());
    } catch (error, stack) {
      debugPrint('Could not update the lock screen: $error\n$stack');
    }
  }

  Future<void> _ensureReady() {
    return ensureLocalNotificationsReady(_notifications);
  }

  /// Asked when a timed session is armed. Starting already requires this
  /// permission. This covers an alert armed after it was turned off.
  Future<void> _requestPermission() async {
    await _notifications
        .resolvePlatformSpecificImplementation<
          AndroidFlutterLocalNotificationsPlugin
        >()
        ?.requestNotificationsPermission();
    await _notifications
        .resolvePlatformSpecificImplementation<
          IOSFlutterLocalNotificationsPlugin
        >()
        ?.requestPermissions(alert: true, sound: true);
  }

  Future<void> _schedule(SessionCue cue, DateTime endsAt) async {
    final delay = endsAt.difference(DateTime.now());
    if (!delay.isNegative && delay != Duration.zero) {
      final when = tz.TZDateTime.now(tz.UTC).add(delay);
      final id = notificationIdFor(cue.sessionId);
      if (_alertId != null && _alertId != id) {
        await _notifications.cancel(id: _alertId!);
      }
      _alertId = id;
      await _notifications.zonedSchedule(
        id: id,
        title: cue.finishedTitle,
        body: cue.finishedBody,
        scheduledDate: when,
        notificationDetails: NotificationDetails(
          android: AndroidNotificationDetails(
            'session_end',
            cue.alertChannel,
            channelDescription: cue.finishedBody,
            importance: Importance.high,
            priority: Priority.high,
            visibility: NotificationVisibility.public,
            category: AndroidNotificationCategory.reminder,
          ),
          iOS: const DarwinNotificationDetails(
            presentAlert: true,
            presentBanner: true,
            presentList: true,
            presentSound: true,
            interruptionLevel: InterruptionLevel.timeSensitive,
          ),
        ),
        androidScheduleMode: AndroidScheduleMode.exactAllowWhileIdle,
      );
    }
  }

  Future<void> _cancelAlert(String sessionId) async {
    final ids = <int>{
      ?_alertId,
      if (sessionId.isNotEmpty) notificationIdFor(sessionId),
    };
    _alertId = null;
    for (final id in ids) {
      await _notifications.cancel(id: id);
    }
  }
}
