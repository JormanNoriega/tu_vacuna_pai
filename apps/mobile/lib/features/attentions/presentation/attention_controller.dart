import '../../../core/auth/offline_access.dart';
import '../../../core/auth/offline_policy.dart';
import '../../../core/network/api_exception.dart';
import '../../../core/presentation/async_controller.dart';
import '../../../core/synchronization/clinical_offline_repository.dart';
import '../../../core/utils/uuid.dart';
import '../../inventory/data/clinical_lot_repository.dart';
import '../../catalogs/domain/entities/catalog_entities.dart';
import '../../catalogs/domain/entities/effective_catalog.dart';
import '../../catalogs/domain/entities/geo.dart';
import '../../catalogs/domain/use_cases/catalog_use_cases.dart';
import '../../patients/domain/entities/new_patient.dart';
import '../../patients/domain/entities/patient.dart';
import '../../patients/domain/use_cases/create_patient.dart';
import '../../patients/domain/use_cases/search_patient.dart';
import '../data/campaign_repository.dart';
import '../domain/entities/attention.dart';
import '../domain/entities/attention_registration.dart';
import '../domain/use_cases/attentions_use_cases.dart';

/// Orquesta el flujo clinico del vacunador: busqueda/creacion de paciente,
/// seleccion de vacuna del catalogo efectivo, registro de dosis y cierre de la
/// atencion.
///
/// Las confirmaciones escriben atención completa + dosis + outbox en una sola
/// transacción local, también con conexión. El formulario se recupera por
/// separado; el protocolo incremental solo se conserva para registros antiguos.
class AttentionController extends AsyncController {
  AttentionController({
    required super.sessionManager,
    required this.searchPatient,
    required this.createPatient,
    required this.listEffectiveCatalog,
    required this.listCountries,
    required this.listDepartments,
    required this.listMunicipalities,
    required this.listReferenceCatalogs,
    required this.listInsurers,
    required this.createAttention,
    required this.updateAttention,
    required this.registerDose,
    required this.completeAttention,
    required this.cancelAttention,
    required this.cancelDose,
    this.listPatientAttentions,
    this.offlineRepository,
    this.lotRepository,
    this.campaignRepository,
    this.registerAttention,
  });

  final SearchPatient searchPatient;
  final CreatePatient createPatient;
  final ListEffectiveCatalog listEffectiveCatalog;
  final ListCountries listCountries;
  final ListDepartments listDepartments;
  final ListMunicipalities listMunicipalities;
  final ListReferenceCatalogs listReferenceCatalogs;
  final ListInsurers listInsurers;
  final CreateAttention createAttention;
  final UpdateAttention updateAttention;
  final RegisterDose registerDose;
  final CompleteAttention completeAttention;
  final CancelAttention cancelAttention;
  final CancelDose cancelDose;
  final ListPatientAttentions? listPatientAttentions;

  /// Repositorio local-first de la cadena clinica. Null en tests/demos, donde
  /// el flujo opera solo online.
  final ClinicalOfflineRepository? offlineRepository;
  final ClinicalLotRepository? lotRepository;

  /// Jornadas del vacunador. Null en tests/demos: la atención va sin jornada.
  final CampaignRepository? campaignRepository;
  final RegisterAttention? registerAttention;
  String _registrationId = uuidV4();

  /// Guarda la confirmación completa. La falta de red solo afecta al outbox.
  Future<bool> submitRegistration({
    required OfflineAccess offline,
    required Map<String, dynamic> details,
    required List<RegistrationDose> doses,
  }) async {
    var saved = false;
    await execute((token) async {
      _authorize(offline, OperationPermission.createAttention);
      _authorize(offline, OperationPermission.registerDose);
      _authorize(offline, OperationPermission.completeAttention);
      if (_patient == null) throw StateError('Selecciona un paciente.');
      final attentionDetails = {...details, 'patientId': _patient!.id};
      if (offlineRepository != null) {
        _attention = await offlineRepository!.registerAttentionLocal(
          attentionId: _registrationId,
          details: attentionDetails,
          doses: doses,
        );
      } else {
        final register = registerAttention;
        if (register == null) {
          throw StateError('No se configuró el registro de atención.');
        }
        _attention = await register(token, _registrationId, {
          'attention': attentionDetails,
          'doses': doses.map((dose) => dose.toJson()).toList(),
        }, offline: offline);
      }
      saved = true;
    });
    return saved;
  }

  Future<void> discardDraft() async {
    if (_attention != null && _attention!.status != 'COMPLETED') {
      throw StateError(
        'Este registro antiguo contiene datos guardados. Finalízalo antes de descartarlo.',
      );
    }
    await offlineRepository?.saveDraft({});
    resetFlow();
  }

  Future<void> saveDraft(Map<String, dynamic> draft) async {
    await offlineRepository?.saveDraft({
      ...draft,
      'patientId': _patient?.id,
      'attentionId': _attention?.id,
      'registrationId': _registrationId,
    });
  }

  Future<Map<String, dynamic>?> restoreDraft() async {
    final repository = offlineRepository;
    if (repository == null) return null;
    final draft = await repository.loadDraft();
    if (draft == null || draft.isEmpty) return null;
    _registrationId = draft['registrationId'] as String? ?? uuidV4();
    final attentionId = draft['attentionId'] as String?;
    if (attentionId != null) {
      _attention = await repository.attentionLocalWithDoses(attentionId);
      if (_attention!.status == 'COMPLETED') {
        _attention = null;
        await repository.saveDraft({});
        return null;
      }
    }
    final patientId = draft['patientId'] as String?;
    if (patientId != null) _patient = await repository.patientById(patientId);
    notifyListeners();
    return draft;
  }

  Future<List<ClinicalLot>> localLots(String vaccineId) async =>
      await lotRepository?.forVaccine(vaccineId) ?? [];

  Future<ClinicalLot> declareLot({
    required String vaccineId,
    required String lotNumber,
    required String manufacturer,
    required String expiresOn,
    required OfflineAccess offline,
  }) async {
    _authorize(offline, OperationPermission.registerDose);
    return lotRepository!.declare(
      vaccineId: vaccineId,
      lotNumber: lotNumber,
      manufacturer: manufacturer,
      expiresOn: expiresOn,
    );
  }

  bool _isOffline(OfflineAccess offline) => offlineRepository != null;

  void _authorize(OfflineAccess access, OperationPermission operation) {
    const OfflinePolicy().ensureWritable(
      status: access.status,
      permissions: access.permissions,
      operation: operation,
    );
  }

  List<EffectiveVaccine> _effectiveVaccines = const [];
  List<Patient> _searchResults = const [];
  List<GeoCountry> _countries = const [];
  List<GeoDepartment> _departments = const [];
  List<GeoMunicipality> _municipalities = const [];
  Map<String, List<ReferenceOption>> _referenceCatalogs = const {};
  List<HealthInsurer> _insurers = const [];
  Patient? _patient;
  Attention? _attention;
  bool _effectiveCatalogLoaded = false;
  List<AppliedDose> _previousAppliedDoses = const [];

  List<EffectiveVaccine> get effectiveVaccines =>
      List.unmodifiable(_effectiveVaccines);
  List<Patient> get searchResults => List.unmodifiable(_searchResults);
  List<GeoCountry> get countries => List.unmodifiable(_countries);
  List<GeoDepartment> get departments => List.unmodifiable(_departments);
  List<GeoMunicipality> get municipalities =>
      List.unmodifiable(_municipalities);
  List<AppliedDose> get previousAppliedDoses =>
      List.unmodifiable(_previousAppliedDoses);

  /// Opciones de un catalogo de referencia por codigo (`document_type`,
  /// `sex`, `gender`, `affiliation_regime`, `insurer`, ...).
  List<ReferenceOption> referenceOptions(String code) =>
      _referenceCatalogs[code] ?? const [];

  /// Aseguradoras (EPS) activas del catalogo global.
  List<HealthInsurer> get insurers => List.unmodifiable(_insurers);

  /// Aseguradoras que aplican al regimen dado. Regimenes distintos de
  /// contributivo/subsidiado no tienen EPS en el catalogo.
  List<HealthInsurer> insurersForRegime(String? regime) => switch (regime) {
    'CONTRIBUTIVO' => insurers.where((i) => i.servesContributive).toList(),
    'SUBSIDIADO' => insurers.where((i) => i.servesSubsidized).toList(),
    _ => const [],
  };

  Patient? get patient => _patient;
  Attention? get attention => _attention;
  List<AppliedDose> get doses => _attention?.doses ?? const [];

  /// True cuando el catalogo efectivo ya se intento cargar en esta sesion
  /// (aunque haya venido vacio). Permite distinguir "cargando" de "sin
  /// vacunas habilitadas".
  bool get effectiveCatalogLoaded => _effectiveCatalogLoaded;

  /// Carga el catalogo efectivo de la institucion (una sola vez por sesion).
  Future<void> loadEffectiveCatalog() async {
    if (_effectiveCatalogLoaded) return;
    await execute((token) async {
      try {
        _effectiveVaccines = await listEffectiveCatalog(token);
      } finally {
        _effectiveCatalogLoaded = true;
      }
    });
  }

  /// Carga los departamentos (una sola vez).
  Future<void> loadDepartments() async {
    if (_departments.isNotEmpty) return;
    await execute((token) async {
      _departments = await listDepartments(token);
    });
  }

  /// Carga los paises del catalogo geografico (una sola vez).
  Future<void> loadCountries() async {
    if (_countries.isNotEmpty) return;
    await execute((token) async {
      _countries = await listCountries(token);
    });
  }

  /// Carga los catalogos de referencia del wizard (una sola vez).
  Future<void> loadReferenceCatalogs() async {
    if (_referenceCatalogs.isNotEmpty) return;
    await execute((token) async {
      final catalogs = await listReferenceCatalogs(token);
      _referenceCatalogs = {
        for (final catalog in catalogs) catalog.code: catalog.options,
      };
    });
  }

  /// Carga las aseguradoras (EPS) activas (una sola vez).
  Future<void> loadInsurers() async {
    if (_insurers.isNotEmpty) return;
    await execute((token) async {
      _insurers = await listInsurers(token);
    });
  }

  /// Carga los municipios del departamento indicado de forma instantánea sin bloquear la UI con spinner global.
  Future<void> loadMunicipalities(String departmentId) async {
    try {
      final session = await sessionManager.loadSession();
      final token = session?.accessToken;
      if (token != null) {
        _municipalities = await listMunicipalities(token, departmentId);
        notifyListeners();
      }
    } catch (_) {}
  }

  /// Busca pacientes por documento. Deja el resultado en [searchResults].
  /// Offline consulta el working set local; online consulta la API.
  Future<void> findPatients({
    required OfflineAccess offline,
    required String documentType,
    required String documentNumber,
  }) => execute((token) async {
    _searchResults = _isOffline(offline)
        ? await offlineRepository!.findPatients(
            documentType: documentType,
            documentNumber: documentNumber,
          )
        : await searchPatient(
            token,
            documentType: documentType,
            documentNumber: documentNumber,
          );
  });

  void selectPatient(Patient patient) {
    _patient = patient;
    _attention = null;
    notifyListeners();
    loadPatientPreviousDoses(patient.id);
  }

  /// Carga el histórico de dosis previamente aplicadas al paciente.
  Future<void> loadPatientPreviousDoses(String patientId) async {
    _previousAppliedDoses = const [];
    if (listPatientAttentions == null) return;
    try {
      await execute((token) async {
        final repository = offlineRepository;
        final attentions = repository == null
            ? await listPatientAttentions!(token, patientId)
            : await Future.wait(
                (await repository.database.attentionsLocalByPatient(patientId))
                    .map((row) => repository.attentionLocalWithDoses(row.id)),
              );
        final doses = <AppliedDose>[];
        for (final att in attentions) {
          for (final d in att.doses) {
            if (!d.isCancelled) {
              doses.add(d);
            }
          }
        }
        _previousAppliedDoses = doses;
        notifyListeners();
      });
    } catch (_) {
      // No interrumpir si hay error de red o modo offline
    }
  }

  /// Verifica si una dosis específica ya fue aplicada al paciente previamente.
  bool isDosePreviouslyApplied(String vaccineId, EffectiveOption doseOption) {
    return _previousAppliedDoses.any((applied) {
      final matchVaccine = applied.vaccineId == vaccineId;
      if (!matchVaccine) return false;
      final matchLabel =
          applied.doseLabelSnapshot.trim().toLowerCase() ==
          doseOption.displayName.trim().toLowerCase();
      final matchValue =
          applied.doseValueSnapshot != null &&
          applied.doseValueSnapshot!.trim().toLowerCase() ==
              doseOption.value.trim().toLowerCase();
      return matchLabel || matchValue;
    });
  }

  /// Crea un paciente (wizard) y lo selecciona para la atencion.
  Future<Patient?> registerPatient({
    required OfflineAccess offline,
    required NewPatientInput input,
  }) async {
    Patient? created;
    await execute((token) async {
      _authorize(offline, OperationPermission.createPatient);
      if (_isOffline(offline)) {
        created = await offlineRepository!.createPatientLocal(input);
      } else {
        try {
          created = await createPatient(
            token,
            offline: offline,
            input: input,
            operationId: uuidV4(),
          );
        } on ApiException catch (e) {
          if (e.statusCode == 409 || e.message.contains('Ya existe')) {
            final results = await searchPatient(
              token,
              documentType: input.documentType,
              documentNumber: input.documentNumber,
            );
            if (results.isNotEmpty) {
              created = results.first;
            } else {
              rethrow;
            }
          } else if (offlineRepository != null) {
            created = await offlineRepository!.createPatientLocal(input);
          } else {
            rethrow;
          }
        } catch (_) {
          if (offlineRepository != null) {
            created = await offlineRepository!.createPatientLocal(input);
          } else {
            rethrow;
          }
        }
      }
      _patient = created;
      if (created != null) {
        _searchResults = [created!];
      }
    });
    return created;
  }

  /// Asegura que exista una atencion en curso para el paciente seleccionado.
  Future<Attention?> ensureAttentionStarted({
    required OfflineAccess offline,
    String? observations,
    String? attentionDate,
    double? latitude,
    double? longitude,
  }) async {
    final patient = _patient;
    if (patient == null) {
      setError('Selecciona un paciente antes de iniciar la atencion.');
      return null;
    }

    if (_attention != null) return _attention;

    await execute((token) async {
      _authorize(offline, OperationPermission.createAttention);
      if (_isOffline(offline)) {
        final repository = offlineRepository!;
        _attention = await repository.createAttentionLocal(
          patientId: patient.id,
          observations: observations,
          attentionDate: attentionDate,
          latitude: latitude,
          longitude: longitude,
          summary: 'Atencion - ${patient.fullName}',
        );
      } else {
        try {
          _attention = await createAttention(
            token,
            offline: offline,
            patientId: patient.id,
            observations: observations,
            attentionDate: attentionDate,
            latitude: latitude,
            longitude: longitude,
            operationId: uuidV4(),
          );
        } catch (_) {
          if (offlineRepository != null) {
            _attention = await offlineRepository!.createAttentionLocal(
              patientId: patient.id,
              observations: observations,
              attentionDate: attentionDate,
              latitude: latitude,
              longitude: longitude,
              summary: 'Atencion - ${patient.fullName}',
            );
          } else {
            rethrow;
          }
        }
      }
    });
    return _attention;
  }

  /// Registra una dosis. La atencion se crea de forma perezosa en la primera
  /// dosis (con las observaciones del encuentro); las dosis siguientes se
  /// registran sobre la misma atencion. Online-first.
  Future<bool> addDose({
    required OfflineAccess offline,
    required String vaccineId,
    required String doseOptionId,
    String? vaccineName,
    String? doseLabel,
    String? observations,
    String? attentionDate,
    double? latitude,
    double? longitude,
    String? pneumococcalTypeOptionId,
    String? lotNumber,
    String? applicationDate,
    String? selectedLaboratoryId,
    String? selectedSyringeId,
    String? selectedDropperId,
    String? selectedObservationId,
    String? syringeLot,
    String? diluent,
    int? vialCount,
    String? customObservation,
    String? doseId,
    String? lotId,
    Map<String, dynamic>? provisionalLot,
    String? lotOverrideNote,
  }) async {
    final patient = _patient;
    if (patient == null) {
      setError('Selecciona un paciente antes de registrar la dosis.');
      return false;
    }

    if (_isOffline(offline)) {
      final repository = offlineRepository!;
      var success = false;
      await execute((token) async {
        _authorize(offline, OperationPermission.registerDose);
        var attention = _attention;
        if (attention == null) {
          attention = await repository.createAttentionLocal(
            patientId: patient.id,
            observations: observations,
            attentionDate: attentionDate,
            latitude: latitude,
            longitude: longitude,
            summary: 'Atencion - ${patient.fullName}',
          );
          _attention = attention;
        }
        final vaccine = _vaccineById(vaccineId);
        final doseOption = vaccine == null
            ? null
            : _doseOptionById(vaccine, doseOptionId);
        final resolvedVaccineName =
            (vaccineName != null && vaccineName.isNotEmpty)
            ? vaccineName
            : (vaccine?.name ?? 'Vacunación');
        final resolvedDoseLabel = (doseLabel != null && doseLabel.isNotEmpty)
            ? doseLabel
            : doseOption?.displayName;

        await repository.registerDoseLocal(
          attentionId: attention.id,
          vaccineId: vaccineId,
          doseOptionId: doseOptionId,
          vaccineNameSnapshot: resolvedVaccineName,
          doseLabelSnapshot: resolvedDoseLabel,
          pneumococcalTypeOptionId: pneumococcalTypeOptionId,
          lotNumber: lotNumber,
          applicationDate: applicationDate,
          selectedLaboratoryId: selectedLaboratoryId,
          selectedSyringeId: selectedSyringeId,
          selectedDropperId: selectedDropperId,
          selectedObservationId: selectedObservationId,
          id: doseId,
          lotId: lotId,
          provisionalLot: provisionalLot,
          lotOverrideNote: lotOverrideNote,
          syringeLot: syringeLot,
          diluent: diluent,
          vialCount: vialCount,
          customObservation: customObservation,
        );
        _attention = await repository.attentionLocalWithDoses(attention.id);
        success = true;
      });
      return success;
    }

    var success = false;
    await execute((token) async {
      try {
        _attention ??= await createAttention(
          token,
          offline: offline,
          patientId: patient.id,
          observations: observations,
          attentionDate: attentionDate,
          latitude: latitude,
          longitude: longitude,
          operationId: uuidV4(),
        );
        final attention = _attention!;
        final dose = await registerDose(
          token,
          attention.id,
          offline: offline,
          vaccineId: vaccineId,
          doseOptionId: doseOptionId,
          pneumococcalTypeOptionId: pneumococcalTypeOptionId,
          lotNumber: lotNumber,
          applicationDate: applicationDate,
          selectedLaboratoryId: selectedLaboratoryId,
          selectedSyringeId: selectedSyringeId,
          selectedDropperId: selectedDropperId,
          selectedObservationId: selectedObservationId,
          syringeLot: syringeLot,
          diluent: diluent,
          vialCount: vialCount,
          customObservation: customObservation,
          operationId: uuidV4(),
        );
        _attention = _withDose(attention, dose);
        success = true;
      } catch (e) {
        if (offlineRepository != null) {
          final repository = offlineRepository!;
          var attention = _attention;
          if (attention == null) {
            attention = await repository.createAttentionLocal(
              patientId: patient.id,
              observations: observations,
              attentionDate: attentionDate,
              latitude: latitude,
              longitude: longitude,
              summary: 'Atencion - ${patient.fullName}',
            );
            _attention = attention;
          }
          final vaccine = _vaccineById(vaccineId);
          final doseOption = vaccine == null
              ? null
              : _doseOptionById(vaccine, doseOptionId);
          final resolvedVaccineName =
              (vaccineName != null && vaccineName.isNotEmpty)
              ? vaccineName
              : (vaccine?.name ?? 'Vacunación');
          final resolvedDoseLabel = (doseLabel != null && doseLabel.isNotEmpty)
              ? doseLabel
              : doseOption?.displayName;

          final dose = await repository.registerDoseLocal(
            attentionId: attention.id,
            vaccineId: vaccineId,
            doseOptionId: doseOptionId,
            vaccineNameSnapshot: resolvedVaccineName,
            doseLabelSnapshot: resolvedDoseLabel,
            pneumococcalTypeOptionId: pneumococcalTypeOptionId,
            lotNumber: lotNumber,
            applicationDate: applicationDate,
            selectedLaboratoryId: selectedLaboratoryId,
            selectedSyringeId: selectedSyringeId,
            selectedDropperId: selectedDropperId,
            selectedObservationId: selectedObservationId,
          );
          _attention = _withDose(attention, dose);
          success = true;
        } else {
          rethrow;
        }
      }
    });
    return success;
  }

  /// Actualiza los detalles del encuentro en curso (fecha de atencion, esquema
  /// completo y datos de ingreso al aplicativo PAIWEB).
  Future<Attention?> updateAttentionDetails({
    required OfflineAccess offline,
    String? attentionDate,
    bool? completeScheme,
    bool? paiwebRegistered,
    String? paiwebNotRegisteredReason,
    String? observations,
  }) async {
    final attention = _attention;
    if (attention == null) return null;

    if (_isOffline(offline)) {
      Attention? updated;
      await execute((_) async {
        _authorize(offline, OperationPermission.createAttention);
        updated = await offlineRepository!.updateAttentionLocal(attention.id, {
          'attentionDate': ?attentionDate,
          'completeScheme': ?completeScheme,
          'paiwebRegistered': ?paiwebRegistered,
          'paiwebNotRegisteredReason': paiwebNotRegisteredReason,
          'observations': observations,
        });
        _attention = updated;
      });
      return updated;
    }

    Attention? updated;
    await execute((token) async {
      try {
        updated = await updateAttention(
          token,
          attention.id,
          offline: offline,
          version: attention.version,
          attentionDate: attentionDate,
          completeScheme: completeScheme,
          paiwebRegistered: paiwebRegistered,
          paiwebNotRegisteredReason: paiwebNotRegisteredReason,
          observations: observations,
        );
        _attention = updated;
      } catch (_) {
        updated = _attention;
      }
    });
    return updated ?? _attention;
  }

  EffectiveVaccine? _vaccineById(String vaccineId) {
    for (final vaccine in _effectiveVaccines) {
      if (vaccine.vaccineId == vaccineId) return vaccine;
    }
    return null;
  }

  EffectiveOption? _doseOptionById(EffectiveVaccine vaccine, String doseId) {
    for (final option in vaccine.doses) {
      if (option.id == doseId) return option;
    }
    return null;
  }

  Attention _withDose(Attention attention, AppliedDose dose) => Attention(
    id: attention.id,
    patientId: attention.patientId,
    professionalId: attention.professionalId,
    status: attention.status,
    version: attention.version,
    doses: [...attention.doses, dose],
    attentionDate: attention.attentionDate,
    consecutive: attention.consecutive,
    observations: attention.observations,
  );

  /// Cierra la atencion (COMPLETED).
  Future<bool> finishAttention({required OfflineAccess offline}) async {
    final attention = _attention;
    if (attention == null) return false;
    var success = false;
    await execute((token) async {
      _authorize(offline, OperationPermission.completeAttention);
      if (_isOffline(offline)) {
        _attention = await offlineRepository!.completeAttentionLocal(
          attentionId: attention.id,
        );
        success = true;
      } else {
        try {
          _attention = await completeAttention(
            token,
            attention.id,
            offline: offline,
          );
          success = true;
        } catch (_) {
          if (offlineRepository != null) {
            _attention = await offlineRepository!.completeAttentionLocal(
              attentionId: attention.id,
            );
            success = true;
          } else {
            rethrow;
          }
        }
      }
    });
    return success;
  }

  /// Anula la atencion en curso con motivo.
  Future<bool> cancelAttentionFlow({
    required OfflineAccess offline,
    required String reason,
  }) async {
    final attention = _attention;
    if (attention == null) return false;
    var success = false;
    await execute((token) async {
      _attention = await cancelAttention(
        token,
        attention.id,
        offline: offline,
        reason: reason,
      );
      success = true;
    });
    return success;
  }

  /// Anula una dosis registrada en la atencion en curso.
  Future<bool> cancelDoseFlow({
    required OfflineAccess offline,
    required String doseId,
    required String reason,
  }) async {
    final attention = _attention;
    if (attention == null) return false;
    var success = false;
    await execute((token) async {
      final cancelled = await cancelDose(
        token,
        attention.id,
        doseId,
        offline: offline,
        reason: reason,
      );
      _attention = Attention(
        id: attention.id,
        patientId: attention.patientId,
        professionalId: attention.professionalId,
        status: attention.status,
        version: attention.version,
        doses: [
          for (final dose in attention.doses)
            dose.id == doseId ? cancelled : dose,
        ],
        attentionDate: attention.attentionDate,
        consecutive: attention.consecutive,
        observations: attention.observations,
      );
      success = true;
    });
    return success;
  }

  /// Limpia solo el resultado de la busqueda de paciente (deja intactos el
  /// paciente seleccionado y la atencion en curso). Se usa al entrar a la vista
  /// o al volver del alta rapida para no arrastrar busquedas anteriores.
  void clearSearch() {
    if (_searchResults.isEmpty) return;
    _searchResults = const [];
    notifyListeners();
  }

  /// Reinicia el flujo de nueva atencion (no borra el catalogo efectivo).
  void resetFlow() {
    _registrationId = uuidV4();
    _patient = null;
    _attention = null;
    _searchResults = const [];
    clearError();
    notifyListeners();
  }

  /// Limpia todo el estado de la sesion (al cerrar sesion o cambiar de
  /// usuario): paciente, atencion, catalogo efectivo y geografia.
  void clearSession() {
    _patient = null;
    _attention = null;
    _searchResults = const [];
    _effectiveVaccines = const [];
    _effectiveCatalogLoaded = false;
    _countries = const [];
    _departments = const [];
    _municipalities = const [];
    _referenceCatalogs = const {};
    _insurers = const [];
    _previousAppliedDoses = const [];
    clearError();
    notifyListeners();
  }

  @override
  String mapApiError(ApiException e) => e.statusCode == 409
      ? (e.message.isEmpty
            ? 'Operacion no valida en el estado actual.'
            : e.message)
      : e.message;
}
