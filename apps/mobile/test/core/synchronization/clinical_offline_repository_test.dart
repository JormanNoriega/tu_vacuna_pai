import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/storage/app_database.dart';
import 'package:tu_vacuna_pai/core/synchronization/clinical_offline_repository.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_outbox.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_status.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_operation.dart';
import 'package:tu_vacuna_pai/features/attentions/domain/entities/attention_registration.dart';
import 'package:tu_vacuna_pai/features/patients/domain/entities/new_patient.dart';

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
      id: 'user-1',
      email: 'vac@test.co',
      fullName: 'Vacunador',
      institutionId: 'inst-1',
      roles: const ['VACCINATOR'],
      permissions: const ['ATTENTION_CREATE', 'PATIENT_WRITE'],
      offlineWindowHours: 24,
      lastOnlineValidation: 0,
    );
  });

  tearDown(() => db.close());

  RegistrationDose registrationDose(
    String id, {
    Object vaccineId = 'vaccine',
  }) => RegistrationDose(
    id: id,
    vaccineName: 'BCG',
    doseLabel: 'Única',
    data: {
      'vaccineId': vaccineId,
      'doseOptionId': 'option',
      'applicationDate': '2026-12-20T12:00:00Z',
      'lotNumber': 'L-1',
    },
  );

  test(
    'confirmación completa encola una operación y el reintento no duplica',
    () async {
      await clinical.saveDraft({
        'fields': {'name': 'Ana'},
      });
      final details = {
        'patientId': 'patient',
        'attentionDate': '2026-12-20T12:00:00Z',
        'campaignId': 'campaign',
        'campaignPlaceId': 'place',
      };
      final doses = [registrationDose('one'), registrationDose('two')];
      for (var i = 0; i < 2; i++) {
        final saved = await clinical.registerAttentionLocal(
          attentionId: 'registration',
          details: details,
          doses: doses,
        );
        expect(saved.status, 'COMPLETED');
        expect(saved.doses, hasLength(2));
      }
      final pending = await outbox.pendingEntries();
      expect(pending, hasLength(1));
      expect(
        pending.single.operation.commandType,
        SyncCommandType.registerAttention,
      );
      // La jornada y el lugar elegidos sin conexión viajan con la atención.
      expect(
        pending.single.operation.payload['attention'],
        allOf(
          containsPair('campaignId', 'campaign'),
          containsPair('campaignPlaceId', 'place'),
        ),
      );
      expect(await clinical.loadDraft(), isEmpty);
      await expectLater(
        clinical.registerAttentionLocal(
          attentionId: 'registration',
          details: {...details, 'observations': 'changed'},
          doses: doses,
        ),
        throwsStateError,
      );
      expect(
        (await db.attentionLocalById('registration'))!.observations,
        isNull,
      );
    },
  );

  test(
    'fallo al escribir segunda dosis revierte atención, primera dosis y outbox',
    () async {
      final draft = {
        'fields': {'name': 'Ana'},
      };
      await clinical.saveDraft(draft);
      await expectLater(
        clinical.registerAttentionLocal(
          attentionId: 'registration',
          details: {'patientId': 'patient'},
          doses: [
            registrationDose('one'),
            registrationDose('two', vaccineId: 123),
          ],
        ),
        throwsA(isA<TypeError>()),
      );
      expect(await db.attentionLocalById('registration'), isNull);
      expect(await db.appliedDoseLocalById('one'), isNull);
      expect(await outbox.pendingCount(), 0);
      expect(await clinical.loadDraft(), draft);
    },
  );

  test('confirmación rechaza atención sin dosis o con ids repetidos', () async {
    for (final doses in <List<RegistrationDose>>[
      [],
      [registrationDose('same'), registrationDose('same')],
    ]) {
      await expectLater(
        clinical.registerAttentionLocal(
          attentionId: 'registration',
          details: {'patientId': 'patient'},
          doses: doses,
        ),
        throwsStateError,
      );
    }
    expect(await outbox.pendingCount(), 0);
  });

  test(
    'una atención confirmada no admite dosis ni edición posterior',
    () async {
      await clinical.registerAttentionLocal(
        attentionId: 'registration',
        details: {'patientId': 'patient'},
        doses: [registrationDose('one')],
      );
      await expectLater(
        clinical.registerDoseLocal(
          attentionId: 'registration',
          vaccineId: 'vaccine',
          doseOptionId: 'option',
          vaccineNameSnapshot: 'BCG',
        ),
        throwsStateError,
      );
      await expectLater(
        clinical.updateAttentionLocal('registration', {
          'observations': 'change',
        }),
        throwsStateError,
      );
      expect(await outbox.pendingCount(), 1);
    },
  );

  const input = NewPatientInput(
    documentType: 'CC',
    documentNumber: '10203040',
    firstName: 'Maria',
    lastName: 'Gomez',
    birthDate: '1990-05-01',
    sex: 'FEMALE',
    contacts: [NewPatientContact(type: 'PHONE', value: '3001234567')],
    addresses: [NewPatientAddress(street: 'Calle 1', departmentId: 'dep-1')],
    guardians: [
      NewPatientGuardian(relationship: 'MOTHER', fullName: 'Luisa Gomez'),
    ],
  );

  test('crea paciente local y encola su comando', () async {
    final write = await clinical.createPatient(
      institutionId: 'inst-1',
      input: input,
    );

    final patient = await db.patientLocalById(write.entity.id);
    expect(patient!.documentNumber, '10203040');
    expect(patient.phone, '3001234567');
    expect(patient.syncState, SyncAggregateState.pendingSync.value);

    final guardians = await db.patientGuardiansFor(write.entity.id);
    expect(guardians.single.fullName, 'Luisa Gomez');
    expect(await outbox.pendingCount(), 1);
  });

  test('encadena atencion, dosis y completado con dependencias', () async {
    final patient = await clinical.createPatient(
      institutionId: 'inst-1',
      input: input,
    );
    final attention = await clinical.createAttention(
      institutionId: 'inst-1',
      patientId: patient.entity.id,
      observations: 'Control',
      dependencies: [patient.operationId],
    );
    final dose = await clinical.registerDose(
      attentionId: attention.entity.id,
      vaccineId: 'vac-1',
      doseOptionId: 'dose-1',
      vaccineNameSnapshot: 'BCG',
      dependencies: [attention.operationId],
    );
    await clinical.completeAttention(
      attentionId: attention.entity.id,
      dependencies: [dose.operationId],
    );

    final attentionLocal = await db.attentionLocalById(attention.entity.id);
    expect(attentionLocal!.status, 'COMPLETED');
    expect(
      (await db.appliedDosesLocalByAttention(attention.entity.id))
          .single
          .vaccineNameSnapshot,
      'BCG',
    );
    expect(await outbox.pendingCount(), 4);

    final doseEntry = await outbox.byOperationId(dose.operationId);
    expect(doseEntry!.operation.dependencies, [attention.operationId]);
  });

  test('fachada de dominio: busca y encadena toda la cadena clinica', () async {
    final patient = await clinical.createPatientLocal(input);
    expect(patient.documentNumber, '10203040');
    expect(patient.fullName, 'Maria Gomez');

    final found = await clinical.findPatients(
      documentType: 'CC',
      documentNumber: '10203040',
    );
    expect(found.single.id, patient.id);

    final attention = await clinical.createAttentionLocal(
      patientId: patient.id,
      observations: 'Control',
    );
    expect(attention.patientId, patient.id);

    final dose = await clinical.registerDoseLocal(
      attentionId: attention.id,
      vaccineId: 'vac-1',
      doseOptionId: 'dose-1',
      vaccineNameSnapshot: 'BCG',
      doseLabelSnapshot: 'Recien nacido',
    );
    expect(dose.vaccineNameSnapshot, 'BCG');

    final completed = await clinical.completeAttentionLocal(
      attentionId: attention.id,
    );
    expect(completed.status, 'COMPLETED');
    expect(completed.doses.single.id, dose.id);
    expect(await outbox.pendingCount(), 4);
  });

  test(
    'reintento de dosis conserva evidencia y rechaza cambios con el mismo id',
    () async {
      final attention = await clinical.createAttentionLocal(patientId: 'pat-1');
      Future<ClinicalWrite<AppliedDosesLocalData>> register(
        String manufacturer, {
        bool reordered = false,
      }) => clinical.registerDose(
        id: 'stable-dose',
        attentionId: attention.id,
        vaccineId: 'vac-1',
        doseOptionId: 'dose-1',
        vaccineNameSnapshot: 'BCG',
        provisionalLot: reordered
            ? {'manufacturer': manufacturer, 'lotNumber': 'LOT-1'}
            : {'lotNumber': 'LOT-1', 'manufacturer': manufacturer},
      );
      final original = await register('Original');
      final retry = await register('Original', reordered: true);
      expect(retry.entity, original.entity);
      await expectLater(register('Changed'), throwsStateError);
      expect(await db.appliedDoseLocalById('stable-dose'), original.entity);
      expect(await outbox.pendingCount(), 2);
    },
  );

  test(
    'persiste coordenadas geograficas en atencion local y payload del outbox',
    () async {
      final attention = await clinical.createAttentionLocal(
        patientId: 'pat-1',
        latitude: 4.7110,
        longitude: -74.0721,
      );
      expect(attention.latitude, 4.7110);
      expect(attention.longitude, -74.0721);

      final localRow = await db.attentionLocalById(attention.id);
      expect(localRow!.latitude, 4.7110);
      expect(localRow.longitude, -74.0721);

      final outboxEntries = await outbox.pendingOperations();
      final createAttentionOp = outboxEntries.firstWhere(
        (entry) => entry.operation.aggregateId == attention.id,
      );
      expect(createAttentionOp.operation.payload['latitude'], 4.7110);
      expect(createAttentionOp.operation.payload['longitude'], -74.0721);
    },
  );
}
