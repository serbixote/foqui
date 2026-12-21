import 'dart:convert';

import 'package:easy_localization/easy_localization.dart' as ez;
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';

/// Regional and script variants come before the language-only locale so a
/// device set to `en_GB` or `zh_TW` does not stop at `en` or `zh`.
const foquiLocales = <Locale>[
  Locale('en', 'GB'),
  Locale('en', 'AU'),
  Locale('en', 'CA'),
  Locale('en'),
  Locale('ar'),
  Locale('bn'),
  Locale('ca'),
  Locale('cs'),
  Locale('da'),
  Locale('nl'),
  Locale('fi'),
  Locale('fr', 'CA'),
  Locale('fr'),
  Locale('de'),
  Locale('el'),
  Locale('gu'),
  Locale('he'),
  Locale('iw'),
  Locale('hi'),
  Locale('hr'),
  Locale('hu'),
  Locale('id'),
  Locale('in'),
  Locale('it'),
  Locale('ja'),
  Locale('kn'),
  Locale('ko'),
  Locale('ms'),
  Locale('ml'),
  Locale('mr'),
  Locale('nb'),
  Locale('no'),
  Locale('pl'),
  Locale('pt', 'PT'),
  Locale('pt', 'BR'),
  Locale('pt'),
  Locale('pa'),
  Locale('ro'),
  Locale('ru'),
  Locale('sk'),
  Locale('sl'),
  Locale('es', 'ES'),
  Locale('es', 'MX'),
  Locale('es'),
  Locale('sv'),
  Locale('ta'),
  Locale('te'),
  Locale('th'),
  Locale('tr'),
  Locale('uk'),
  Locale('ur'),
  Locale('vi'),
  Locale.fromSubtags(languageCode: 'zh', scriptCode: 'Hant'),
  Locale('zh', 'TW'),
  Locale('zh', 'HK'),
  Locale('zh', 'MO'),
  Locale.fromSubtags(languageCode: 'zh', scriptCode: 'Hans'),
  Locale('zh', 'CN'),
  Locale('zh', 'SG'),
  Locale('zh'),
];

const monthKeys = <String>[
  'month_jan',
  'month_feb',
  'month_mar',
  'month_apr',
  'month_may',
  'month_jun',
  'month_jul',
  'month_aug',
  'month_sep',
  'month_oct',
  'month_nov',
  'month_dec',
];

const weekdayKeys = <String>[
  'weekday_mon',
  'weekday_tue',
  'weekday_wed',
  'weekday_thu',
  'weekday_fri',
  'weekday_sat',
  'weekday_sun',
];

const _regionalTags = <String>{
  'en-GB',
  'en-AU',
  'en-CA',
  'es-ES',
  'es-MX',
  'pt-BR',
  'pt-PT',
  'fr-CA',
};

Map<String, String>? _english;

/// Catalogs already read from disk. Serving them from memory lets the first
/// frame resolve strings without another asset round trip.
final translationCache = <String, Map<String, dynamic>>{};

/// File name, without `.json`, for the catalog that should serve [locale].
String translationAssetTag(Locale locale) {
  final language = locale.languageCode;
  final script = locale.scriptCode;
  final country = locale.countryCode;

  if (language == 'zh') {
    if (script == 'Hant' ||
        country == 'TW' ||
        country == 'HK' ||
        country == 'MO') {
      return 'zh-Hant';
    }
    return 'zh-Hans';
  }
  if (language == 'no') return 'nb';
  if (language == 'iw') return 'he';
  if (language == 'in') return 'id';

  if (country != null && country.isNotEmpty) {
    final tag = '$language-$country';
    if (_regionalTags.contains(tag)) return tag;
  }
  return language;
}

/// Loads every catalog. The English one also covers tests that never mount
/// [ez.EasyLocalization].
Future<void> loadEnglishCatalog() async {
  final tags = <String>{
    'en',
    for (final locale in foquiLocales) translationAssetTag(locale),
  };
  for (final tag in tags) {
    if (translationCache.containsKey(tag)) continue;
    final raw = await rootBundle.loadString('assets/translations/$tag.json');
    translationCache[tag] = jsonDecode(raw) as Map<String, dynamic>;
  }
  _english = {
    for (final entry in translationCache['en']!.entries)
      entry.key: entry.value as String,
  };
}

class FoquiAssetLoader extends ez.AssetLoader {
  const FoquiAssetLoader();

  @override
  Future<Map<String, dynamic>?> load(String path, Locale locale) async {
    final tag = translationAssetTag(locale);
    final cached = translationCache[tag];
    if (cached != null) return cached;
    final raw = await rootBundle.loadString('$path/$tag.json');
    final decoded = jsonDecode(raw) as Map<String, dynamic>;
    translationCache[tag] = decoded;
    return decoded;
  }
}

/// Looks up [key] with easy_localization, then the English catalog.
String tr(String key, {List<String>? args, Map<String, String>? namedArgs}) {
  if (ez.trExists(key)) {
    return ez.tr(key, args: args, namedArgs: namedArgs);
  }
  return _fill(_english?[key] ?? key, args, namedArgs);
}

String monthShort(int month) => tr(monthKeys[month - 1]);

String weekdayShort(int weekday) => tr(weekdayKeys[weekday - 1]);

String counted(int count, {required String one, required String many}) {
  if (count == 1) return tr(one);
  return tr(many, args: ['$count']);
}

String _fill(
  String template,
  List<String>? args,
  Map<String, String>? namedArgs,
) {
  var result = template;
  if (namedArgs != null) {
    for (final entry in namedArgs.entries) {
      result = result.replaceAll('{${entry.key}}', entry.value);
    }
  }
  if (args != null) {
    for (final arg in args) {
      result = result.replaceFirst('{}', arg);
    }
  }
  return result;
}
