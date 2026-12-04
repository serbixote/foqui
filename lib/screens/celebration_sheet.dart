import 'dart:async';

import 'package:flutter/cupertino.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/tr.dart';
import '../models/block_list.dart';
import '../models/focus_label.dart';
import '../models/focus_session.dart';
import '../services/session_signals.dart';
import '../state/auth.dart';
import '../state/celebration.dart';
import '../state/focus_controller.dart';
import '../theme/app_theme.dart';
import '../widgets/motion.dart';
import '../widgets/session_bar_button.dart';
import '../widgets/sheet_header.dart';

/// Congratulates [session]. True when the person wants a new one.
Future<bool> showCelebrationSheet(
  BuildContext context, {
  required FocusSession session,
  required List<FocusLabel> labels,
}) {
  return showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    backgroundColor: Theme.of(context).colorScheme.surface,
    clipBehavior: Clip.antiAlias,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
    ),
    builder: (context) => CelebrationSheet(session: session, labels: labels),
  ).then((start) => start ?? false);
}

class CelebrationSheet extends StatelessWidget {
  const CelebrationSheet({
    super.key,
    required this.session,
    required this.labels,
  });

  final FocusSession session;
  final List<FocusLabel> labels;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final label = _celebrationLabel(session, labels);
    final length = sessionLengthLabel(session);

    return Column(
      key: const Key('celebration-sheet'),
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const SizedBox(height: 10),
        const SheetGrabber(),
        const SizedBox(height: 28),
        Text(
          prizeEmojiFor(session.id),
          textAlign: TextAlign.center,
          style: const TextStyle(fontSize: 64, height: 1.1),
        ),
        const SizedBox(height: 22),
        Text(
          finishedAlertHeading(session.id),
          textAlign: TextAlign.center,
          style: theme.textTheme.headlineSmall?.copyWith(
            fontWeight: FontWeight.w700,
            letterSpacing: -0.4,
          ),
        ),
        const SizedBox(height: 12),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 32),
          child: Text(
            finishedAlertBody(session.id),
            textAlign: TextAlign.center,
            style: theme.textTheme.bodyLarge?.copyWith(
              color: scheme.onSurfaceVariant,
              height: 1.35,
            ),
          ),
        ),
        const SizedBox(height: 32),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 20),
          child: DecoratedBox(
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(22),
              border: Border.all(color: FoquiColors.raised),
            ),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 20),
              child: Row(
                children: [
                  if (label.emoji != null) ...[
                    Text(
                      label.emoji!,
                      style: const TextStyle(fontSize: 22, height: 1.1),
                    ),
                    const SizedBox(width: 10),
                  ],
                  Expanded(
                    child: Text(
                      label.name,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: theme.textTheme.titleMedium?.copyWith(
                        fontWeight: FontWeight.w600,
                        letterSpacing: -0.2,
                      ),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Container(width: 1, height: 22, color: FoquiColors.raised),
                  const SizedBox(width: 14),
                  Icon(CupertinoIcons.time, size: 20, color: scheme.onSurface),
                  const SizedBox(width: 8),
                  Text(
                    length,
                    style: theme.textTheme.titleMedium?.copyWith(
                      fontWeight: FontWeight.w700,
                      letterSpacing: -0.3,
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
        const SizedBox(height: 28),
        Padding(
          padding: const EdgeInsets.fromLTRB(20, 0, 20, kSheetBottomPadding),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              FilledButton(
                onPressed: () => Navigator.pop(context, true),
                style: FilledButton.styleFrom(
                  minimumSize: const Size.fromHeight(56),
                ),
                child: Text(tr('celebration_start')),
              ),
              const SizedBox(height: 4),
              TextButton(
                onPressed: () => Navigator.pop(context, false),
                style: TextButton.styleFrom(
                  minimumSize: const Size.fromHeight(48),
                ),
                child: Text(tr('celebration_dismiss')),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _CelebrationLabel {
  const _CelebrationLabel({this.emoji, required this.name});

  final String? emoji;
  final String name;
}

_CelebrationLabel _celebrationLabel(
  FocusSession session,
  List<FocusLabel> labels,
) {
  final label = labelForId(session.labelId, labels);
  if (label == null) {
    return _CelebrationLabel(
      name: blockListTitle(
        id: session.blockListId,
        name: session.blockListName,
      ),
    );
  }
  final emoji = label.emoji.isEmpty ? null : label.emoji;
  return _CelebrationLabel(
    emoji: emoji,
    name: localizedLabelName(id: label.id, name: label.name),
  );
}

/// Shows the celebration once the app is back and the session sheet is gone.
class CelebrationPrompt extends ConsumerStatefulWidget {
  const CelebrationPrompt({super.key, this.memory = const CelebrationMemory()});

  final CelebrationMemory memory;

  @override
  ConsumerState<CelebrationPrompt> createState() => _CelebrationPromptState();
}

class _CelebrationPromptState extends ConsumerState<CelebrationPrompt> {
  String? _loadedFor;
  var _prefsReady = false;
  var _hold = false;
  var _seeded = false;
  String? _seenId;
  String? _writing;
  String? _presentingId;
  FocusSession? _foreground;
  Timer? _presentTimer;
  var _queued = false;
  String? _queuedUser;
  FocusState? _queuedFocus;

  @override
  void dispose() {
    _presentTimer?.cancel();
    super.dispose();
  }

  void _queue(String? userId, FocusState focus) {
    _queuedUser = userId;
    _queuedFocus = focus;
    if (_queued) return;
    _queued = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _queued = false;
      if (!mounted) return;
      final currentUser = _queuedUser;
      final currentFocus = _queuedFocus;
      if (currentUser == null || currentFocus == null) return;
      if (currentUser != _loadedFor) {
        _loadedFor = currentUser;
        _prefsReady = false;
        _hold = false;
        _seeded = false;
        _seenId = null;
        _writing = null;
        _presentingId = null;
        _presentTimer?.cancel();
        unawaited(_load(currentUser));
      }
      if (!_prefsReady || _hold || _loadedFor != currentUser) {
        _foreground = currentFocus.foregroundSession;
        return;
      }
      _sync(currentFocus);
    });
  }

  Future<void> _load(String userId) async {
    try {
      final saved = await widget.memory.read(userId);
      if (!mounted || _loadedFor != userId) return;
      setState(() {
        _seeded = saved.seeded;
        _seenId = saved.seenId;
        _prefsReady = true;
        _hold = false;
      });
    } catch (error, stack) {
      debugPrint('Could not read the last celebration: $error\n$stack');
      if (!mounted || _loadedFor != userId) return;
      setState(() => _hold = true);
    }
  }

  void _sync(FocusState state) {
    final foreground = state.foregroundSession;
    final covered = _foreground != null;
    _foreground = foreground;
    final step = celebrationStep(
      prefsLoaded: _prefsReady,
      seeded: _seeded,
      seenId: _seenId,
      foreground: foreground,
      sessions: state.sessions,
      now: DateTime.now(),
    );
    if (step == CelebrationStep.wait) return;
    final latest = latestFinishedSession(state.sessions);
    if (step == CelebrationStep.acknowledge) {
      _acknowledge(latest?.id);
      return;
    }
    if (latest == null) return;
    _schedulePresent(latest, covered ? kMotionSheet : Duration.zero);
  }

  void _acknowledge(String? sessionId) {
    if (_seeded && _seenId == sessionId) return;
    final marker = sessionId ?? '';
    if (_writing == marker) return;
    _writing = marker;
    setState(() {
      _seeded = true;
      _seenId = sessionId;
    });
    unawaited(_persist(sessionId));
  }

  void _schedulePresent(FocusSession session, Duration delay) {
    if (_presentingId == session.id) return;
    _presentingId = session.id;
    _presentTimer?.cancel();
    if (delay == Duration.zero) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted) return;
        unawaited(_present(session));
      });
      return;
    }
    // The session sheet is still sliding away. Wait until it has left.
    _presentTimer = Timer(delay, () {
      if (!mounted) return;
      unawaited(_present(session));
    });
  }

  Future<void> _present(FocusSession session) async {
    if (!mounted || _presentingId != session.id) return;
    final state = ref.read(focusControllerProvider);
    final latest = latestFinishedSession(state.sessions);
    final blocked =
        state.foregroundSession != null ||
        latest == null ||
        latest.id != session.id ||
        latest.outcome != SessionOutcome.completed;
    if (blocked) {
      if (_presentingId == session.id) _presentingId = null;
      return;
    }
    final start = await showCelebrationSheet(
      context,
      session: latest,
      labels: state.labels,
    );
    unawaited(_persist(session.id));
    if (!mounted) return;
    setState(() {
      _seeded = true;
      _seenId = session.id;
    });
    if (_presentingId == session.id) _presentingId = null;
    if (!start) return;
    await beginFocusSession(context, ref);
  }

  Future<void> _persist(String? sessionId) async {
    final userId = _loadedFor;
    if (userId == null) return;
    try {
      await widget.memory.remember(userId, sessionId);
    } catch (error, stack) {
      debugPrint('Could not store the celebration: $error\n$stack');
    }
  }

  @override
  Widget build(BuildContext context) {
    _queue(ref.watch(authProvider).userId, ref.watch(focusControllerProvider));
    return const SizedBox.shrink();
  }
}
