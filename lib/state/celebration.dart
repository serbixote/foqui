import 'package:shared_preferences/shared_preferences.dart';

import '../models/focus_session.dart';

/// How long a finished session can wait on a phone that has never shown one.
///
/// Older history stays quiet, so opening the app does not cheer a session
/// from last week. Once a session has been recorded here, a later one is
/// shown whenever the person comes back, until they dismiss it.
const celebrationFirstLook = Duration(hours: 1);

String celebrationSeededKey(String userId) => 'celebration_seeded_$userId';

String celebrationSeenKey(String userId) => 'celebration_seen_$userId';

/// Whether the last finished session should be stored, shown, or left alone.
enum CelebrationStep { wait, acknowledge, show }

/// The newest session that already finished.
///
/// Sessions that are still open are skipped.
FocusSession? latestFinishedSession(List<FocusSession> sessions) {
  for (final session in sessions.reversed) {
    switch (session.outcome) {
      case SessionOutcome.completed:
      case SessionOutcome.endedEarly:
        return session;
      case SessionOutcome.active:
      case SessionOutcome.paused:
      case SessionOutcome.created:
        continue;
    }
  }
  return null;
}

/// What to do when the app is on screen and no session sheet is covering it.
///
/// A session still on screen is left alone once this phone has recorded one
/// finish. The first look records whatever already finished, and only cheers
/// a completion from [celebrationFirstLook]. An early ending is recorded
/// without a sheet.
CelebrationStep celebrationStep({
  required bool prefsLoaded,
  required bool seeded,
  required String? seenId,
  required FocusSession? foreground,
  required List<FocusSession> sessions,
  required DateTime now,
}) {
  if (!prefsLoaded) return CelebrationStep.wait;
  final latest = latestFinishedSession(sessions);
  if (!seeded) {
    if (foreground != null || latest == null) {
      return CelebrationStep.acknowledge;
    }
    if (latest.outcome == SessionOutcome.completed &&
        _endedWithin(latest, now, celebrationFirstLook)) {
      return CelebrationStep.show;
    }
    return CelebrationStep.acknowledge;
  }
  if (foreground != null) return CelebrationStep.wait;
  if (latest == null || latest.id == seenId) return CelebrationStep.wait;
  if (latest.outcome != SessionOutcome.completed) {
    return CelebrationStep.acknowledge;
  }
  return CelebrationStep.show;
}

bool _endedWithin(FocusSession session, DateTime now, Duration window) {
  final ended = session.stoppedAt ?? session.endsAt ?? session.startedAt;
  return !ended.isBefore(now.subtract(window));
}

/// Which finished session this phone has already put away.
class CelebrationRecord {
  const CelebrationRecord({required this.seeded, required this.seenId});

  final bool seeded;
  final String? seenId;
}

/// Remembers the last finished session this phone has already handled.
class CelebrationMemory {
  const CelebrationMemory();

  Future<CelebrationRecord> read(String userId) async {
    final prefs = await SharedPreferences.getInstance();
    return CelebrationRecord(
      seeded: prefs.getBool(celebrationSeededKey(userId)) ?? false,
      seenId: prefs.getString(celebrationSeenKey(userId)),
    );
  }

  Future<void> remember(String userId, String? sessionId) async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool(celebrationSeededKey(userId), true);
    final key = celebrationSeenKey(userId);
    if (sessionId == null) {
      await prefs.remove(key);
      return;
    }
    await prefs.setString(key, sessionId);
  }
}
