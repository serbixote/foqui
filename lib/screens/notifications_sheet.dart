import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/tr.dart';
import '../services/notification_permission.dart';
import '../widgets/sheet_header.dart';

/// Explains why Foqui needs notifications. Returns true once they are allowed.
Future<bool> showNotificationsSheet(BuildContext context) {
  return showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    backgroundColor: Theme.of(context).colorScheme.surface,
    clipBehavior: Clip.antiAlias,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
    ),
    builder: (context) => const NotificationsSheet(),
  ).then((allowed) => allowed ?? false);
}

class NotificationsSheet extends ConsumerStatefulWidget {
  const NotificationsSheet({super.key});

  @override
  ConsumerState<NotificationsSheet> createState() => _NotificationsSheetState();
}

class _NotificationsSheetState extends ConsumerState<NotificationsSheet>
    with WidgetsBindingObserver {
  var _busy = false;
  var _closed = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed || !mounted) return;
    ref.read(notificationPermissionProvider.notifier).refresh();
  }

  void _finish() {
    if (_closed || !mounted) return;
    _closed = true;
    Navigator.of(context).pop(true);
  }

  Future<void> _allow(bool openSettings) async {
    if (_busy) return;
    if (openSettings) {
      await ref.read(notificationAccessProvider).openSettings();
      return;
    }
    setState(() => _busy = true);
    try {
      final status = await ref
          .read(notificationPermissionProvider.notifier)
          .request();
      if (status.isGranted) _finish();
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final status =
        ref.watch(notificationPermissionProvider).asData?.value ??
        NotificationPermission.notDetermined;
    final copy = _copyFor(status);

    ref.listen(notificationPermissionProvider, (previous, next) {
      if (next.asData?.value.isGranted ?? false) _finish();
    });

    return ConstrainedBox(
      constraints: BoxConstraints(
        maxHeight: MediaQuery.sizeOf(context).height * 0.92,
      ),
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 10),
            const SheetGrabber(),
            Padding(
              padding: const EdgeInsets.fromLTRB(
                20,
                18,
                20,
                kSheetBottomPadding,
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Text(
                    copy.title,
                    style: theme.textTheme.titleLarge?.copyWith(
                      fontWeight: FontWeight.w700,
                      letterSpacing: -0.4,
                    ),
                  ),
                  const SizedBox(height: 16),
                  Text.rich(
                    TextSpan(
                      style: theme.textTheme.bodyMedium?.copyWith(
                        color: scheme.onSurfaceVariant,
                        height: 1.35,
                      ),
                      children: _emphasized(copy.body),
                    ),
                  ),
                  const SizedBox(height: 22),
                  FilledButton(
                    onPressed: _busy ? null : () => _allow(copy.openSettings),
                    style: FilledButton.styleFrom(
                      minimumSize: const Size.fromHeight(56),
                    ),
                    child: _busy
                        ? SizedBox(
                            width: 22,
                            height: 22,
                            child: CircularProgressIndicator(
                              strokeWidth: 2.4,
                              color: scheme.onPrimary,
                            ),
                          )
                        : Text(copy.action),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

final _emphasis = RegExp(r'\*\*(.+?)\*\*');

List<TextSpan> _emphasized(String text) {
  final spans = <TextSpan>[];
  var start = 0;
  for (final match in _emphasis.allMatches(text)) {
    if (match.start > start) {
      spans.add(TextSpan(text: text.substring(start, match.start)));
    }
    spans.add(
      TextSpan(
        text: match.group(1),
        style: const TextStyle(fontWeight: FontWeight.w700),
      ),
    );
    start = match.end;
  }
  if (start < text.length) {
    spans.add(TextSpan(text: text.substring(start)));
  }
  return spans;
}

class _NotificationCopy {
  const _NotificationCopy({
    required this.title,
    required this.body,
    required this.action,
    required this.openSettings,
  });

  final String title;
  final String body;
  final String action;
  final bool openSettings;
}

_NotificationCopy _copyFor(NotificationPermission status) {
  return switch (status) {
    NotificationPermission.denied => _NotificationCopy(
      title: tr('notifications_sheet_denied_title'),
      body: tr('notifications_sheet_denied_body'),
      action: tr('home_open_settings'),
      openSettings: true,
    ),
    NotificationPermission.unknown => _NotificationCopy(
      title: tr('notifications_sheet_unknown_title'),
      body: tr('notifications_sheet_unknown_body'),
      action: tr('screen_time_try_again'),
      openSettings: false,
    ),
    _ => _NotificationCopy(
      title: tr('notifications_sheet_title'),
      body: tr('notifications_sheet_body'),
      action: tr('home_allow_screen_time'),
      openSettings: false,
    ),
  };
}
