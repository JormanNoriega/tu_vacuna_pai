import 'dart:convert';

import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:tu_vacuna_pai/core/network/api_client.dart';
import 'package:tu_vacuna_pai/core/storage/app_database.dart';
import 'package:tu_vacuna_pai/features/attentions/data/campaign_repository.dart';

void main() {
  late AppDatabase db;
  late CampaignRepository repository;
  late http.Response Function() respond;
  late int requests;

  Future<void> signIn(
    String id, {
    List<String> permissions = const ['ATTENTION_CREATE'],
  }) async {
    await db.clearCurrentUser();
    await db.upsertCurrentUser(
      id: id,
      email: '$id@test.co',
      fullName: id,
      institutionId: 'inst-1',
      roles: const ['VACCINATOR'],
      permissions: permissions,
      offlineWindowHours: 24,
      lastOnlineValidation: 0,
    );
  }

  http.Response campaigns() => http.Response(
    jsonEncode([
      {
        'id': 'c1',
        'name': 'Rural',
        'startsOn': '2026-12-20',
        'endsOn': '2026-12-22',
        'status': 'ACTIVE',
        'places': [
          {'id': 'p1', 'name': 'El Salado', 'mine': true},
        ],
        'attentions': 1,
        'people': 1,
        'doses': 2,
      },
    ]),
    200,
  );

  setUp(() async {
    db = AppDatabase(NativeDatabase.memory());
    requests = 0;
    respond = campaigns;
    repository = CampaignRepository(
      db,
      ApiClient(
        baseUrl: 'http://localhost',
        httpClient: MockClient((request) async {
          requests++;
          expect(
            request.url.path,
            '/institutions/inst-1/inventory/my-campaigns',
          );
          return respond();
        }),
      ),
    );
    await signIn('user-1');
  });

  tearDown(() => db.close());

  test('un fallo de red conserva la última copia y la elección', () async {
    await repository.refresh('token');
    await repository.remember(
      const CampaignChoice(campaignId: 'c1', placeId: 'p1', offered: {'c1'}),
    );
    respond = () => http.Response('{}', 503);
    await repository.refresh('token');
    expect((await repository.list()).single.places.single.mine, isTrue);
    expect((await repository.choice())!.toAttention(), {
      'campaignId': 'c1',
      'campaignPlaceId': 'p1',
    });
  });

  test('otro usuario del mismo teléfono no ve jornadas ni elección', () async {
    await repository.refresh('token');
    await repository.remember(const CampaignChoice(campaignId: 'c1'));
    await signIn('user-2');
    expect(await repository.list(), isEmpty);
    expect(await repository.choice(), isNull);
    await signIn('user-1');
    expect(await repository.list(), hasLength(1));
    expect((await repository.choice())!.campaignId, 'c1');
  });

  test('sin permiso para atender no consulta el servidor', () async {
    await signIn('admin', permissions: const ['INVENTORY_READ']);
    await repository.refresh('token');
    expect(requests, 0);
  });
}
