import 'dart:convert';

import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:tu_vacuna_pai/core/network/api_client.dart';
import 'package:tu_vacuna_pai/core/storage/app_database.dart';
import 'package:tu_vacuna_pai/core/synchronization/clinical_offline_repository.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_engine.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_operation.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_outbox.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_status.dart';
import 'package:tu_vacuna_pai/features/patients/domain/entities/new_patient.dart';
import 'package:tu_vacuna_pai/features/inventory/data/clinical_lot_repository.dart';

import '../../features/admin/fake_admin_repository.dart';

void main() {
  late AppDatabase db;
  late SyncOutboxRepository outbox;
  late ClinicalOfflineRepository clinical;
  setUp(() async {
    db = AppDatabase(NativeDatabase.memory());
    outbox = SyncOutboxRepository(db);
    clinical = ClinicalOfflineRepository(
      database: db,
      outboxRepository: outbox,
    );
    await db.upsertCurrentUser(
      id: 'user',
      email: 'test@test.co',
      fullName: 'Test',
      institutionId: 'institution',
      roles: ['VACCINATOR'],
      permissions: ['ATTENTION_CREATE', 'PATIENT_WRITE'],
      offlineWindowHours: 72,
      lastOnlineValidation: 0,
    );
  });
  tearDown(() => db.close());

  Future<String> attention() async {
    final patient = await clinical.createPatientLocal(
      const NewPatientInput(
        documentType: 'CC',
        documentNumber: '123',
        firstName: 'Ana',
        lastName: 'Diaz',
        birthDate: '2000-01-01',
        sex: 'FEMALE',
        secondName: 'Maria',
        authorizeCalls: true,
      ),
    );
    return (await clinical.createAttentionLocal(patientId: patient.id)).id;
  }

  SyncEngine engine(http.Client client) => SyncEngine(
    apiClient: ApiClient(baseUrl: 'http://local', httpClient: client),
    outbox: outbox,
    database: db,
    sessionManager: FakeSessionManager('token'),
  );

  test(
    'respuesta perdida reintenta mismos IDs y eco no revierte cierre local',
    () async {
      final id = await attention();
      await clinical.registerDoseLocal(
        id: 'dose-1',
        attentionId: id,
        vaccineId: 'vaccine',
        doseOptionId: 'option',
        vaccineNameSnapshot: 'BCG',
        lotNumber: 'LOT',
        syringeLot: 'SYR',
        diluent: 'DIL',
        vialCount: 1,
        customObservation: 'Observación',
      );
      await clinical.updateAttentionLocal(id, {
        'completeScheme': true,
        'paiwebRegistered': false,
        'paiwebNotRegisteredReason': 'Sin conexión',
        'observations': 'Nota',
      });
      await clinical.completeAttentionLocal(attentionId: id);
      final server = <String, Map<String, dynamic>>{};
      var loseResponse = true;
      final sync = engine(
        MockClient((request) async {
          if (request.url.path.endsWith('/push')) {
            final ops = (jsonDecode(request.body) as Map)['operations'] as List;
            for (final op in ops.cast<Map<String, dynamic>>()) {
              server.putIfAbsent(op['operationId'] as String, () => op);
            }
            if (loseResponse) {
              loseResponse = false;
              throw http.ClientException('Respuesta perdida');
            }
            return http.Response(
              jsonEncode({'accepted': server.keys.toList(), 'rejected': []}),
              200,
            );
          }
          return http.Response(
            jsonEncode({
              'operations': server.values.toList(),
              'nextCursor': '5|',
            }),
            200,
          );
        }),
      );
      expect((await sync.syncOnce()).isSuccess, isFalse);
      final original = (await outbox.pendingEntries())
          .map((e) => e.operation.operationId)
          .toList();
      for (final op in original) {
        await outbox.requeue(op);
      }
      expect((await sync.syncOnce()).isSuccess, isTrue);
      expect(server.length, original.length);
      expect(await outbox.unresolvedEntries(), isEmpty);
      final restored = await clinical.attentionLocalWithDoses(id);
      expect(restored.status, 'COMPLETED');
      expect(restored.completeScheme, isTrue);
      expect(restored.paiwebNotRegisteredReason, 'Sin conexión');
      expect(restored.doses.single.lotNumber, 'LOT');
      final dose = await db.appliedDoseLocalById('dose-1');
      expect(jsonDecode(dose!.details)['syringeLot'], 'SYR');
      final completion = server.values.singleWhere(
        (op) => op['commandType'] == 'COMPLETE_ATTENTION',
      );
      expect(completion['dependencies'], contains('dose-1'));
    },
  );

  test(
    'cortes repetidos nunca abandonan operaciones ni informan éxito',
    () async {
      await attention();
      final sync = engine(
        MockClient((_) async => throw http.ClientException('Sin red')),
      );
      for (var i = 0; i < 10; i++) {
        for (final entry in await outbox.pendingEntries()) {
          await outbox.requeue(entry.operation.operationId);
        }
        expect((await sync.syncOnce()).isSuccess, isFalse);
      }
      expect(await outbox.operationsByStatus(SyncOutboxStatus.failed), isEmpty);
      expect(await outbox.pendingEntries(), hasLength(2));
    },
  );

  test('una confirmación ausente no queda atascada en PROCESSING', () async {
    await attention();
    final result = await engine(
      MockClient(
        (_) async => http.Response('{"accepted":[],"rejected":[]}', 200),
      ),
    ).syncOnce();
    expect(result.isSuccess, isFalse);
    expect(
      await outbox.operationsByStatus(SyncOutboxStatus.processing),
      isEmpty,
    );
  });

  test('repetir guardado de dosis y cierre no duplica operaciones', () async {
    final id = await attention();
    for (var i = 0; i < 2; i++) {
      await clinical.registerDoseLocal(
        id: 'dose',
        attentionId: id,
        vaccineId: 'v',
        doseOptionId: 'd',
        vaccineNameSnapshot: 'Vacuna',
        lotNumber: 'L',
      );
    }
    await clinical.completeAttentionLocal(attentionId: id);
    await clinical.completeAttentionLocal(attentionId: id);
    expect((await clinical.attentionLocalWithDoses(id)).doses, hasLength(1));
    expect(
      (await outbox.pendingEntries()).where(
        (e) => e.operation.commandType == SyncCommandType.completeAttention,
      ),
      hasLength(1),
    );
  });

  test('pull inválido revierte filas y cursor juntos', () async {
    final sync = engine(
      MockClient(
        (_) async => http.Response(
          jsonEncode({
            'operations': [
              {
                'operationId': 'p',
                'commandType': 'CREATE_PATIENT',
                'aggregateId': 'p',
                'payload': {'firstName': 'Ana'},
              },
              {
                'operationId': 'x',
                'commandType': 'UNKNOWN',
                'aggregateId': 'x',
                'payload': {},
              },
            ],
            'nextCursor': '2|',
          }),
          200,
        ),
      ),
    );
    expect((await sync.syncOnce()).isSuccess, isFalse);
    expect(await db.patientLocalById('p'), isNull);
    expect(await db.syncMetadataValue('last_pull_cursor'), isNull);
  });

  test(
    'lotes y borrador se recuperan localmente sin llamadas de red',
    () async {
      var calls = 0;
      final api = ApiClient(
        baseUrl: 'http://local',
        httpClient: MockClient((_) async {
          calls++;
          throw http.ClientException('Sin conexión');
        }),
      );
      final lots = ClinicalLotRepository(db, api);
      final declared = await lots.declare(
        vaccineId: 'v',
        lotNumber: 'L',
        manufacturer: 'Fabricante',
        expiresOn: '2030-01-01',
      );
      final duplicate = await lots.declare(
        vaccineId: 'v',
        lotNumber: 'l',
        manufacturer: 'fabricante',
        expiresOn: '2030-01-01',
      );
      expect(duplicate.id, declared.id);
      expect(
        (await ClinicalLotRepository(db, api).forVaccine('v'))
            .single
            .provisional,
        isTrue,
      );
      expect(await lots.forVaccine('otra'), isEmpty);
      await clinical.saveDraft({'step': 3, 'doseId': 'estable'});
      final reopened = ClinicalOfflineRepository(
        database: db,
        outboxRepository: outbox,
      );
      expect((await reopened.loadDraft())!['doseId'], 'estable');
      expect(calls, 0);
    },
  );
}
