import 'package:flutter_test/flutter_test.dart';
import 'package:foqui/models/focus_session.dart';
import 'package:foqui/state/celebration.dart';

void main() {
  final now = DateTime.utc(2026, 12, 3, 18);
  final fresh = now.subtract(const Duration(minutes: 5));
  final stale = now.subtract(celebrationFirstLook + const Duration(minutes: 5));

  FocusSession session(
    String id, {
    SessionOutcome outcome = SessionOutcome.completed,
    DateTime? stoppedAt,
  }) {
    final stopped = stoppedAt ?? fresh;
    return FocusSession(
      id: id,
      blockListId: 'social',
      blockListName: 'Social',
      startedAt: stopped.subtract(const Duration(minutes: 40)),
      endsAt: outcome == SessionOutcome.created ? null : stopped,
      stoppedAt:
          outcome == SessionOutcome.active ||
              outcome == SessionOutcome.paused ||
              outcome == SessionOutcome.created
          ? null
          : stopped,
      outcome: outcome,
    );
  }

  FocusSession active(String id) {
    return FocusSession(
      id: id,
      blockListId: 'social',
      blockListName: 'Social',
      startedAt: now,
      endsAt: now.add(const Duration(minutes: 25)),
      outcome: SessionOutcome.active,
    );
  }

  CelebrationStep step({
    bool prefsLoaded = true,
    bool seeded = false,
    String? seenId,
    FocusSession? foreground,
    List<FocusSession> sessions = const [],
  }) {
    return celebrationStep(
      prefsLoaded: prefsLoaded,
      seeded: seeded,
      seenId: seenId,
      foreground: foreground,
      sessions: sessions,
      now: now,
    );
  }

  test('the newest finished session is the one that counts', () {
    expect(latestFinishedSession(const []), isNull);
    expect(
      latestFinishedSession([
        session('done'),
        active('running'),
        session('draft', outcome: SessionOutcome.created),
      ])?.id,
      'done',
    );
    expect(
      latestFinishedSession([
        active('running'),
        session('later', outcome: SessionOutcome.endedEarly),
      ])?.id,
      'later',
    );
  });

  test('a first look cheers only a completion from the last hour', () {
    expect(step(prefsLoaded: false), CelebrationStep.wait);
    expect(step(), CelebrationStep.acknowledge);
    expect(
      step(foreground: active('running'), sessions: [session('fresh')]),
      CelebrationStep.acknowledge,
    );
    expect(
      step(sessions: [session('stale', stoppedAt: stale)]),
      CelebrationStep.acknowledge,
    );
    expect(
      step(sessions: [session('fresh', stoppedAt: fresh)]),
      CelebrationStep.show,
    );
    expect(
      step(
        sessions: [
          session(
            'early',
            outcome: SessionOutcome.endedEarly,
            stoppedAt: fresh,
          ),
        ],
      ),
      CelebrationStep.acknowledge,
    );
  });

  test('a later completion is cheered until it has been put away', () {
    expect(
      step(
        seeded: true,
        seenId: 'older',
        sessions: [session('older', stoppedAt: stale)],
      ),
      CelebrationStep.wait,
    );
    expect(
      step(
        seeded: true,
        seenId: 'older',
        foreground: active('running'),
        sessions: [session('fresh', stoppedAt: fresh)],
      ),
      CelebrationStep.wait,
    );
    expect(
      step(
        seeded: true,
        seenId: 'older',
        sessions: [session('fresh', stoppedAt: fresh)],
      ),
      CelebrationStep.show,
    );
    expect(
      step(
        seeded: true,
        seenId: 'older',
        sessions: [
          session(
            'early',
            outcome: SessionOutcome.endedEarly,
            stoppedAt: fresh,
          ),
        ],
      ),
      CelebrationStep.acknowledge,
    );
  });
}
