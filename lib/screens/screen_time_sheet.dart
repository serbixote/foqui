import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/tr.dart';
import '../services/focus_shield_bridge.dart';
import '../state/focus_controller.dart';
import '../widgets/sheet_header.dart';

/// Explains why Foqui needs Screen Time. Returns true once access is allowed.
Future<bool> showScreenTimeSheet(BuildContext context) {
  return showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    backgroundColor: Theme.of(context).colorScheme.surface,
    clipBehavior: Clip.antiAlias,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
    ),
    builder: (context) => const ScreenTimeSheet(),
  ).then((allowed) => allowed ?? false);
}

class ScreenTimeSheet extends ConsumerStatefulWidget {
  const ScreenTimeSheet({super.key});

  @override
  ConsumerState<ScreenTimeSheet> createState() => _ScreenTimeSheetState();
}

class _ScreenTimeSheetState extends ConsumerState<ScreenTimeSheet>
    with WidgetsBindingObserver {
  var _busy = false;
  var _closed = false;
  BlockingSetup? _setup;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refreshSetup();
  }

  Future<void> _refreshSetup() async {
    if (!blocksWithAccessibility) return;
    final setup = await ref.read(focusShieldBridgeProvider).blockingSetup();
    if (!mounted) return;
    setState(() => _setup = setup);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed || !mounted) return;
    ref.read(authorizationProvider.notifier).refresh();
    _refreshSetup();
  }

  void _finish() {
    if (_closed || !mounted) return;
    _closed = true;
    Navigator.of(context).pop(true);
  }

  Future<void> _allow(bool openSettings) async {
    if (_busy) return;
    if (openSettings) {
      await ref.read(focusShieldBridgeProvider).openSystemSettings();
      return;
    }
    setState(() => _busy = true);
    try {
      final status = await ref.read(authorizationProvider.notifier).request();
      await _refreshSetup();
      if (status.isAuthorized) _finish();
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _openStep(String step) async {
    await ref.read(focusShieldBridgeProvider).openBlockingSetting(step);
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final status =
        ref.watch(authorizationProvider).asData?.value ??
        FamilyControlsAuthorization.notDetermined;
    final copy = _copyFor(status, android: blocksWithAccessibility);
    final setup = _setup;
    final androidReady = setup?.ready ?? false;

    ref.listen(authorizationProvider, (previous, next) {
      if (next.asData?.value.isAuthorized ?? false) _finish();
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
                  Text(
                    copy.body,
                    style: theme.textTheme.bodyMedium?.copyWith(
                      color: scheme.onSurfaceVariant,
                      height: 1.35,
                    ),
                  ),
                  if (blocksWithAccessibility) ...[
                    const SizedBox(height: 18),
                    _PermissionRow(
                      titleKey: 'android_step_usage_title',
                      bodyKey: 'android_step_usage',
                      done: setup?.usage ?? false,
                      onEnable: () => _openStep('usage'),
                    ),
                    _PermissionRow(
                      titleKey: 'android_step_overlay_title',
                      bodyKey: 'android_step_overlay',
                      done: setup?.overlay ?? false,
                      onEnable: () => _openStep('overlay'),
                    ),
                    _PermissionRow(
                      titleKey: 'android_step_notifications_title',
                      bodyKey: 'android_step_notifications',
                      done: setup?.notifications ?? false,
                      onEnable: () => _openStep('notifications'),
                    ),
                    if (setup?.xiaomi ?? false) ...[
                      _PermissionRow(
                        titleKey: 'android_step_xiaomi_popup_title',
                        bodyKey: 'android_step_xiaomi_popup',
                        done: setup?.xiaomiPopup ?? false,
                        onEnable: () => _openStep('xiaomiPopup'),
                      ),
                      _PermissionRow(
                        titleKey: 'android_step_xiaomi_autostart_title',
                        bodyKey: 'android_step_xiaomi_autostart',
                        done: false,
                        guided: true,
                        onEnable: () => _openStep('xiaomiAutostart'),
                      ),
                    ],
                    _PermissionRow(
                      titleKey: 'android_step_battery_title',
                      bodyKey: 'android_step_battery',
                      done: setup?.battery ?? false,
                      onEnable: () => _openStep('battery'),
                    ),
                    _PermissionRow(
                      titleKey: 'android_step_exact_alarm_title',
                      bodyKey: 'android_step_exact_alarm',
                      done: setup?.exactAlarm ?? false,
                      onEnable: () => _openStep('exactAlarm'),
                    ),
                    const SizedBox(height: 12),
                    const _Point('android_point_scope'),
                  ],
                  const SizedBox(height: 22),
                  FilledButton(
                    onPressed: _busy
                        ? null
                        : () => _allow(
                            copy.openSettings ||
                                (blocksWithAccessibility && !androidReady),
                          ),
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
                        : Text(
                            blocksWithAccessibility && androidReady
                                ? tr('android_setup_done')
                                : copy.action,
                          ),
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

class _ScreenTimeCopy {
  const _ScreenTimeCopy({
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

_ScreenTimeCopy _copyFor(
  FamilyControlsAuthorization status, {
  required bool android,
}) {
  return switch (status) {
    FamilyControlsAuthorization.denied => _ScreenTimeCopy(
      title: tr(
        android
            ? 'android_sheet_denied_title'
            : 'screen_time_sheet_denied_title',
      ),
      body: tr(
        android ? 'android_setup_denied' : 'screen_time_sheet_denied_body',
      ),
      action: tr('home_open_settings'),
      openSettings: true,
    ),
    FamilyControlsAuthorization.unknown => _ScreenTimeCopy(
      title: tr(
        android ? 'android_sheet_title' : 'screen_time_sheet_unknown_title',
      ),
      body: tr(
        android ? 'android_setup_body' : 'screen_time_sheet_unknown_body',
      ),
      action: tr('screen_time_try_again'),
      openSettings: false,
    ),
    _ => _ScreenTimeCopy(
      title: tr(android ? 'android_sheet_title' : 'screen_time_sheet_title'),
      body: tr(android ? 'android_setup_body' : 'screen_time_sheet_body'),
      action: tr(android ? 'android_home_allow' : 'home_allow_screen_time'),
      openSettings: false,
    ),
  };
}

class _PermissionRow extends StatelessWidget {
  const _PermissionRow({
    required this.titleKey,
    required this.bodyKey,
    required this.done,
    required this.onEnable,
    this.guided = false,
  });

  final String titleKey;
  final String bodyKey;
  final bool done;
  final bool guided;
  final VoidCallback onEnable;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: scheme.surfaceContainerHighest.withValues(alpha: 0.55),
          borderRadius: BorderRadius.circular(18),
        ),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 14, 16, 14),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                tr(titleKey),
                style: theme.textTheme.titleSmall?.copyWith(
                  fontWeight: FontWeight.w700,
                ),
              ),
              const SizedBox(height: 6),
              Text(
                tr(bodyKey),
                style: theme.textTheme.bodyMedium?.copyWith(
                  color: scheme.onSurfaceVariant,
                  height: 1.35,
                ),
              ),
              const SizedBox(height: 12),
              if (done && !guided)
                Row(
                  children: [
                    Icon(
                      CupertinoIcons.checkmark_circle_fill,
                      size: 18,
                      color: scheme.primary,
                    ),
                    const SizedBox(width: 8),
                    Text(
                      tr('android_step_allowed'),
                      style: theme.textTheme.labelLarge?.copyWith(
                        color: scheme.primary,
                      ),
                    ),
                  ],
                )
              else
                FilledButton(
                  onPressed: onEnable,
                  child: Text(tr('android_step_enable')),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

class _Point extends StatelessWidget {
  const _Point(this.labelKey);

  final String labelKey;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.only(top: 2),
          child: Icon(
            CupertinoIcons.circle,
            size: 16,
            color: scheme.onSurfaceVariant,
          ),
        ),
        const SizedBox(width: 10),
        Expanded(
          child: Text(
            tr(labelKey),
            style: theme.textTheme.bodyMedium?.copyWith(
              color: scheme.onSurface,
              height: 1.35,
            ),
          ),
        ),
      ],
    );
  }
}
