import 'package:deenly/core/services/firebase_push_service.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('campaignDisplayText ignores empty payloads', () {
    expect(
      FirebasePushService.campaignDisplayText(title: '  ', body: ''),
      isNull,
    );
  });

  test('campaignDisplayText fills a default title when only body is set', () {
    final display = FirebasePushService.campaignDisplayText(
      title: null,
      body: ' Ramadan starts tonight ',
    );
    expect(display?.title, 'Deen Focus');
    expect(display?.body, 'Ramadan starts tonight');
  });

  test('campaignDisplayText keeps a provided title', () {
    final display = FirebasePushService.campaignDisplayText(
      title: ' Deen Focus ',
      body: 'New feature',
    );
    expect(display?.title, 'Deen Focus');
    expect(display?.body, 'New feature');
  });
}
