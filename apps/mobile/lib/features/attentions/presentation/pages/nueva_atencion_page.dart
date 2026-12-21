import 'dart:async';

import 'package:flutter/material.dart';

import '../../../../app/theme/app_theme.dart';
import '../../../../core/auth/offline_access.dart';
import '../../../../core/device/location_service.dart';
import '../../../../core/presentation/widgets/app_snackbar.dart';
import '../../../auth/domain/entities/auth_user.dart';
import '../../../auth/domain/entities/session_restore_result.dart';
import '../../../catalogs/domain/entities/catalog_entities.dart';
import '../../../patients/domain/entities/new_patient.dart';
import '../../../patients/domain/entities/patient.dart';
import '../../data/campaign_repository.dart';
import '../attention_controller.dart';
import '../widgets/campaign_choice_card.dart';
import '../widgets/steps/form_helpers.dart';
import '../widgets/steps/staged_dose_data.dart';
import '../widgets/steps/step1_basic_data_step.dart';
import '../widgets/steps/step2_additional_data_step.dart';
import '../widgets/steps/step3_vaccines_step.dart';
import '../widgets/steps/step4_review_step.dart';

/// Flujo de Atención de Vacunación en 4 Pasos:
/// Paso 1: Datos Básicos del Paciente y fecha de atención.
/// Paso 2: Datos Adicionales (Demográficos, Residencia, EPS, Antecedentes, etc.).
/// Paso 3: Selección de Vacunas y Registro de Dosis.
/// Paso 4: Revisión, Cierre PAIWEB y Confirmación.
class NuevaAtencionPage extends StatefulWidget {
  const NuevaAtencionPage({
    required this.user,
    required this.controller,
    required this.offline,
    this.hasReceivedLot,
    this.onFinished,
    this.onSubmittingChanged,
    super.key,
  });

  final AuthUser user;
  final AttentionController controller;
  final OfflineAccess offline;
  final Future<bool> Function(String vaccineId)? hasReceivedLot;
  final VoidCallback? onFinished;
  final ValueChanged<bool>? onSubmittingChanged;

  @override
  State<NuevaAtencionPage> createState() => _NuevaAtencionPageState();
}

class _NuevaAtencionPageState extends State<NuevaAtencionPage> {
  Future<bool> Function(String vaccineId)? get _onlineReceiptCheck =>
      widget.offline.status == SessionStatus.signedIn
      ? widget.hasReceivedLot
      : null;

  Future<bool> _validateReceivedLots() async {
    final doses = _stagedDoses.values.where((dose) => dose.isCompleted);
    for (final dose in doses) {
      if (dose.lot == null) {
        AppSnackbar.warning(
          context,
          '${dose.vaccineName}: selecciona un lote local o registra uno provisional.',
        );
        return false;
      }
    }
    return true;
  }

  final PageController _pageController = PageController();
  int _currentStep = 0;
  static const int _totalSteps = 4;

  final _step1FormKey = GlobalKey<FormState>();
  final _step2FormKey = GlobalKey<FormState>();

  // Ubicación GPS
  final _locationService = const LocationService();
  double? _latitude;
  double? _longitude;

  // Jornada: lista descargada y elección recordada por usuario.
  List<VaccinatorCampaign> _campaigns = const [];
  CampaignChoice? _rememberedChoice;

  List<VaccinatorCampaign> get _availableCampaigns =>
      _campaigns.where((c) => c.admits(_attentionDate)).toList();

  CampaignChoice? get _campaignChoice => CampaignRepository.resolve(
    _campaigns,
    _rememberedChoice,
    _attentionDate,
  );

  /// Un registro parcial de una versión anterior no admite jornada.
  bool get _asksCampaign =>
      widget.controller.attention == null &&
      (_availableCampaigns.isNotEmpty || _campaignChoice == null);

  Future<void> _loadCampaigns() async {
    final repository = widget.controller.campaignRepository;
    if (repository == null) return;
    try {
      final campaigns = await repository.list();
      final choice = await repository.choice();
      if (!mounted) return;
      setState(() {
        _campaigns = campaigns;
        _rememberedChoice = choice;
      });
    } catch (_) {
      // Sin perfil o copia local la atención se registra sin jornada.
    }
  }

  Future<void> _chooseCampaign() async {
    final repository = widget.controller.campaignRepository;
    if (repository == null || _submitting) return;
    final choice = await showCampaignChoice(
      context,
      campaigns: _availableCampaigns,
      current: _campaignChoice,
    );
    if (choice == null) return;
    await repository.remember(choice);
    if (mounted) setState(() => _rememberedChoice = choice);
  }

  /// Verdadero si ya se sabe a qué jornada va; si no, avisa y abre la elección.
  Future<bool> _ensureCampaignChosen() async {
    if (!_asksCampaign || _campaignChoice != null) return true;
    AppSnackbar.warning(
      context,
      _rememberedChoice?.campaignId == null
          ? 'Indica si esta atención es de una jornada.'
          : 'La jornada elegida no está disponible para esta fecha. Elige de nuevo.',
    );
    await _chooseCampaign();
    return mounted && _campaignChoice != null;
  }

  // Estado Paso 1
  late DateTime _attentionDate;
  String _documentType = 'CC';
  final _documentNumber = TextEditingController();
  final _firstName = TextEditingController();
  final _secondName = TextEditingController();
  final _lastName = TextEditingController();
  final _secondLastName = TextEditingController();
  DateTime? _birthDate;
  bool _completeScheme = false;
  bool _isExistingPatient = false;

  // Estado Paso 2
  String? _sex;
  String? _gender;
  String? _sexualOrientation;
  String? _ethnicity;
  final _educationLevel = TextEditingController();
  String? _birthCountryId;
  final _birthPlace = TextEditingController();
  String _migrationStatus = 'REGULAR';
  String? _vaccinationCardType;
  final _gestationalAge = TextEditingController();
  String? _affiliationRegime;
  HealthInsurer? _selectedInsurer;
  String? _departmentId;
  String? _municipalityId;
  final _street = TextEditingController();
  final _locality = TextEditingController();
  String? _area;
  final _landline = TextEditingController();
  final _cellphone = TextEditingController();
  final _email = TextEditingController();
  bool _authorizeCalls = false;
  bool _authorizeEmail = false;
  bool _displaced = false;
  bool _disabled = false;
  bool _deceased = false;
  bool _armedConflictVictim = false;
  bool _currentlyStudying = false;
  bool _hasContraindication = false;
  final _contraindicationDetails = TextEditingController();
  bool _hasPreviousReaction = false;
  final _reactionDetails = TextEditingController();
  String? _userCondition;
  final _lastMenstrualDate = TextEditingController();
  final _previousPregnancies = TextEditingController();
  final _birthPlaceDelivery = TextEditingController();
  String _guardianRelationship = 'CAREGIVER';
  String _guardianDocumentType = 'CC';
  final _guardianDocument = TextEditingController();
  final _guardianFirstName = TextEditingController();
  final _guardianLastName = TextEditingController();
  final _guardianCellphone = TextEditingController();

  // Estado Paso 3: Dosis configuradas en borrador
  final Map<String, StagedDose> _stagedDoses = {};

  // Estado Paso 4
  bool _paiwebRegistered = true;
  final _paiwebReason = TextEditingController();
  final _observations = TextEditingController();
  bool _submitting = false;
  bool _restoringDraft = true;
  Timer? _draftTimer;
  Future<void> _draftWrite = Future.value();

  Map<String, TextEditingController> get _draftFields => {
    'documentNumber': _documentNumber,
    'firstName': _firstName,
    'secondName': _secondName,
    'lastName': _lastName,
    'secondLastName': _secondLastName,
    'educationLevel': _educationLevel,
    'birthPlace': _birthPlace,
    'gestationalAge': _gestationalAge,
    'street': _street,
    'locality': _locality,
    'landline': _landline,
    'cellphone': _cellphone,
    'email': _email,
    'contraindicationDetails': _contraindicationDetails,
    'reactionDetails': _reactionDetails,
    'lastMenstrualDate': _lastMenstrualDate,
    'previousPregnancies': _previousPregnancies,
    'birthPlaceDelivery': _birthPlaceDelivery,
    'guardianDocument': _guardianDocument,
    'guardianFirstName': _guardianFirstName,
    'guardianLastName': _guardianLastName,
    'guardianCellphone': _guardianCellphone,
    'paiwebReason': _paiwebReason,
    'observations': _observations,
  };

  Map<String, dynamic> _draftSnapshot() => {
    'fields': _draftFields.map((key, value) => MapEntry(key, value.text)),
    'step': _currentStep,
    'attentionDate': _attentionDate.toIso8601String(),
    'birthDate': _birthDate?.toIso8601String(),
    'documentType': _documentType,
    'completeScheme': _completeScheme,
    'isExistingPatient': _isExistingPatient,
    'sex': _sex,
    'gender': _gender,
    'sexualOrientation': _sexualOrientation,
    'ethnicity': _ethnicity,
    'birthCountryId': _birthCountryId,
    'migrationStatus': _migrationStatus,
    'vaccinationCardType': _vaccinationCardType,
    'affiliationRegime': _affiliationRegime,
    'departmentId': _departmentId,
    'municipalityId': _municipalityId,
    'area': _area,
    'authorizeCalls': _authorizeCalls,
    'authorizeEmail': _authorizeEmail,
    'displaced': _displaced,
    'disabled': _disabled,
    'deceased': _deceased,
    'armedConflictVictim': _armedConflictVictim,
    'currentlyStudying': _currentlyStudying,
    'hasContraindication': _hasContraindication,
    'hasPreviousReaction': _hasPreviousReaction,
    'userCondition': _userCondition,
    'guardianRelationship': _guardianRelationship,
    'guardianDocumentType': _guardianDocumentType,
    'paiwebRegistered': _paiwebRegistered,
    'latitude': _latitude,
    'longitude': _longitude,
    'insurer': _selectedInsurer == null
        ? null
        : {
            'id': _selectedInsurer!.id,
            'nit': _selectedInsurer!.nit,
            'name': _selectedInsurer!.name,
            'regime': _selectedInsurer!.regime,
            'code': _selectedInsurer!.code,
          },
    'doses': _stagedDoses.map((key, value) => MapEntry(key, value.toJson())),
  };

  void _scheduleDraft() {
    if (_restoringDraft || _submitting || !mounted) return;
    _draftTimer?.cancel();
    _draftTimer = Timer(const Duration(milliseconds: 250), () {
      unawaited(
        _persistDraft().catchError((Object _) {
          if (mounted) {
            AppSnackbar.error(context, 'No se pudo guardar el borrador local.');
          }
        }),
      );
    });
  }

  Future<void> _persistDraft() {
    _draftTimer?.cancel();
    final snapshot = _draftSnapshot();
    _draftWrite = _draftWrite
        .catchError((Object _) {})
        .then((_) => widget.controller.saveDraft(snapshot));
    return _draftWrite;
  }

  @override
  void setState(VoidCallback fn) {
    super.setState(fn);
    _scheduleDraft();
  }

  Future<void> _restoreDraft() async {
    try {
      final draft = await widget.controller.restoreDraft();
      if (!mounted || draft == null) return;
      final fields = draft['fields'] as Map<String, dynamic>? ?? {};
      for (final field in _draftFields.entries) {
        field.value.text = fields[field.key] as String? ?? '';
      }
      setState(() {
        _attentionDate = DateTime.parse(draft['attentionDate'] as String);
        _birthDate = DateTime.tryParse(draft['birthDate'] as String? ?? '');
        _currentStep = (draft['step'] as int? ?? 0).clamp(0, 3);
        _documentType = draft['documentType'] as String? ?? 'CC';
        _completeScheme = draft['completeScheme'] == true;
        _isExistingPatient = draft['isExistingPatient'] == true;
        _sex = draft['sex'] as String?;
        _gender = draft['gender'] as String?;
        _sexualOrientation = draft['sexualOrientation'] as String?;
        _ethnicity = draft['ethnicity'] as String?;
        _birthCountryId = draft['birthCountryId'] as String?;
        _migrationStatus = draft['migrationStatus'] as String? ?? 'REGULAR';
        _vaccinationCardType = draft['vaccinationCardType'] as String?;
        _affiliationRegime = draft['affiliationRegime'] as String?;
        _departmentId = draft['departmentId'] as String?;
        _municipalityId = draft['municipalityId'] as String?;
        _area = draft['area'] as String?;
        _authorizeCalls = draft['authorizeCalls'] == true;
        _authorizeEmail = draft['authorizeEmail'] == true;
        _displaced = draft['displaced'] == true;
        _disabled = draft['disabled'] == true;
        _deceased = draft['deceased'] == true;
        _armedConflictVictim = draft['armedConflictVictim'] == true;
        _currentlyStudying = draft['currentlyStudying'] == true;
        _hasContraindication = draft['hasContraindication'] == true;
        _hasPreviousReaction = draft['hasPreviousReaction'] == true;
        _userCondition = draft['userCondition'] as String?;
        _guardianRelationship =
            draft['guardianRelationship'] as String? ?? 'CAREGIVER';
        _guardianDocumentType =
            draft['guardianDocumentType'] as String? ?? 'CC';
        _paiwebRegistered = draft['paiwebRegistered'] == true;
        _latitude = (draft['latitude'] as num?)?.toDouble();
        _longitude = (draft['longitude'] as num?)?.toDouble();
        if (draft['insurer'] case final Map<String, dynamic> insurer) {
          _selectedInsurer = HealthInsurer.fromJson(insurer);
        }
        final doses = draft['doses'] as Map<String, dynamic>? ?? {};
        _stagedDoses.addAll(
          doses.map(
            (key, value) => MapEntry(
              key,
              StagedDose.fromJson(value as Map<String, dynamic>),
            ),
          ),
        );
      });
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && _pageController.hasClients) {
          _pageController.jumpToPage(_currentStep);
        }
      });
    } catch (_) {
      if (mounted) {
        AppSnackbar.error(context, 'No se pudo recuperar el borrador.');
      }
    } finally {
      if (mounted) setState(() => _restoringDraft = false);
    }
  }

  @override
  void initState() {
    super.initState();
    _attentionDate = DateTime.now();
    for (final field in _draftFields.values) {
      field.addListener(_scheduleDraft);
    }
    unawaited(_restoreDraft());
    widget.controller.loadReferenceCatalogs().then((_) {
      if (mounted) {
        _resolveDefaultCountry();
      }
    });
    widget.controller.loadEffectiveCatalog();
    widget.controller.clearSearch();
    _fetchLocationInBackground();
    widget.controller.campaignRepository?.addListener(_loadCampaigns);
    unawaited(_loadCampaigns());
  }

  String? _colombiaCountryId() {
    if (widget.controller.countries.isEmpty) return null;
    return widget.controller.countries
        .firstWhere(
          (c) =>
              c.code == '170' ||
              c.code.toUpperCase() == 'CO' ||
              c.name.toLowerCase() == 'colombia',
          orElse: () => widget.controller.countries.first,
        )
        .id;
  }

  void _resolveDefaultCountry() {
    if (_birthCountryId == null) {
      final colId = _colombiaCountryId();
      if (colId != null) {
        setState(() => _birthCountryId = colId);
      }
    }
  }

  Future<void> _fetchLocationInBackground() async {
    try {
      final loc = await _locationService.getCurrentLocation();
      if (!mounted) return;
      if (loc != null) {
        setState(() {
          _latitude = loc.latitude;
          _longitude = loc.longitude;
        });
      }
    } catch (_) {}
  }

  @override
  void dispose() {
    widget.controller.campaignRepository?.removeListener(_loadCampaigns);
    _draftTimer?.cancel();
    for (final field in _draftFields.values) {
      field.removeListener(_scheduleDraft);
    }
    _pageController.dispose();
    _documentNumber.dispose();
    _firstName.dispose();
    _secondName.dispose();
    _lastName.dispose();
    _secondLastName.dispose();
    _educationLevel.dispose();
    _birthPlace.dispose();
    _gestationalAge.dispose();
    _street.dispose();
    _locality.dispose();
    _landline.dispose();
    _cellphone.dispose();
    _email.dispose();
    _contraindicationDetails.dispose();
    _reactionDetails.dispose();
    _lastMenstrualDate.dispose();
    _previousPregnancies.dispose();
    _birthPlaceDelivery.dispose();
    _guardianDocument.dispose();
    _guardianFirstName.dispose();
    _guardianLastName.dispose();
    _guardianCellphone.dispose();
    _paiwebReason.dispose();
    _observations.dispose();
    super.dispose();
  }

  void _onExistingPatientLoaded(Patient patient) {
    setState(() {
      _isExistingPatient = true;
      _documentType = patient.documentType;
      _documentNumber.text = patient.documentNumber;
      _firstName.text = patient.firstName;
      _secondName.text = patient.secondName ?? '';
      _lastName.text = patient.lastName;
      _secondLastName.text = patient.secondLastName ?? '';
      _birthDate = patient.birthDate;
      _sex = patient.sex.isNotEmpty ? patient.sex : null;
      _birthCountryId = patient.birthCountryId ?? _colombiaCountryId();
      _birthPlace.text = patient.birthPlace ?? '';
      _migrationStatus = patient.migrationStatus ?? 'REGULAR';
      _vaccinationCardType = patient.vaccinationCardType;
      _gestationalAge.text = patient.gestationalAgeAtBirth != null
          ? patient.gestationalAgeAtBirth.toString()
          : '';
    });

    widget.controller.selectPatient(patient);
    widget.controller.loadEffectiveCatalog();

    AppSnackbar.success(context, 'Paciente cargado correctamente.');

    // Brindar opción rápida de ir directamente a vacunas o revisar datos
    _goToStep(2);
  }

  void _goToStep(int step) {
    if (step >= 0 && step < _totalSteps) {
      setState(() => _currentStep = step);
      _pageController.animateToPage(
        step,
        duration: const Duration(milliseconds: 300),
        curve: Curves.easeInOut,
      );
    }
  }

  void _previousStep() {
    if (_currentStep > 0) {
      _goToStep(_currentStep - 1);
    }
  }

  bool get _requiresGuardian {
    final birth = _birthDate;
    if (_isExistingPatient || birth == null) return false;
    final adultBirthday = DateTime(birth.year + 18, birth.month, birth.day);
    return DateUtils.dateOnly(_attentionDate).isBefore(adultBirthday);
  }

  void _clearIncompatibleDocument() {
    if (_requiresGuardian && _documentType == 'CC') {
      _documentType = '';
      _documentNumber.clear();
    }
  }

  Future<void> _handleNext() async {
    // Validación Paso 1
    if (_currentStep == 0) {
      if (!(_step1FormKey.currentState?.validate() ?? false)) {
        return;
      }
      if (_birthDate == null) {
        AppSnackbar.warning(
          context,
          'Seleccione la fecha de nacimiento del paciente.',
        );
        return;
      }
      if (!await _ensureCampaignChosen() || !mounted || _currentStep != 0) {
        return;
      }
      _goToStep(1);
      return;
    }

    // Validación Paso 2
    if (_currentStep == 1) {
      final valid = _step2FormKey.currentState?.validate() ?? false;
      if (_requiresGuardian &&
          [
            _guardianDocument,
            _guardianFirstName,
            _guardianLastName,
          ].any((field) => field.text.trim().isEmpty)) {
        AppSnackbar.warning(
          context,
          'Registra el responsable del menor antes de continuar.',
        );
        return;
      }
      if (!valid) {
        return;
      }
      if (_sex == null || _sex!.isEmpty) {
        AppSnackbar.warning(context, 'Seleccione el sexo del paciente.');
        return;
      }

      // Si no ha cargado el catálogo efectivo, cargarlo antes de pasar al paso 3
      if (!widget.controller.effectiveCatalogLoaded) {
        await widget.controller.loadEffectiveCatalog();
      }

      _goToStep(2);
      return;
    }

    // Validación Paso 3 (Registro de Vacunas)
    if (_currentStep == 2) {
      // Descartar borradores que no fueron confirmados con "Confirmar esta dosis"
      setState(() {
        _stagedDoses.removeWhere((_, dose) => !dose.isCompleted);
      });

      if (_stagedDoses.isEmpty) {
        AppSnackbar.show(
          context,
          'Debes registrar y confirmar al menos una vacuna antes de continuar.',
          type: AppSnackbarType.warning,
        );
        return;
      }
      if (!await _validateReceivedLots() || !mounted || _currentStep != 2) {
        return;
      }
      _goToStep(3);
      return;
    }

    // Paso 4: Confirmación Final
    if (_currentStep == 3) {
      await _submitAttention();
    }
  }

  Future<void> _submitAttention() async {
    if (!_paiwebRegistered && _paiwebReason.text.trim().length < 5) {
      AppSnackbar.warning(
        context,
        'Indica el motivo de no ingreso al aplicativo PAIWEB (mínimo 5 caracteres).',
      );
      return;
    }
    // La jornada pudo finalizar o cambiar mientras se llenaba el formulario.
    if (!await _ensureCampaignChosen() || !mounted) return;
    final campaign = _campaignChoice ?? const CampaignChoice();

    setState(() => _submitting = true);
    widget.onSubmittingChanged?.call(true);

    try {
      if (!await _validateReceivedLots() || !mounted) return;
      // Persistir el identificador de registro antes de cualquier escritura.
      await _persistDraft();
      // 1. Si es paciente nuevo, registrarlo
      Patient? currentPatient = widget.controller.patient;

      if (!_isExistingPatient || currentPatient == null) {
        final defaultCountryId = _colombiaCountryId();
        final newPatientInput = NewPatientInput(
          documentType: _documentType,
          documentNumber: _documentNumber.text.trim(),
          firstName: _firstName.text.trim(),
          secondName: _secondName.text.trim().isEmpty
              ? null
              : _secondName.text.trim(),
          lastName: _lastName.text.trim(),
          secondLastName: _secondLastName.text.trim().isEmpty
              ? null
              : _secondLastName.text.trim(),
          birthDate: formatIsoDate(_birthDate!),
          sex: _sex ?? 'FEMALE',
          birthCountryId: _birthCountryId ?? defaultCountryId,
          birthPlace: _birthPlace.text.trim().isEmpty
              ? null
              : _birthPlace.text.trim(),
          migrationStatus: _migrationStatus,
          vaccinationCardType: _vaccinationCardType,
          gestationalAgeAtBirth: int.tryParse(_gestationalAge.text.trim()),
          authorizeCalls: _authorizeCalls,
          authorizeEmail: _authorizeEmail,
          demographics: NewPatientDemographic(
            gender: _gender,
            ethnicity: _ethnicity,
            sexualOrientation: _sexualOrientation,
            educationLevel: _educationLevel.text.trim().isEmpty
                ? null
                : _educationLevel.text.trim(),
          ),
          affiliation: NewPatientAffiliation(
            affiliationRegime: _affiliationRegime,
            insurer: _selectedInsurer?.name,
            insurerCode: _selectedInsurer?.code,
          ),
          specialConditions: NewPatientSpecialConditions(
            displaced: _displaced,
            disabled: _disabled,
            deceased: _deceased,
            armedConflictVictim: _armedConflictVictim,
            currentlyStudying: _currentlyStudying,
          ),
          medicalHistories: (_hasContraindication || _hasPreviousReaction)
              ? [
                  NewPatientMedicalHistory(
                    condition: 'ANTECEDENTE_CLINICO',
                    hasContraindication: _hasContraindication,
                    contraindicationDetails:
                        _contraindicationDetails.text.trim().isEmpty
                        ? null
                        : _contraindicationDetails.text.trim(),
                    hasPreviousReaction: _hasPreviousReaction,
                    reactionDetails: _reactionDetails.text.trim().isEmpty
                        ? null
                        : _reactionDetails.text.trim(),
                  ),
                ]
              : const [],
          userCondition: _userCondition != null
              ? NewPatientUserCondition(
                  userCondition: _userCondition,
                  lastMenstrualDate: _lastMenstrualDate.text.trim().isEmpty
                      ? null
                      : _lastMenstrualDate.text.trim(),
                  previousPregnancies: int.tryParse(
                    _previousPregnancies.text.trim(),
                  ),
                  birthPlaceDelivery: _birthPlaceDelivery.text.trim().isEmpty
                      ? null
                      : _birthPlaceDelivery.text.trim(),
                )
              : null,
          contacts: [
            if (_cellphone.text.trim().isNotEmpty)
              NewPatientContact(
                type: 'PHONE',
                value: _cellphone.text.trim(),
                phoneKind: 'CELLPHONE',
                primary: true,
              ),
            if (_landline.text.trim().isNotEmpty)
              NewPatientContact(
                type: 'PHONE',
                value: _landline.text.trim(),
                phoneKind: 'LANDLINE',
              ),
            if (_email.text.trim().isNotEmpty)
              NewPatientContact(type: 'EMAIL', value: _email.text.trim()),
          ],
          addresses: [
            if (_street.text.trim().isNotEmpty ||
                _departmentId != null ||
                _municipalityId != null ||
                _locality.text.trim().isNotEmpty ||
                _area != null)
              NewPatientAddress(
                street: _street.text.trim().isEmpty
                    ? null
                    : _street.text.trim(),
                locality: _locality.text.trim().isEmpty
                    ? null
                    : _locality.text.trim(),
                departmentId: _departmentId,
                municipalityId: _municipalityId,
                countryId: defaultCountryId,
                area: _area,
                primary: true,
              ),
          ],
          guardians: [
            if (_guardianDocument.text.trim().isNotEmpty ||
                _guardianFirstName.text.trim().isNotEmpty)
              NewPatientGuardian(
                relationship: _guardianRelationship,
                fullName:
                    '${_guardianFirstName.text.trim()} ${_guardianLastName.text.trim()}'
                        .trim(),
                documentType: _guardianDocumentType,
                documentNumber: _guardianDocument.text.trim().isEmpty
                    ? null
                    : _guardianDocument.text.trim(),
                cellphone: _guardianCellphone.text.trim().isEmpty
                    ? null
                    : _guardianCellphone.text.trim(),
              ),
          ],
        );

        currentPatient = await widget.controller.registerPatient(
          offline: widget.offline,
          input: newPatientInput,
        );

        if (currentPatient == null) {
          if (!mounted) return;
          AppSnackbar.error(
            context,
            widget.controller.error ?? 'No se pudo crear el paciente.',
          );
          return;
        }
      }

      // Nuevas atenciones: una única confirmación local y un único comando.
      // El camino inferior solo recupera borradores clínicos de versiones antiguas.
      if (widget.controller.attention == null) {
        await _persistDraft();
        final now = DateTime.now();
        final confirmed = _stagedDoses.values
            .where((dose) => dose.isCompleted)
            .toList();
        final saved = await widget.controller.submitRegistration(
          offline: widget.offline,
          details: {
            'attentionDate': clinicalInstant(_attentionDate, now),
            'observations': _observations.text.trim(),
            'completeScheme': _completeScheme,
            'paiwebRegistered': _paiwebRegistered,
            'paiwebNotRegisteredReason': _paiwebRegistered
                ? null
                : _paiwebReason.text.trim(),
            'latitude': _latitude,
            'longitude': _longitude,
            ...campaign.toAttention(),
          },
          doses: confirmed.map((dose) => dose.toRegistrationDose(now)).toList(),
        );
        if (!mounted) return;
        if (saved) {
          AppSnackbar.success(
            context,
            'Atención guardada en el dispositivo. Pendiente de sincronización.',
          );
          _resetForm();
          widget.onFinished?.call();
        } else {
          AppSnackbar.error(
            context,
            widget.controller.error ??
                'No se pudo guardar la atención. El borrador se conserva.',
          );
        }
        return;
      }

      // Compatibilidad: finalizar un registro parcial anterior a REGISTER_ATTENTION.
      final now = DateTime.now();
      final attentionDateIso = clinicalInstant(_attentionDate, now);
      final currentAttention = await widget.controller.ensureAttentionStarted(
        offline: widget.offline,
        observations: _observations.text.trim(),
        attentionDate: attentionDateIso,
        latitude: _latitude,
        longitude: _longitude,
      );

      if (currentAttention == null) {
        if (!mounted) return;
        AppSnackbar.error(
          context,
          widget.controller.error ?? 'No se pudo iniciar la atención.',
        );
        return;
      }

      // 3. Registrar cada dosis configurada en borrador (únicamente las confirmadas)
      final registeredIds = widget.controller.doses
          .map((dose) => dose.id)
          .toSet();
      final confirmedIds = _stagedDoses.values
          .where((dose) => dose.isCompleted)
          .map((dose) => dose.id)
          .toSet();
      if (!confirmedIds.containsAll(registeredIds)) {
        if (mounted) {
          AppSnackbar.error(
            context,
            'El registro antiguo ya contiene dosis guardadas. No se pueden descartar desde el formulario.',
          );
        }
        return;
      }
      for (final staged in _stagedDoses.values.where((d) => d.isCompleted)) {
        // La evidencia ya guardada por una versión anterior es inmutable.
        if (registeredIds.contains(staged.id)) continue;
        final applicationDateIso = clinicalInstant(staged.applicationDate, now);

        final doseOk = await widget.controller.addDose(
          offline: widget.offline,
          vaccineId: staged.vaccineId,
          doseOptionId: staged.doseOptionId,
          vaccineName: staged.vaccineName,
          doseLabel: staged.doseDisplayName,
          observations: _observations.text.trim(),
          attentionDate: attentionDateIso,
          latitude: _latitude,
          longitude: _longitude,
          pneumococcalTypeOptionId: staged.pneumococcalTypeOptionId,
          lotNumber: staged.lotNumber,
          doseId: staged.id,
          lotId: staged.lot?.provisional == false ? staged.lot!.id : null,
          provisionalLot: staged.lot?.provisional == true
              ? staged.lot!.toJson()
              : null,
          lotOverrideNote: staged.lotOverrideNote,
          applicationDate: applicationDateIso,
          selectedLaboratoryId: staged.selectedLaboratoryId,
          selectedSyringeId: staged.selectedSyringeId,
          selectedDropperId: staged.selectedDropperId,
          selectedObservationId: staged.selectedObservationId,
          syringeLot: staged.syringeLot,
          diluent: staged.diluent,
          vialCount: staged.vialCount,
          customObservation: staged.customObservation,
        );

        if (!doseOk) {
          if (!mounted) return;
          AppSnackbar.error(
            context,
            widget.controller.error ??
                'Error registrando dosis de ${staged.vaccineName}.',
          );
          return;
        }
      }

      // 3. Actualizar detalles de cierre (esquema completo y PAIWEB)
      final updatedAttention = await widget.controller.updateAttentionDetails(
        offline: widget.offline,
        completeScheme: _completeScheme,
        paiwebRegistered: _paiwebRegistered,
        paiwebNotRegisteredReason: _paiwebRegistered
            ? null
            : _paiwebReason.text.trim(),
        observations: _observations.text.trim(),
      );
      if (updatedAttention == null) {
        if (mounted) {
          AppSnackbar.error(
            context,
            widget.controller.error ?? 'No se pudieron guardar los detalles.',
          );
        }
        return;
      }
      await _persistDraft();

      // 4. Completar la atención
      final finished = await widget.controller.finishAttention(
        offline: widget.offline,
      );

      if (!mounted) return;

      if (finished) {
        AppSnackbar.success(
          context,
          'Atención guardada en el dispositivo. Pendiente de sincronización.',
        );
        _resetForm();
        widget.onFinished?.call();
      } else {
        AppSnackbar.error(
          context,
          widget.controller.error ?? 'No se pudo finalizar la atención.',
        );
      }
    } catch (error) {
      if (mounted) {
        AppSnackbar.error(
          context,
          'No se pudo guardar la atención. El borrador se conserva. $error',
        );
      }
    } finally {
      if (mounted) {
        setState(() => _submitting = false);
        widget.onSubmittingChanged?.call(false);
      }
    }
  }

  void _resetForm() {
    widget.controller.resetFlow();
    setState(() {
      _currentStep = 0;
      _attentionDate = DateTime.now();
      _documentType = 'CC';
      _documentNumber.clear();
      _firstName.clear();
      _secondName.clear();
      _lastName.clear();
      _secondLastName.clear();
      _birthDate = null;
      _completeScheme = false;
      _isExistingPatient = false;

      _sex = null;
      _gender = null;
      _sexualOrientation = null;
      _ethnicity = null;
      _educationLevel.clear();
      _birthCountryId = _colombiaCountryId();
      _birthPlace.clear();
      _migrationStatus = 'REGULAR';
      _vaccinationCardType = null;
      _gestationalAge.clear();
      _affiliationRegime = null;
      _selectedInsurer = null;
      _departmentId = null;
      _municipalityId = null;
      _street.clear();
      _locality.clear();
      _area = null;
      _landline.clear();
      _cellphone.clear();
      _email.clear();
      _authorizeCalls = false;
      _authorizeEmail = false;
      _displaced = false;
      _disabled = false;
      _deceased = false;
      _armedConflictVictim = false;
      _currentlyStudying = false;
      _hasContraindication = false;
      _contraindicationDetails.clear();
      _hasPreviousReaction = false;
      _reactionDetails.clear();
      _userCondition = null;
      _lastMenstrualDate.clear();
      _previousPregnancies.clear();
      _birthPlaceDelivery.clear();
      _guardianRelationship = 'CAREGIVER';
      _guardianDocumentType = 'CC';
      _guardianDocument.clear();
      _guardianFirstName.clear();
      _guardianLastName.clear();
      _guardianCellphone.clear();

      _stagedDoses.clear();
      _paiwebRegistered = true;
      _paiwebReason.clear();
      _observations.clear();
    });

    if (_pageController.hasClients) {
      _pageController.jumpToPage(0);
    }
  }

  Future<bool> _onWillPop() async {
    if (_submitting) return false;
    if (_currentStep > 0) {
      _previousStep();
      return false;
    }

    final hasData =
        _documentNumber.text.isNotEmpty ||
        _firstName.text.isNotEmpty ||
        _lastName.text.isNotEmpty ||
        _stagedDoses.values.any((d) => d.isCompleted);

    if (!hasData) return true;

    final discard = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
        title: const Text('¿Cancelar registro?'),
        content: const Text(
          'Si sales ahora se perderán los datos ingresados en este formulario.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: const Text('Continuar registrando'),
          ),
          ElevatedButton(
            onPressed: () => Navigator.of(ctx).pop(true),
            style: ElevatedButton.styleFrom(
              backgroundColor: AppColors.danger,
              foregroundColor: Colors.white,
            ),
            child: const Text('Sí, cancelar'),
          ),
        ],
      ),
    );

    if (discard == true) {
      _draftTimer?.cancel();
      await _draftWrite;
      try {
        await widget.controller.discardDraft();
      } catch (error) {
        if (mounted) AppSnackbar.error(context, error.toString());
        return false;
      }
      if (!mounted) return false;
      _resetForm();
      widget.onFinished?.call();
      return true;
    }
    return false;
  }

  String _getDepartmentName(String? id) {
    if (id == null) return '';
    final found = widget.controller.departments.where((d) => d.id == id);
    return found.isNotEmpty ? found.first.name : id;
  }

  String _getMunicipalityName(String? id) {
    if (id == null) return '';
    final found = widget.controller.municipalities.where((m) => m.id == id);
    return found.isNotEmpty ? found.first.name : id;
  }

  String _getCountryName(String? id) {
    if (id == null) return 'Colombia';
    final found = widget.controller.countries.where((c) => c.id == id);
    return found.isNotEmpty ? found.first.name : 'Colombia';
  }

  @override
  Widget build(BuildContext context) {
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (didPop, result) async {
        if (didPop) return;
        final shouldPop = await _onWillPop();
        if (shouldPop && context.mounted) {
          if (Navigator.of(context).canPop()) {
            Navigator.of(context).pop();
          } else {
            widget.onFinished?.call();
          }
        }
      },
      child: Scaffold(
        backgroundColor: AppColors.background,
        body: Column(
          children: [
            // Indicador de Progreso
            _ProgressIndicator(
              currentStep: _currentStep,
              totalSteps: _totalSteps,
            ),

            if (_asksCampaign && (_currentStep == 0 || _currentStep == 3))
              CampaignChoiceCard(
                campaigns: _availableCampaigns,
                choice: _campaignChoice,
                onChoose: _submitting ? null : _chooseCampaign,
              ),

            // Contenido en PageView
            Expanded(
              child: PageView(
                controller: _pageController,
                physics: const NeverScrollableScrollPhysics(),
                children: [
                  // Paso 1
                  Step1BasicDataStep(
                    formKey: _step1FormKey,
                    controller: widget.controller,
                    offline: widget.offline,
                    attentionDate: _attentionDate,
                    onAttentionDateChanged: (d) => setState(() {
                      _attentionDate = d;
                      _clearIncompatibleDocument();
                    }),
                    documentType: _documentType,
                    excludesCitizenshipCard: _requiresGuardian,
                    onDocumentTypeChanged: (t) =>
                        setState(() => _documentType = t),
                    documentNumberController: _documentNumber,
                    firstNameController: _firstName,
                    secondNameController: _secondName,
                    lastNameController: _lastName,
                    secondLastNameController: _secondLastName,
                    birthDate: _birthDate,
                    onBirthDateChanged: (b) => setState(() {
                      _birthDate = b;
                      _clearIncompatibleDocument();
                    }),
                    completeScheme: _completeScheme,
                    onCompleteSchemeChanged: (s) =>
                        setState(() => _completeScheme = s),
                    onExistingPatientLoaded: _onExistingPatientLoaded,
                    isExistingPatient: _isExistingPatient,
                  ),

                  // Paso 2
                  Step2AdditionalDataStep(
                    formKey: _step2FormKey,
                    controller: widget.controller,
                    offline: widget.offline,
                    birthDate: _birthDate,
                    sex: _sex,
                    onSexChanged: (val) => setState(() => _sex = val),
                    gender: _gender,
                    onGenderChanged: (val) => setState(() => _gender = val),
                    sexualOrientation: _sexualOrientation,
                    onSexualOrientationChanged: (val) =>
                        setState(() => _sexualOrientation = val),
                    ethnicity: _ethnicity,
                    onEthnicityChanged: (val) =>
                        setState(() => _ethnicity = val),
                    educationLevelController: _educationLevel,
                    birthCountryId: _birthCountryId,
                    onBirthCountryChanged: (val) =>
                        setState(() => _birthCountryId = val),
                    birthPlaceController: _birthPlace,
                    migrationStatus: _migrationStatus,
                    onMigrationStatusChanged: (val) =>
                        setState(() => _migrationStatus = val),
                    vaccinationCardType: _vaccinationCardType,
                    onVaccinationCardTypeChanged: (val) =>
                        setState(() => _vaccinationCardType = val),
                    gestationalAgeController: _gestationalAge,
                    affiliationRegime: _affiliationRegime,
                    onAffiliationRegimeChanged: (val) =>
                        setState(() => _affiliationRegime = val),
                    selectedInsurer: _selectedInsurer,
                    onInsurerChanged: (val) =>
                        setState(() => _selectedInsurer = val),
                    departmentId: _departmentId,
                    onDepartmentChanged: (val) => setState(() {
                      _departmentId = val;
                      _municipalityId = null;
                    }),
                    municipalityId: _municipalityId,
                    onMunicipalityChanged: (val) =>
                        setState(() => _municipalityId = val),
                    streetController: _street,
                    localityController: _locality,
                    area: _area,
                    onAreaChanged: (val) => setState(() => _area = val),
                    landlineController: _landline,
                    cellphoneController: _cellphone,
                    emailController: _email,
                    authorizeCalls: _authorizeCalls,
                    onAuthorizeCallsChanged: (val) =>
                        setState(() => _authorizeCalls = val),
                    authorizeEmail: _authorizeEmail,
                    onAuthorizeEmailChanged: (val) =>
                        setState(() => _authorizeEmail = val),
                    displaced: _displaced,
                    onDisplacedChanged: (val) =>
                        setState(() => _displaced = val),
                    disabled: _disabled,
                    onDisabledChanged: (val) => setState(() => _disabled = val),
                    deceased: _deceased,
                    onDeceasedChanged: (val) => setState(() => _deceased = val),
                    armedConflictVictim: _armedConflictVictim,
                    onArmedConflictVictimChanged: (val) =>
                        setState(() => _armedConflictVictim = val),
                    currentlyStudying: _currentlyStudying,
                    onCurrentlyStudyingChanged: (val) =>
                        setState(() => _currentlyStudying = val),
                    hasContraindication: _hasContraindication,
                    onHasContraindicationChanged: (val) =>
                        setState(() => _hasContraindication = val),
                    contraindicationDetailsController: _contraindicationDetails,
                    hasPreviousReaction: _hasPreviousReaction,
                    onHasPreviousReactionChanged: (val) =>
                        setState(() => _hasPreviousReaction = val),
                    reactionDetailsController: _reactionDetails,
                    userCondition: _userCondition,
                    onUserConditionChanged: (val) =>
                        setState(() => _userCondition = val),
                    lastMenstrualDateController: _lastMenstrualDate,
                    previousPregnanciesController: _previousPregnancies,
                    birthPlaceDeliveryController: _birthPlaceDelivery,
                    guardianRequired: _requiresGuardian,
                    guardianRelationship: _guardianRelationship,
                    onGuardianRelationshipChanged: (val) =>
                        setState(() => _guardianRelationship = val),
                    guardianDocumentType: _guardianDocumentType,
                    onGuardianDocumentTypeChanged: (val) =>
                        setState(() => _guardianDocumentType = val),
                    guardianDocumentController: _guardianDocument,
                    guardianFirstNameController: _guardianFirstName,
                    guardianLastNameController: _guardianLastName,
                    guardianCellphoneController: _guardianCellphone,
                  ),

                  // Paso 3
                  Step3VaccinesStep(
                    isActive: _currentStep == 2,
                    hasReceivedLot: _onlineReceiptCheck,
                    controller: widget.controller,
                    offline: widget.offline,
                    attentionDate: _attentionDate,
                    birthDate: _birthDate,
                    sex: _sex,
                    userCondition: _userCondition,
                    ethnicity: _ethnicity,
                    area: _area,
                    displaced: _displaced,
                    stagedDoses: _stagedDoses,
                    onStagedDoseChanged: (dose) {
                      setState(() {
                        final key = '${dose.vaccineId}_${dose.doseOptionId}';
                        _stagedDoses[key] = dose;
                      });
                    },
                    onStagedDoseRemoved: (key) {
                      setState(() {
                        _stagedDoses.remove(key);
                      });
                    },
                  ),

                  // Paso 4
                  Step4ReviewStep(
                    attentionDate: _attentionDate,
                    documentType: _documentType,
                    documentNumber: _documentNumber.text.trim(),
                    firstName: _firstName.text.trim(),
                    secondName: _secondName.text.trim(),
                    lastName: _lastName.text.trim(),
                    secondLastName: _secondLastName.text.trim(),
                    birthDate: _birthDate,
                    completeScheme: _completeScheme,
                    sex: _sex,
                    birthCountryName: _getCountryName(_birthCountryId),
                    birthPlace: _birthPlace.text.trim(),
                    departmentName: _getDepartmentName(_departmentId),
                    municipalityName: _getMunicipalityName(_municipalityId),
                    address: [
                      _street.text.trim(),
                      _locality.text.trim(),
                    ].where((s) => s.isNotEmpty).join(', '),
                    affiliationRegime: _affiliationRegime,
                    selectedInsurer: _selectedInsurer,
                    vaccinationCardType: _vaccinationCardType,
                    cellphone: _cellphone.text.trim(),
                    email: _email.text.trim(),
                    stagedDoses: _stagedDoses.values
                        .where((d) => d.isCompleted)
                        .toList(),
                    paiwebRegistered: _paiwebRegistered,
                    onPaiwebRegisteredChanged: (val) =>
                        setState(() => _paiwebRegistered = val),
                    paiwebReasonController: _paiwebReason,
                    observationsController: _observations,
                    latitude: _latitude,
                    longitude: _longitude,
                  ),
                ],
              ),
            ),
          ],
        ),
        bottomNavigationBar: _BottomNavigation(
          currentStep: _currentStep,
          totalSteps: _totalSteps,
          submitting: _submitting,
          onPrevious: _previousStep,
          onNext: _handleNext,
        ),
      ),
    );
  }
}

class _ProgressIndicator extends StatelessWidget {
  const _ProgressIndicator({
    required this.currentStep,
    required this.totalSteps,
  });

  final int currentStep;
  final int totalSteps;

  @override
  Widget build(BuildContext context) {
    final progress = (currentStep + 1) / totalSteps;

    return Container(
      color: AppColors.surface,
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
      child: Column(
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              const Text(
                'Registro de Vacunación',
                style: TextStyle(
                  color: AppColors.ink,
                  fontSize: 14,
                  fontWeight: FontWeight.w600,
                ),
              ),
              Text(
                'Paso ${currentStep + 1} de $totalSteps',
                style: const TextStyle(
                  color: AppColors.slate,
                  fontSize: 12.5,
                  fontWeight: FontWeight.w500,
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          ClipRRect(
            borderRadius: BorderRadius.circular(6),
            child: LinearProgressIndicator(
              value: progress,
              backgroundColor: AppColors.border,
              valueColor: const AlwaysStoppedAnimation<Color>(
                AppColors.primary,
              ),
              minHeight: 6,
            ),
          ),
        ],
      ),
    );
  }
}

class _BottomNavigation extends StatelessWidget {
  const _BottomNavigation({
    required this.currentStep,
    required this.totalSteps,
    required this.submitting,
    required this.onPrevious,
    required this.onNext,
  });

  final int currentStep;
  final int totalSteps;
  final bool submitting;
  final VoidCallback onPrevious;
  final VoidCallback onNext;

  @override
  Widget build(BuildContext context) {
    final isLastStep = currentStep == totalSteps - 1;
    final showBack = currentStep > 0;

    return Container(
      decoration: const BoxDecoration(
        color: AppColors.surface,
        border: Border(top: BorderSide(color: AppColors.border, width: 1)),
      ),
      child: SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Row(
            children: [
              if (showBack) ...[
                Expanded(
                  child: OutlinedButton(
                    onPressed: submitting ? null : onPrevious,
                    style: OutlinedButton.styleFrom(
                      padding: const EdgeInsets.symmetric(vertical: 14),
                      side: const BorderSide(color: AppColors.primary),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(10),
                      ),
                    ),
                    child: const Text('Anterior'),
                  ),
                ),
                const SizedBox(width: 12),
              ],
              Expanded(
                flex: showBack ? 2 : 1,
                child: ElevatedButton(
                  onPressed: submitting ? null : onNext,
                  style: ElevatedButton.styleFrom(
                    backgroundColor: AppColors.primary,
                    foregroundColor: Colors.white,
                    padding: const EdgeInsets.symmetric(vertical: 14),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(10),
                    ),
                    elevation: 2,
                  ),
                  child: submitting
                      ? const SizedBox(
                          height: 20,
                          width: 20,
                          child: CircularProgressIndicator(
                            strokeWidth: 2,
                            color: Colors.white,
                          ),
                        )
                      : Row(
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            Text(
                              isLastStep ? 'Confirmar Atención' : 'Siguiente',
                              style: const TextStyle(
                                fontSize: 15,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                            const SizedBox(width: 8),
                            Icon(
                              isLastStep
                                  ? Icons.check_circle_rounded
                                  : Icons.arrow_forward_rounded,
                              size: 18,
                            ),
                          ],
                        ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
