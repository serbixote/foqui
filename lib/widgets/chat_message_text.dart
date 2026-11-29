import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../models/session_chat.dart';

/// Chat text that opens web addresses when they are tapped.
class ChatMessageText extends StatefulWidget {
  const ChatMessageText({super.key, required this.text, this.style});

  final String text;
  final TextStyle? style;

  @override
  State<ChatMessageText> createState() => _ChatMessageTextState();
}

class _ChatMessageTextState extends State<ChatMessageText> {
  List<ChatMessageSpan> _spans = const [];
  final List<TapGestureRecognizer> _recognizers = [];

  @override
  void initState() {
    super.initState();
    _read(widget.text);
  }

  @override
  void didUpdateWidget(ChatMessageText oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.text == widget.text) return;
    _clearRecognizers();
    _read(widget.text);
  }

  @override
  void dispose() {
    _clearRecognizers();
    super.dispose();
  }

  void _read(String text) {
    _spans = chatMessageSpans(text);
    for (final span in _spans) {
      final uri = span.uri;
      if (uri == null) continue;
      _recognizers.add(TapGestureRecognizer()..onTap = () => _open(uri));
    }
  }

  void _clearRecognizers() {
    for (final recognizer in _recognizers) {
      recognizer.dispose();
    }
    _recognizers.clear();
  }

  Future<void> _open(Uri uri) async {
    try {
      final opened = await launchUrl(uri, mode: LaunchMode.externalApplication);
      if (opened) return;
      await launchUrl(uri, mode: LaunchMode.inAppBrowserView);
    } catch (error, stack) {
      debugPrint('Could not open the link: $error\n$stack');
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final base = widget.style ?? theme.textTheme.bodyLarge;
    final linkStyle = base?.copyWith(
      color: theme.colorScheme.primary,
      decoration: TextDecoration.underline,
      decorationColor: theme.colorScheme.primary,
    );
    final children = <InlineSpan>[];
    var link = 0;
    for (final span in _spans) {
      final linked = span.uri != null;
      children.add(
        TextSpan(
          text: span.text,
          style: linked ? linkStyle : null,
          recognizer: linked ? _recognizers[link++] : null,
          mouseCursor: linked ? SystemMouseCursors.click : null,
        ),
      );
    }
    return Text.rich(TextSpan(style: base, children: children));
  }
}
