/// How many messages a session chat keeps.
///
/// The chat is one document. Dropping older messages keeps that document
/// far under Firestore's size limit for a session that runs long.
const maxChatMessages = 200;

/// Longest message a person can send, in characters.
const maxChatMessageLength = 200;

class SessionChatMessage {
  const SessionChatMessage({
    required this.id,
    required this.uid,
    required this.name,
    required this.text,
    required this.at,
  });

  final String id;
  final String uid;
  final String name;
  final String text;
  final DateTime at;
}

/// Trimmed message text, or null when there is nothing to send.
String? chatMessageText(String raw) {
  final text = raw.trim();
  if (text.isEmpty || text.length > maxChatMessageLength) return null;
  return text;
}

/// A piece of a chat message. [uri] is set when [text] is a web link.
class ChatMessageSpan {
  const ChatMessageSpan(this.text, {this.uri});

  final String text;
  final Uri? uri;
}

final _webLink = RegExp(r'(?:https?:\/\/|www\.)[^\s<>]+', caseSensitive: false);

final _hostLetter = RegExp(r'[0-9A-Za-z]');

/// Splits [text] so web addresses can be opened.
///
/// A link is an http or https address, or one that starts with www. Punctuation
/// that ends the sentence stays outside the link.
List<ChatMessageSpan> chatMessageSpans(String text) {
  final spans = <ChatMessageSpan>[];
  var cursor = 0;
  for (final match in _webLink.allMatches(text)) {
    if (!_startsLink(text, match.start)) continue;
    final link = _linkText(match.group(0)!);
    final uri = link == null ? null : _linkUri(link);
    if (link == null || uri == null) continue;
    if (match.start > cursor) {
      spans.add(ChatMessageSpan(text.substring(cursor, match.start)));
    }
    spans.add(ChatMessageSpan(link, uri: uri));
    cursor = match.start + link.length;
  }
  if (cursor < text.length) {
    spans.add(ChatMessageSpan(text.substring(cursor)));
  }
  if (spans.isEmpty) return [ChatMessageSpan(text)];
  return spans;
}

bool _startsLink(String text, int index) {
  if (index == 0) return true;
  final before = text.codeUnitAt(index - 1);
  final digit = before >= 0x30 && before <= 0x39;
  final upper = before >= 0x41 && before <= 0x5a;
  final lower = before >= 0x61 && before <= 0x7a;
  return !digit && !upper && !lower;
}

String? _linkText(String raw) {
  var body = raw;
  while (true) {
    final trimmed = _trimEnd(body, '.,;:!?');
    final closed = _trimUnbalanced(
      _trimUnbalanced(trimmed, '(', ')'),
      '[',
      ']',
    );
    if (closed == body) break;
    body = closed;
  }
  if (body.isEmpty || _linkUri(body) == null) return null;
  return body;
}

String _trimEnd(String text, String chars) {
  var end = text.length;
  while (end > 0 && chars.contains(text[end - 1])) {
    end--;
  }
  return text.substring(0, end);
}

String _trimUnbalanced(String text, String open, String close) {
  var body = text;
  while (body.endsWith(close) &&
      close.allMatches(body).length > open.allMatches(body).length) {
    body = body.substring(0, body.length - 1);
  }
  return body;
}

Uri? _linkUri(String text) {
  final lower = text.toLowerCase();
  final www = lower.startsWith('www.');
  if (!www && !lower.startsWith('http://') && !lower.startsWith('https://')) {
    return null;
  }
  final uri = Uri.tryParse(www ? 'https://$text' : text);
  if (uri == null || (uri.scheme != 'http' && uri.scheme != 'https')) {
    return null;
  }
  if (uri.host.isEmpty || !_hostLetter.hasMatch(uri.host)) return null;
  return uri;
}

/// [messages] followed by [message], keeping only the latest [maxChatMessages].
List<SessionChatMessage> appendChatMessage(
  List<SessionChatMessage> messages,
  SessionChatMessage message,
) {
  final next = [...messages, message];
  if (next.length <= maxChatMessages) return next;
  return next.sublist(next.length - maxChatMessages);
}

/// True when someone else has written since this device last opened the chat.
bool chatIsUnread({
  required DateTime? chatAt,
  required String? chatBy,
  required String userId,
  required DateTime? seenAt,
}) {
  if (chatAt == null || chatBy == null || chatBy.isEmpty || chatBy == userId) {
    return false;
  }
  if (seenAt == null) return true;
  return chatAt.isAfter(seenAt);
}

/// A sound for a message that arrived while this app is open and the chat
/// page is not.
bool chatShouldChime({
  required bool previousReady,
  required DateTime? previousAt,
  required DateTime nextAt,
  required String nextBy,
  required String userId,
  required bool chatVisible,
  required bool appResumed,
}) {
  if (!previousReady || chatVisible || !appResumed) return false;
  if (nextBy.isEmpty || nextBy == userId) return false;
  if (previousAt != null && !nextAt.isAfter(previousAt)) return false;
  return true;
}
