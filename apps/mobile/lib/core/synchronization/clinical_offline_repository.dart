import 'dart:convert';

import 'package:collection/collection.dart';
import 'package:drift/drift.dart' show Value, OrderingTerm;

import '../storage/app_database.dart';
import '../utils/uuid.dart';
import 'command_payloads.dart';
import 'sync_operation.dart';
import 'sync_outbox.dart';
import 'sync_status.dart';
import '../../features/attentions/domain/entities/attention.dart';
import '../../features/attentions/domain/entities/attention_registration.dart';
import '../../features/patients/domain/entities/new_patient.dart';
import '../../features/patients/domain/entities/patient.dart';

/// Resultado de una escritura clinica local: la entidad persistida y la
/// operacion encolada (para encadenar dependencias).
class ClinicalWrite<T> {
  const ClinicalWrite({required this.entity, required this.operationId});

  final T entity;
  final String operationId;
}

/// Repositorio local-first del flujo clinico offline (Fase 1).
///
/// Escribe el agregado en el working set local y encola su comando en el
/// outbox de forma atomica. No requiere red ni token: la sincronizacion la
/// resuelve despues el [SyncEngine].
///
/// Los repositorios online existentes (`patients_repository_impl`,
/// `attentions_repository_impl`) se mantienen para los caminos online-first;
/// este repositorio es el que consumira el wizard offline.
class ClinicalOfflineRepository {
  ClinicalOfflineRepository({
    required AppDatabase database,
    required SyncOutboxRepository outboxRepository,
  }) : _db = database,
       _outbox = outboxRepository;

  final AppDatabase _db;
  final SyncOutboxRepository _outbox;

  AppDatabase get database => _db;

  Future<String> _draftKey() async {
    final profile = await _db.currentUserProfile();
    if (profile == null) throw StateError('No hay perfil local.');
    return 'attention_draft:${profile.institutionId}:${profile.id}';
  }

  Future<void> saveDraft(Map<String, dynamic> draft) async =>
      _db.setSyncMetadata(await _draftKey(), jsonEncode(draft));

  Future<Map<String, dynamic>?> loadDraft() async {
    final raw = await _db.syncMetadataValue(await _draftKey());
    return raw == null ? null : jsonDecode(raw) as Map<String, dynamic>;
  }

  /// Confirmación indivisible: atención final, dosis, outbox y retirada del
  /// borrador se confirman juntos. Un fallo conserva el borrador y no deja dosis.
  Future<Attention> registerAttentionLocal({
    required String attentionId,
    required Map<String, dynamic> details,
    required List<RegistrationDose> doses,
  }) => _db.transaction(() async {
    if (doses.isEmpty ||
        doses.length > 100 ||
        doses.map((dose) => dose.id).toSet().length != doses.length) {
      throw StateError(
        'Confirma entre una y cien dosis, sin identificadores repetidos.',
      );
    }
    final profile = await _db.currentUserProfile();
    if (profile == null) throw StateError('No hay perfil local.');
    final patientId = details['patientId'] as String;
    final payload = {
      'attention': details,
      'doses': doses.map((dose) => dose.toJson()).toList(),
    };
    final previous = await _outbox.byOperationId(attentionId);
    if (previous != null) {
      if (previous.operation.commandType != SyncCommandType.registerAttention ||
          !const DeepCollectionEquality().equals(
            previous.operation.payload,
            payload,
          )) {
        throw StateError('La atención ya se guardó con otros datos.');
      }
      return attentionLocalWithDoses(attentionId);
    }
    if (await _db.attentionLocalById(attentionId) != null) {
      throw StateError('La atención ya existe.');
    }
    for (final dose in doses) {
      if (await _db.appliedDoseLocalById(dose.id) != null) {
        throw StateError('Una dosis ya pertenece a un registro guardado.');
      }
    }
    await _outbox.commitLocalWrite(
      operation: SyncOperation(
        operationId: attentionId,
        commandType: SyncCommandType.registerAttention,
        aggregateId: attentionId,
        payload: payload,
        dependencies: await _dependencies(patientId),
        summary: 'Atención completa · ${doses.length} dosis',
      ),
      writeLocal: () async {
        await _db.upsertAttentionLocal(
          AttentionsLocalCompanion.insert(
            id: attentionId,
            institutionId: profile.institutionId,
            patientId: patientId,
            vaccinatorId: Value(profile.id),
            status: 'COMPLETED',
            attentionDate: Value(_epoch(details['attentionDate'] as String?)),
            observations: Value(details['observations'] as String?),
            latitude: Value((details['latitude'] as num?)?.toDouble()),
            longitude: Value((details['longitude'] as num?)?.toDouble()),
            details: Value(jsonEncode(details)),
            version: 0,
            syncState: SyncAggregateState.pendingSync.value,
            updatedAt: _epochNow(),
          ),
        );
        for (final dose in doses) {
          final data = dose.data;
          await _db.upsertAppliedDoseLocal(
            AppliedDosesLocalCompanion.insert(
              id: dose.id,
              attentionId: attentionId,
              vaccineId: Value(data['vaccineId'] as String),
              status: 'REGISTERED',
              appliedAt:
                  _epoch(data['applicationDate'] as String?) ?? _epochNow(),
              lot: Value(data['lotNumber'] as String?),
              details: Value(
                jsonEncode({
                  ...data,
                  'attentionId': attentionId,
                  'vaccineName': dose.vaccineName,
                  'doseLabel': dose.doseLabel,
                }),
              ),
              vaccineNameSnapshot: dose.vaccineName,
              doseLabelSnapshot: Value(dose.doseLabel),
              syncState: SyncAggregateState.pendingSync.value,
              updatedAt: _epochNow(),
            ),
          );
        }
        await saveDraft({});
      },
    );
    return attentionLocalWithDoses(attentionId);
  });

  Future<Patient?> patientById(String id) async {
    final row = await _db.patientLocalById(id);
    return row == null ? null : _toPatient(row);
  }

  Future<List<String>> _dependencies(String aggregateId) async {
    final rows =
        await (_db.select(_db.syncOutbox)
              ..where((t) => t.aggregateId.equals(aggregateId))
              ..orderBy([(t) => OrderingTerm.asc(t.id)]))
            .get();
    return rows.map((row) => row.operationId).toList();
  }

  Future<ClinicalWrite<PatientsLocalData>> createPatient({
    required String institutionId,
    required NewPatientInput input,
  }) async {
    final patientId = uuidV4();
    final operation = SyncOperation(
      operationId: uuidV4(),
      commandType: SyncCommandType.createPatient,
      aggregateId: patientId,
      payload: CommandPayloads.createPatient(input),
      summary: 'Paciente nuevo - ${input.firstName} ${input.lastName}'.trim(),
    );

    await _outbox.commitLocalWrite(
      writeLocal: () async {
        await _db.upsertPatientLocal(
          _patientCompanion(institutionId, patientId, input),
        );
        final guardians = input.guardians;
        if (guardians.isNotEmpty) {
          await _db.replacePatientGuardiansLocal(patientId, [
            for (final guardian in guardians)
              PatientGuardiansLocalCompanion.insert(
                id: uuidV4(),
                patientId: patientId,
                fullName: guardian.fullName,
                relationship: guardian.relationship,
                phone: Value(guardian.phone),
              ),
          ]);
        }
      },
      operation: operation,
    );

    final entity = await _db.patientLocalById(patientId);
    return ClinicalWrite(entity: entity!, operationId: operation.operationId);
  }

  Future<ClinicalWrite<AttentionsLocalData>> createAttention({
    required String institutionId,
    required String patientId,
    String? vaccinatorId,
    String? attentionDate,
    String? observations,
    double? latitude,
    double? longitude,
    String? summary,
    List<String> dependencies = const [],
  }) async {
    final attentionId = uuidV4();
    final operation = SyncOperation(
      operationId: uuidV4(),
      commandType: SyncCommandType.createAttention,
      aggregateId: attentionId,
      payload: CommandPayloads.createAttention(
        patientId: patientId,
        attentionDate: attentionDate,
        observations: observations,
        latitude: latitude,
        longitude: longitude,
      ),
      summary: summary ?? 'Atencion',
      dependencies: dependencies,
    );

    await _outbox.commitLocalWrite(
      writeLocal: () => _db.upsertAttentionLocal(
        AttentionsLocalCompanion.insert(
          id: attentionId,
          institutionId: institutionId,
          patientId: patientId,
          vaccinatorId: Value(vaccinatorId),
          status: 'DRAFT',
          attentionDate: Value(_epoch(attentionDate)),
          observations: Value(observations),
          latitude: Value(latitude),
          longitude: Value(longitude),
          version: 0,
          syncState: SyncAggregateState.pendingSync.value,
          updatedAt: _epochNow(),
        ),
      ),
      operation: operation,
    );

    final entity = await _db.attentionLocalById(attentionId);
    return ClinicalWrite(entity: entity!, operationId: operation.operationId);
  }

  Future<ClinicalWrite<AppliedDosesLocalData>> registerDose({
    required String attentionId,
    required String vaccineId,
    required String doseOptionId,
    required String vaccineNameSnapshot,
    String? pneumococcalTypeOptionId,
    String? doseLabelSnapshot,
    String? lotNumber,
    String? applicationDate,
    String? selectedLaboratoryId,
    String? selectedSyringeId,
    String? selectedDropperId,
    String? selectedObservationId,
    String? id,
    String? lotId,
    Map<String, dynamic>? provisionalLot,
    String? lotOverrideNote,
    String? syringeLot,
    String? diluent,
    int? vialCount,
    String? customObservation,
    List<String> dependencies = const [],
  }) async {
    final doseId = id ?? uuidV4();
    final operation = SyncOperation(
      operationId: doseId,
      commandType: SyncCommandType.registerAppliedDose,
      aggregateId: doseId,
      payload: CommandPayloads.registerAppliedDose(
        attentionId: attentionId,
        vaccineId: vaccineId,
        doseOptionId: doseOptionId,
        vaccineName: vaccineNameSnapshot,
        doseLabel: doseLabelSnapshot,
        pneumococcalTypeOptionId: pneumococcalTypeOptionId,
        lotNumber: lotNumber,
        applicationDate: applicationDate,
        selectedLaboratoryId: selectedLaboratoryId,
        selectedSyringeId: selectedSyringeId,
        selectedDropperId: selectedDropperId,
        selectedObservationId: selectedObservationId,
        lotId: lotId,
        provisionalLot: provisionalLot,
        lotOverrideNote: lotOverrideNote,
        syringeLot: syringeLot,
        diluent: diluent,
        vialCount: vialCount,
        customObservation: customObservation,
      ),
      summary: 'Vacuna aplicada - $vaccineNameSnapshot',
      dependencies: dependencies,
    );

    final existing = await _db.appliedDoseLocalById(doseId);
    if (existing != null) {
      if (!const DeepCollectionEquality().equals(
        jsonDecode(existing.details),
        operation.payload,
      )) {
        throw StateError(
          'El identificador de dosis ya se utilizó con otros datos.',
        );
      }
      return ClinicalWrite(entity: existing, operationId: doseId);
    }

    await _outbox.commitLocalWrite(
      writeLocal: () async {
        final attention = await _db.attentionLocalById(attentionId);
        if (attention == null ||
            !['DRAFT', 'IN_PROGRESS'].contains(attention.status)) {
          throw StateError('La atención no admite nuevas dosis.');
        }
        await _db.upsertAppliedDoseLocal(
          AppliedDosesLocalCompanion.insert(
            id: doseId,
            attentionId: attentionId,
            vaccineId: Value(vaccineId),
            status: 'REGISTERED',
            appliedAt: _epoch(applicationDate) ?? _epochNow(),
            lot: Value(lotNumber),
            details: Value(jsonEncode(operation.payload)),
            vaccineNameSnapshot: vaccineNameSnapshot,
            doseLabelSnapshot: Value(doseLabelSnapshot),
            syncState: SyncAggregateState.pendingSync.value,
            updatedAt: _epochNow(),
          ),
        );
      },
      operation: operation,
    );

    final entity = await _db.appliedDoseLocalById(doseId);
    return ClinicalWrite(entity: entity!, operationId: operation.operationId);
  }

  Future<ClinicalWrite<AttentionsLocalData>> completeAttention({
    required String attentionId,
    List<String> dependencies = const [],
  }) async {
    final operation = SyncOperation(
      operationId: uuidV4(),
      commandType: SyncCommandType.completeAttention,
      aggregateId: attentionId,
      payload: CommandPayloads.completeAttention,
      summary: 'Cierre de atencion',
      dependencies: dependencies,
    );

    await _outbox.commitLocalWrite(
      writeLocal: () async {
        final attention = await _db.attentionLocalById(attentionId);
        if (attention == null ||
            !['DRAFT', 'IN_PROGRESS'].contains(attention.status)) {
          throw StateError('La atención no se puede finalizar.');
        }
        final doses = await _db.appliedDosesLocalByAttention(attentionId);
        if (!doses.any((dose) => dose.status == 'REGISTERED')) {
          throw StateError('La atención requiere al menos una dosis vigente.');
        }
        await _db.updateAttentionSyncState(
          attentionId,
          SyncAggregateState.pendingSync.value,
          status: 'COMPLETED',
        );
      },
      operation: operation,
    );

    final entity = await _db.attentionLocalById(attentionId);
    return ClinicalWrite(entity: entity!, operationId: operation.operationId);
  }

  // ---------------------------------------------------------------------------
  // Fachada de dominio (lectura/escritura tipada para controladores offline).
  //
  // Los metodos anteriores devuelven filas Drift; estos devuelven entidades de
  // dominio listas para la UI. La institucion se resuelve del perfil local
  // (nunca del cliente), igual que en el backend.
  // ---------------------------------------------------------------------------

  Future<String> _institutionId() async {
    final profile = await _db.currentUserProfile();
    return profile?.institutionId ?? '';
  }

  /// Busca pacientes en el working set local. Con documento filtra exacto;
  /// sin documento devuelve los del scope institucional.
  Future<List<Patient>> findPatients({
    String? documentType,
    String? documentNumber,
  }) async {
    final institutionId = await _institutionId();
    if (institutionId.isEmpty) return const [];
    final rows = (documentType != null && documentNumber != null)
        ? await _db.searchPatientsLocal(
            institutionId: institutionId,
            documentType: documentType,
            documentNumber: documentNumber,
          )
        : await _db.patientsLocalByInstitution(institutionId);
    return rows.map(_toPatient).toList();
  }

  Future<Patient> createPatientLocal(NewPatientInput input) async {
    final existing = await findPatients(
      documentType: input.documentType,
      documentNumber: input.documentNumber,
    );
    if (existing.isNotEmpty) return existing.first;
    final write = await createPatient(
      institutionId: await _institutionId(),
      input: input,
    );
    return _toPatient(write.entity);
  }

  Future<Attention> createAttentionLocal({
    required String patientId,
    String? attentionDate,
    String? observations,
    double? latitude,
    double? longitude,
    String? summary,
    List<String> dependencies = const [],
  }) async {
    final profile = await _db.currentUserProfile();
    final write = await createAttention(
      institutionId: profile?.institutionId ?? await _institutionId(),
      patientId: patientId,
      vaccinatorId: profile?.id,
      attentionDate: attentionDate,
      observations: observations,
      latitude: latitude,
      longitude: longitude,
      summary: summary,
      dependencies: {
        ...dependencies,
        ...await _dependencies(patientId),
      }.toList(),
    );
    return _toAttention(write.entity);
  }

  Future<AppliedDose> registerDoseLocal({
    required String attentionId,
    required String vaccineId,
    required String doseOptionId,
    required String vaccineNameSnapshot,
    String? pneumococcalTypeOptionId,
    String? doseLabelSnapshot,
    String? lotNumber,
    String? applicationDate,
    String? selectedLaboratoryId,
    String? selectedSyringeId,
    String? selectedDropperId,
    String? selectedObservationId,
    String? id,
    String? lotId,
    Map<String, dynamic>? provisionalLot,
    String? lotOverrideNote,
    String? syringeLot,
    String? diluent,
    int? vialCount,
    String? customObservation,
    List<String> dependencies = const [],
  }) async {
    final write = await registerDose(
      attentionId: attentionId,
      vaccineId: vaccineId,
      doseOptionId: doseOptionId,
      vaccineNameSnapshot: vaccineNameSnapshot,
      pneumococcalTypeOptionId: pneumococcalTypeOptionId,
      doseLabelSnapshot: doseLabelSnapshot,
      lotNumber: lotNumber,
      applicationDate: applicationDate,
      selectedLaboratoryId: selectedLaboratoryId,
      selectedSyringeId: selectedSyringeId,
      selectedDropperId: selectedDropperId,
      selectedObservationId: selectedObservationId,
      id: id,
      lotId: lotId,
      provisionalLot: provisionalLot,
      lotOverrideNote: lotOverrideNote,
      syringeLot: syringeLot,
      diluent: diluent,
      vialCount: vialCount,
      customObservation: customObservation,
      dependencies: {
        ...dependencies,
        ...await _dependencies(attentionId),
      }.toList(),
    );
    return _toDose(write.entity);
  }

  Future<Attention> completeAttentionLocal({
    required String attentionId,
    List<String> dependencies = const [],
  }) async {
    final attention = await _db.attentionLocalById(attentionId);
    if (attention?.status == 'COMPLETED') {
      return attentionLocalWithDoses(attentionId);
    }
    final doseRows = await _db.appliedDosesLocalByAttention(attentionId);
    final parents = {...dependencies, ...await _dependencies(attentionId)};
    for (final dose in doseRows) {
      parents.addAll(await _dependencies(dose.id));
    }
    await completeAttention(
      attentionId: attentionId,
      dependencies: parents.toList(),
    );
    return attentionLocalWithDoses(attentionId);
  }

  Future<Attention> attentionLocalWithDoses(String attentionId) async {
    final attention = await _db.attentionLocalById(attentionId);
    if (attention == null) {
      throw StateError('Atencion local no encontrada: $attentionId');
    }
    final doseRows = await _db.appliedDosesLocalByAttention(attentionId);
    return _toAttention(attention, doseRows.map(_toDose).toList());
  }

  Future<Attention> updateAttentionLocal(
    String attentionId,
    Map<String, dynamic> details,
  ) async {
    final row = await _db.attentionLocalById(attentionId);
    if (row == null || !['DRAFT', 'IN_PROGRESS'].contains(row.status)) {
      throw StateError('La atención no es editable.');
    }
    final payload = {
      ...jsonDecode(row.details) as Map<String, dynamic>,
      ...details,
    };
    final operation = SyncOperation(
      operationId: uuidV4(),
      aggregateId: attentionId,
      commandType: SyncCommandType.updateAttention,
      payload: payload,
      dependencies: await _dependencies(attentionId),
      summary: 'Detalles de atención',
    );
    await _outbox.commitLocalWrite(
      operation: operation,
      writeLocal: () async {
        await (_db.update(
          _db.attentionsLocal,
        )..where((t) => t.id.equals(attentionId))).write(
          AttentionsLocalCompanion(
            details: Value(jsonEncode(payload)),
            observations: Value(payload['observations'] as String?),
            attentionDate: payload['attentionDate'] == null
                ? const Value.absent()
                : Value(_epoch(payload['attentionDate'] as String)),
            syncState: Value(SyncAggregateState.pendingSync.value),
          ),
        );
      },
    );
    return attentionLocalWithDoses(attentionId);
  }

  Patient _toPatient(PatientsLocalData row) => Patient(
    id: row.id,
    documentType: row.documentType,
    documentNumber: row.documentNumber,
    firstName: row.firstName,
    lastName: row.lastName,
    birthDate: row.birthDate,
    sex: row.sex ?? '',
    status: 'ACTIVE',
  );

  Attention _toAttention(
    AttentionsLocalData row, [
    List<AppliedDose> doses = const [],
  ]) => Attention(
    id: row.id,
    patientId: row.patientId,
    professionalId: row.vaccinatorId ?? '',
    status: row.status,
    version: row.version,
    doses: doses,
    attentionDate: _fromEpoch(row.attentionDate),
    observations: row.observations,
    latitude: row.latitude,
    longitude: row.longitude,
    completeScheme:
        (jsonDecode(row.details) as Map)['completeScheme'] as bool? ?? false,
    paiwebRegistered:
        (jsonDecode(row.details) as Map)['paiwebRegistered'] as bool? ?? false,
    paiwebNotRegisteredReason:
        (jsonDecode(row.details) as Map)['paiwebNotRegisteredReason']
            as String?,
  );

  AppliedDose _toDose(AppliedDosesLocalData row) => AppliedDose(
    id: row.id,
    attentionId: row.attentionId,
    vaccineId: row.vaccineId ?? '',
    vaccineNameSnapshot: row.vaccineNameSnapshot,
    vaccineCodeSnapshot: '',
    doseLabelSnapshot: row.doseLabelSnapshot ?? '',
    status: row.status,
    lotNumber: row.lot,
    applicationDate: _fromEpoch(row.appliedAt),
    catalogVersion: row.catalogVersion ?? 0,
  );

  static DateTime? _fromEpoch(int? epoch) => epoch == null
      ? null
      : DateTime.fromMillisecondsSinceEpoch(epoch * 1000, isUtc: true);

  PatientsLocalCompanion _patientCompanion(
    String institutionId,
    String patientId,
    NewPatientInput input,
  ) {
    final phone = _firstContact(input.contacts, 'PHONE');
    final email = _firstContact(input.contacts, 'EMAIL');
    final address = _firstAddress(input.addresses);
    return PatientsLocalCompanion.insert(
      id: patientId,
      institutionId: institutionId,
      documentType: input.documentType,
      documentNumber: input.documentNumber,
      firstName: input.firstName,
      lastName: input.lastName,
      birthDate: Value(DateTime.tryParse(input.birthDate)),
      sex: Value(input.sex),
      gender: Value(input.demographics?.gender),
      phone: Value(phone),
      email: Value(email),
      addressLine: Value(address?.street),
      addressDepartment: Value(address?.departmentId),
      addressMunicipality: Value(address?.municipalityId),
      syncState: SyncAggregateState.pendingSync.value,
      version: 0,
      updatedAt: _epochNow(),
    );
  }

  static String? _firstContact(List<NewPatientContact> contacts, String type) {
    for (final contact in contacts) {
      if (contact.type == type && contact.value.isNotEmpty) {
        return contact.value;
      }
    }
    return null;
  }

  static NewPatientAddress? _firstAddress(List<NewPatientAddress> addresses) {
    for (final address in addresses) {
      if (!address.isEmpty) return address;
    }
    return null;
  }

  static int _epochNow() =>
      DateTime.now().toUtc().millisecondsSinceEpoch ~/ 1000;

  static int? _epoch(String? value) {
    if (value == null || value.isEmpty) return null;
    final parsed = DateTime.tryParse(value);
    return parsed == null
        ? null
        : parsed.toUtc().millisecondsSinceEpoch ~/ 1000;
  }
}
