import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:foqui/models/session_chat.dart';
import 'package:foqui/widgets/chat_message_text.dart';

void main() {
  test('a chat keeps the latest 200 messages', () {
    final kept = List.generate(
      maxChatMessages,
      (index) => SessionChatMessage(
        id: '$index',
        uid: 'ada',
        name: 'Ada',
        text: 'note $index',
        at: DateTime.utc(2026, 1, 1, 10, index ~/ 60, index % 60),
      ),
    );
    final added = SessionChatMessage(
      id: 'new',
      uid: 'marco',
      name: 'Marco',
      text: 'here',
      at: DateTime.utc(2026, 1, 1, 12),
    );

    final next = appendChatMessage(kept, added);

    expect(next, hasLength(maxChatMessages));
    expect(next.first.id, '1');
    expect(next.last.id, 'new');
    expect(chatMessageText('  hello  '), 'hello');
    expect(chatMessageText('   '), isNull);
    expect(chatMessageText('a' * (maxChatMessageLength + 1)), isNull);
  });

  test('a red dot is for someone else, after this device last looked', () {
    final at = DateTime.utc(2026, 1, 1, 10);
    expect(
      chatIsUnread(chatAt: at, chatBy: 'ada', userId: 'marco', seenAt: null),
      isTrue,
    );
    expect(
      chatIsUnread(chatAt: at, chatBy: 'marco', userId: 'marco', seenAt: null),
      isFalse,
    );
    expect(
      chatIsUnread(chatAt: at, chatBy: 'ada', userId: 'marco', seenAt: at),
      isFalse,
    );
    expect(
      chatIsUnread(
        chatAt: at.add(const Duration(seconds: 1)),
        chatBy: 'ada',
        userId: 'marco',
        seenAt: at,
      ),
      isTrue,
    );
  });

  test('a chime plays only for a new message while the app is open', () {
    final at = DateTime.utc(2026, 1, 1, 10);
    expect(
      chatShouldChime(
        previousReady: true,
        previousAt: at,
        nextAt: at.add(const Duration(seconds: 1)),
        nextBy: 'ada',
        userId: 'marco',
        chatVisible: false,
        appResumed: true,
      ),
      isTrue,
    );
    expect(
      chatShouldChime(
        previousReady: false,
        previousAt: null,
        nextAt: at,
        nextBy: 'ada',
        userId: 'marco',
        chatVisible: false,
        appResumed: true,
      ),
      isFalse,
    );
    expect(
      chatShouldChime(
        previousReady: true,
        previousAt: at,
        nextAt: at.add(const Duration(seconds: 1)),
        nextBy: 'ada',
        userId: 'marco',
        chatVisible: true,
        appResumed: true,
      ),
      isFalse,
    );
    expect(
      chatShouldChime(
        previousReady: true,
        previousAt: at,
        nextAt: at.add(const Duration(seconds: 1)),
        nextBy: 'marco',
        userId: 'marco',
        chatVisible: false,
        appResumed: true,
      ),
      isFalse,
    );
    expect(
      chatShouldChime(
        previousReady: true,
        previousAt: at,
        nextAt: at.add(const Duration(seconds: 1)),
        nextBy: 'ada',
        userId: 'marco',
        chatVisible: false,
        appResumed: false,
      ),
      isFalse,
    );
  });

  test('web addresses in a message are links', () {
    final spans = chatMessageSpans(
      'see https://example.com/docs, and www.foqui.app/join.',
    );

    expect(spans.map((span) => span.text), [
      'see ',
      'https://example.com/docs',
      ', and ',
      'www.foqui.app/join',
      '.',
    ]);
    expect(spans[1].uri, Uri.parse('https://example.com/docs'));
    expect(spans[3].uri, Uri.parse('https://www.foqui.app/join'));
    expect(
      chatMessageSpans('HTTPS://Example.com/A').single.uri,
      Uri.parse('https://example.com/A'),
    );
  });

  test('punctuation around a link stays outside it', () {
    final spans = chatMessageSpans('read (https://example.com/a_(b)).');

    expect(spans.map((span) => span.text), [
      'read (',
      'https://example.com/a_(b)',
      ').',
    ]);
    expect(spans[1].uri, Uri.parse('https://example.com/a_(b)'));
  });

  test('ordinary text is not a link', () {
    expect(chatMessageSpans('meet at 1.2 and talk').single.uri, isNull);
    expect(chatMessageSpans('prefixhttps://example.com').single.uri, isNull);
  });

  testWidgets('a web address in a message can be tapped', (tester) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: ChatMessageText(text: 'see https://example.com/docs.'),
        ),
      ),
    );

    final text = tester.widget<Text>(
      find.text('see https://example.com/docs.'),
    );
    final children = (text.textSpan! as TextSpan).children!.cast<TextSpan>();
    expect(children.map((span) => span.text), [
      'see ',
      'https://example.com/docs',
      '.',
    ]);
    expect(children[1].recognizer, isA<TapGestureRecognizer>());
    expect(children[1].style?.decoration, TextDecoration.underline);
    expect(children[0].recognizer, isNull);
    expect(children[2].recognizer, isNull);
  });
}
