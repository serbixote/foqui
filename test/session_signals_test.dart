import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:foqui/l10n/tr.dart';
import 'package:foqui/models/block_list.dart';
import 'package:foqui/models/focus_label.dart';
import 'package:foqui/models/focus_session.dart';
import 'package:foqui/models/shared_session.dart';
import 'package:foqui/services/session_signals.dart';
import 'package:foqui/state/focus_controller.dart';

import 'memory_repository.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUpAll(loadEnglishCatalog);

  const labels = <FocusLabel>[];
  final now = DateTime(2026, 11, 24, 21);

  FocusSession session({
    String id = 'session',
    DateTime? endsAt,
    SessionOutcome outcome = SessionOutcome.active,
    DateTime? pausedAt,
    DateTime? startedAt,
  }) {
    return FocusSession(
      id: id,
      blockListId: 'social',
      blockListName: 'Social',
      startedAt: startedAt ?? now.subtract(const Duration(minutes: 25)),
      endsAt: endsAt,
      outcome: outcome,
      pausedAt: pausedAt,
      labelId: focusTimeLabelId,
    );
  }

  test('a timed session schedules an alert that a later end replaces', () {
    final firstEnd = now.add(const Duration(minutes: 20));
    final first = cueForForeground(
      session: session(endsAt: firstEnd),
      labels: labels,
      now: now,
    );
    final laterEnd = firstEnd.add(const Duration(minutes: 15));
    final replaced = cueForForeground(
      session: session(endsAt: laterEnd),
      labels: labels,
      now: now,
    );

    expect(alertActionFor(first, now), AlertAction.schedule);
    expect(first.endsAt, firstEnd);
    expect(first.blockListName, 'Social');
    expect(first.finishedTitle, finishedAlertTitle(first.sessionId));
    expect(prizeEmojis, contains(prizeEmojiFor(first.sessionId)));
    expect(prizeEmojiFor(first.sessionId), prizeEmojiFor(replaced.sessionId));
    expect(
      finishedAlertTitle(first.sessionId),
      finishedAlertTitle(replaced.sessionId),
    );
    expect(first.finishedBody, finishedAlertBody(first.sessionId));
    expect(
      finishedAlertBody(first.sessionId),
      finishedAlertBody(replaced.sessionId),
    );
    expect(first.blockingTitle, 'foqui is blocking distracting apps');
    expect(first.startedAt, isNotNull);
    expect(first.progress, closeTo(25 / 45, 0.001));
    expect(alertActionFor(replaced, now), AlertAction.schedule);
    expect(replaced.endsAt, laterEnd);
    expect(
      notificationIdFor(first.sessionId),
      notificationIdFor(replaced.sessionId),
    );
    expect(notificationIdFor('session'), isNot(notificationIdFor('other')));
    expect(notificationIdFor('session'), notificationIdFor('session'));
  });

  test('finished alerts rotate congratulations and prize marks', () {
    final cheers = <String>{};
    final bodies = <String>{};
    final emojis = <String>{};
    for (var i = 0; i < 24; i++) {
      final id = 'session-$i';
      final title = finishedAlertTitle(id);
      final body = finishedAlertBody(id);
      final emoji = prizeEmojiFor(id);
      expect(title, finishedAlertTitle(id));
      expect(body, finishedAlertBody(id));
      expect(title, endsWith(' $emoji'));
      expect(title, isNot(contains('Focus Time')));
      expect(body.length, lessThan(28));
      cheers.add(title.substring(0, title.length - emoji.length).trim());
      bodies.add(body);
      emojis.add(emoji);
    }
    expect(cheers.length, greaterThan(1));
    expect(bodies.length, greaterThan(1));
    expect(emojis.length, greaterThan(1));
    expect(emojis, everyElement(isIn(prizeEmojis)));
  });

  test(
    'pause cancels the alert and an open-ended session never schedules one',
    () {
      final paused = cueForForeground(
        session: session(
          endsAt: now.add(const Duration(minutes: 10)),
          outcome: SessionOutcome.paused,
          pausedAt: now,
        ),
        labels: labels,
        now: now,
      );
      final open = cueForForeground(
        session: session(),
        labels: labels,
        now: now,
      );
      final heldOpen = cueForForeground(
        session: session(outcome: SessionOutcome.paused, pausedAt: now),
        labels: labels,
        now: now,
      );

      expect(paused.kind, SessionCueKind.paused);
      expect(alertActionFor(paused, now), AlertAction.cancel);
      expect(paused.status, 'Paused');
      expect(paused.detail, '05:00');
      expect(paused.pauseEndsAt, now.add(shortPauseLength));
      expect(paused.progress, 0);
      expect(open.kind, SessionCueKind.running);
      expect(open.endsAt, isNull);
      expect(open.progress, isNull);
      expect(alertActionFor(open, now), AlertAction.cancel);
      expect(open.status, 'In progress');
      expect(open.detail, isEmpty);
      expect(heldOpen.kind, SessionCueKind.paused);
      expect(heldOpen.endsAt, isNull);
      expect(heldOpen.detail, '05:00');
    },
  );

  test(
    'a finished session keeps its alert and a past one does not schedule late',
    () {
      final live = session(endsAt: now.subtract(const Duration(seconds: 1)));
      final due = cueForForeground(session: live, labels: labels, now: now);
      final finished = closedCue(
        session: live,
        labels: labels,
        keepAlert: true,
        finished: true,
      );
      final stopped = closedCue(
        session: live,
        labels: labels,
        keepAlert: false,
        finished: false,
      );

      expect(due.kind, SessionCueKind.closed);
      expect(due.finished, isTrue);
      expect(alertActionFor(due, now), AlertAction.keep);
      expect(alertActionFor(finished, now), AlertAction.keep);
      expect(finished.finished, isTrue);
      expect(finished.progress, 1);
      expect(alertActionFor(stopped, now), AlertAction.cancel);
      expect(stopped.finished, isFalse);
    },
  );

  test('starting, pausing, and resuming replace the alert', () async {
    final signals = _RecordingSignals();
    final repository = MemoryFocusRepository(
      lists: [_social],
      sessions: [
        FocusSession(
          id: 'live',
          blockListId: 'social',
          blockListName: 'Social',
          startedAt: DateTime.now().subtract(const Duration(minutes: 26)),
          endsAt: DateTime.now().add(const Duration(minutes: 20)),
          outcome: SessionOutcome.active,
          labelId: focusTimeLabelId,
        ),
      ],
    );
    final container = _container(repository, signals);
    addTearDown(container.dispose);

    container.read(focusControllerProvider);
    final armed = signals.cues.single;
    expect(armed.kind, SessionCueKind.running);
    expect(alertActionFor(armed, DateTime.now()), AlertAction.schedule);

    await container.read(focusControllerProvider.notifier).pauseSession();
    expect(signals.cues[1].kind, SessionCueKind.paused);
    expect(alertActionFor(signals.cues[1], DateTime.now()), AlertAction.cancel);

    final pausedEnd = container
        .read(focusControllerProvider)
        .pausedSession!
        .endsAt!;
    await container.read(focusControllerProvider.notifier).resumeSession();
    final resumed = signals.cues.last;
    expect(resumed.kind, SessionCueKind.running);
    expect(resumed.endsAt!.isAfter(pausedEnd), isTrue);
    expect(alertActionFor(resumed, DateTime.now()), AlertAction.schedule);
    expect(
      notificationIdFor(resumed.sessionId),
      notificationIdFor(armed.sessionId),
    );
  });

  test('ending early cancels the alert and a natural end keeps it', () async {
    final signals = _RecordingSignals();
    final now = DateTime.now();
    final repository = MemoryFocusRepository(
      lists: [_social],
      sessions: [
        FocusSession(
          id: 'kept',
          blockListId: 'social',
          blockListName: 'Social',
          startedAt: now.subtract(minimumRecordedLength),
          endsAt: now.add(const Duration(minutes: 20)),
          outcome: SessionOutcome.active,
        ),
      ],
    );
    final container = _container(repository, signals);
    addTearDown(container.dispose);

    await container.read(focusControllerProvider.notifier).endSession();
    final stopped = signals.cues.last;
    expect(stopped.kind, SessionCueKind.closed);
    expect(stopped.keepAlert, isFalse);
    expect(alertActionFor(stopped, DateTime.now()), AlertAction.cancel);

    final ending = MemoryFocusRepository(
      sessions: [
        FocusSession(
          id: 'due',
          blockListId: 'social',
          blockListName: 'Social',
          startedAt: now.subtract(const Duration(minutes: 25)),
          endsAt: now.add(const Duration(milliseconds: 200)),
          outcome: SessionOutcome.active,
        ),
      ],
    );
    final finishing = _RecordingSignals();
    final due = _container(ending, finishing);
    addTearDown(due.dispose);
    due.read(focusControllerProvider);
    await Future<void>.delayed(const Duration(milliseconds: 250));
    expect(
      await due.read(focusControllerProvider.notifier).completeIfDue(),
      isTrue,
    );
    final finished = finishing.cues.last;
    expect(finished.kind, SessionCueKind.closed);
    expect(finished.finished, isTrue);
    expect(finished.keepAlert, isTrue);
    expect(alertActionFor(finished, DateTime.now()), AlertAction.keep);
  });

  test('a session that already ended does not schedule an alert on launch', () {
    final signals = _RecordingSignals();
    final start = DateTime(2026, 1, 1, 10);
    final repository = MemoryFocusRepository(
      sessions: [
        FocusSession(
          id: 'past',
          blockListId: 'list',
          blockListName: 'Social',
          startedAt: start,
          endsAt: start.add(const Duration(minutes: 25)),
          outcome: SessionOutcome.active,
        ),
      ],
    );
    final container = _container(repository, signals);
    addTearDown(container.dispose);

    final state = container.read(focusControllerProvider);
    expect(state.activeSession, isNull);
    expect(state.sessions.single.outcome, SessionOutcome.completed);
    final cue = signals.cues.single;
    expect(cue.kind, SessionCueKind.closed);
    expect(alertActionFor(cue, DateTime.now()), AlertAction.keep);
  });

  test('joining a running room schedules that room end', () async {
    final signals = _RecordingSignals();
    final repository = MemoryFocusRepository(lists: [_social]);
    final container = _container(repository, signals);
    addTearDown(container.dispose);
    final endsAt = DateTime.now().add(const Duration(minutes: 18));
    const code = '0123456789abcdef0123456789abcdef';
    final waiting = SharedSession(
      id: 'room',
      hostId: 'host',
      hostName: 'Ada',
      title: 'Study session',
      labelEmoji: '🧠',
      durationMinutes: 25,
      status: SharedSessionStatus.waiting,
      startedAt: null,
      endsAt: null,
      createdAt: DateTime(2026, 1, 1),
      expiresAt: endsAt,
    );
    final running = SharedSession(
      id: 'room',
      hostId: 'host',
      hostName: 'Ada',
      title: 'Study session',
      labelEmoji: '🧠',
      durationMinutes: 25,
      status: SharedSessionStatus.active,
      startedAt: DateTime.now(),
      endsAt: endsAt,
      createdAt: waiting.createdAt,
      expiresAt: endsAt,
    );
    final controller = container.read(focusControllerProvider.notifier);
    expect(
      await controller.holdJoinedSession(
        listId: 'social',
        shared: waiting,
        inviteCode: code,
      ),
      isTrue,
    );

    expect(
      await controller.startJoinedSession(
        listId: 'social',
        shared: running,
        inviteCode: code,
      ),
      isTrue,
    );

    final cue = signals.cues.last;
    expect(cue.kind, SessionCueKind.running);
    expect(cue.endsAt, endsAt);
    expect(alertActionFor(cue, DateTime.now()), AlertAction.schedule);
  });
}

final _social = BlockList(
  id: 'social',
  name: 'Social',
  applicationCount: 1,
  categoryCount: 0,
  webDomainCount: 0,
  updatedAt: DateTime.utc(2026, 1, 1),
);

ProviderContainer _container(
  MemoryFocusRepository repository,
  _RecordingSignals signals,
) {
  return ProviderContainer(
    overrides: [
      focusRepositoryProvider.overrideWithValue(repository),
      sessionSignalsProvider.overrideWithValue(signals),
    ],
  );
}

class _RecordingSignals implements SessionSignals {
  final cues = <SessionCue>[];

  @override
  Future<void> apply(SessionCue cue) async {
    cues.add(cue);
  }
}
