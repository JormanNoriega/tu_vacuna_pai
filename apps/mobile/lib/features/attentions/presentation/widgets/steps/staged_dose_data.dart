import '../../../../../core/utils/uuid.dart';
import '../../../../inventory/data/clinical_lot_repository.dart';
import '../../../domain/entities/attention_registration.dart';

/// Instante clínico de un día elegido en el formulario, que no pide la hora:
/// hoy usa la hora actual y otro día, el mediodía. Con la medianoche del selector,
/// una dosis de hoy parecería anterior a una activación o liquidación de esta mañana.
String clinicalInstant(DateTime day, DateTime now) {
  final isToday =
      day.year == now.year && day.month == now.month && day.day == now.day;
  return (isToday ? now : DateTime(day.year, day.month, day.day, 12))
      .toUtc()
      .toIso8601String();
}

/// Representa una dosis configurada en el borrador de la atención (Paso 3).
class StagedDose {
  StagedDose({
    required this.vaccineId,
    required this.doseOptionId,
    required this.vaccineName,
    required this.doseDisplayName,
    required this.applicationDate,
    this.lotNumber = '',
    this.selectedLaboratoryId,
    this.laboratoryName,
    this.selectedSyringeId,
    this.syringeName,
    this.syringeLot,
    this.selectedDropperId,
    this.dropperName,
    this.diluent,
    this.pneumococcalTypeOptionId,
    this.pneumococcalTypeName,
    this.vialCount,
    this.selectedObservationId,
    this.observationName,
    this.customObservation,
    this.isCompleted = false,
    this.lot,
    this.lotOverrideNote,
    String? id,
  }) : id = id ?? uuidV4();

  final String id;
  ClinicalLot? lot;

  /// Motivo para usar un lote fuera de la custodia propia (etapa 3, doc 19).
  String? lotOverrideNote;

  /// Lo informa el selector de lote; no se guarda en el borrador (se recalcula al abrirlo).
  bool lotOverrideRequired = false;

  RegistrationDose toRegistrationDose(DateTime now) => RegistrationDose(
    id: id,
    vaccineName: vaccineName,
    doseLabel: doseDisplayName,
    data: {
      'vaccineId': vaccineId,
      'doseOptionId': doseOptionId,
      'applicationDate': clinicalInstant(applicationDate, now),
      'lotNumber': lotNumber,
      'lotId': ?(lot?.provisional == false ? lot!.id : null),
      if (lot?.provisional == true)
        'provisionalLot': {
          'id': lot!.id,
          'lotNumber': lot!.lotNumber,
          'manufacturer': lot!.manufacturer,
          'expiresOn': lot!.expiresOn,
        },
      'lotOverrideNote': ?lotOverrideNote,
      'pneumococcalTypeOptionId': ?pneumococcalTypeOptionId,
      'selectedLaboratoryId': ?selectedLaboratoryId,
      'selectedSyringeId': ?selectedSyringeId,
      'selectedDropperId': ?selectedDropperId,
      'selectedObservationId': ?selectedObservationId,
      'syringeLot': ?syringeLot,
      'diluent': ?diluent,
      'vialCount': ?vialCount,
      'customObservation': ?customObservation,
    },
  );

  Map<String, dynamic> toJson() => {
    'id': id,
    'vaccineId': vaccineId,
    'doseOptionId': doseOptionId,
    'vaccineName': vaccineName,
    'doseDisplayName': doseDisplayName,
    'applicationDate': applicationDate.toIso8601String(),
    'lotNumber': lotNumber,
    'lot': lot?.toJson(),
    'lotOverrideNote': lotOverrideNote,
    'selectedLaboratoryId': selectedLaboratoryId,
    'laboratoryName': laboratoryName,
    'selectedSyringeId': selectedSyringeId,
    'syringeName': syringeName,
    'syringeLot': syringeLot,
    'selectedDropperId': selectedDropperId,
    'dropperName': dropperName,
    'diluent': diluent,
    'pneumococcalTypeOptionId': pneumococcalTypeOptionId,
    'pneumococcalTypeName': pneumococcalTypeName,
    'vialCount': vialCount,
    'selectedObservationId': selectedObservationId,
    'observationName': observationName,
    'customObservation': customObservation,
    'isCompleted': isCompleted,
  };

  factory StagedDose.fromJson(Map<String, dynamic> data) => StagedDose(
    id: data['id'] as String,
    vaccineId: data['vaccineId'] as String,
    doseOptionId: data['doseOptionId'] as String,
    vaccineName: data['vaccineName'] as String,
    doseDisplayName: data['doseDisplayName'] as String,
    applicationDate: DateTime.parse(data['applicationDate'] as String),
    lotNumber: data['lotNumber'] as String? ?? '',
    lot: data['lot'] == null
        ? null
        : ClinicalLot.fromJson(data['lot'] as Map<String, dynamic>),
    lotOverrideNote: data['lotOverrideNote'] as String?,
    selectedLaboratoryId: data['selectedLaboratoryId'] as String?,
    laboratoryName: data['laboratoryName'] as String?,
    selectedSyringeId: data['selectedSyringeId'] as String?,
    syringeName: data['syringeName'] as String?,
    syringeLot: data['syringeLot'] as String?,
    selectedDropperId: data['selectedDropperId'] as String?,
    dropperName: data['dropperName'] as String?,
    diluent: data['diluent'] as String?,
    pneumococcalTypeOptionId: data['pneumococcalTypeOptionId'] as String?,
    pneumococcalTypeName: data['pneumococcalTypeName'] as String?,
    vialCount: data['vialCount'] as int?,
    selectedObservationId: data['selectedObservationId'] as String?,
    observationName: data['observationName'] as String?,
    customObservation: data['customObservation'] as String?,
    isCompleted: data['isCompleted'] == true,
  );

  final String vaccineId;
  final String doseOptionId;
  final String vaccineName;
  final String doseDisplayName;

  DateTime applicationDate;
  String lotNumber;
  String? selectedLaboratoryId;
  String? laboratoryName;
  String? selectedSyringeId;
  String? syringeName;
  String? syringeLot;
  String? selectedDropperId;
  String? dropperName;
  String? diluent;
  String? pneumococcalTypeOptionId;
  String? pneumococcalTypeName;
  int? vialCount;
  String? selectedObservationId;
  String? observationName;
  String? customObservation;

  /// Indica si los campos requeridos de la dosis ya fueron completados por el vacunador.
  bool isCompleted;

  StagedDose copyWith({
    DateTime? applicationDate,
    String? lotNumber,
    String? selectedLaboratoryId,
    String? laboratoryName,
    String? selectedSyringeId,
    String? syringeName,
    String? syringeLot,
    String? selectedDropperId,
    String? dropperName,
    String? diluent,
    String? pneumococcalTypeOptionId,
    String? pneumococcalTypeName,
    int? vialCount,
    String? selectedObservationId,
    String? observationName,
    String? customObservation,
    bool? isCompleted,
  }) => StagedDose(
    id: id,
    lot: lot,
    vaccineId: vaccineId,
    doseOptionId: doseOptionId,
    vaccineName: vaccineName,
    doseDisplayName: doseDisplayName,
    applicationDate: applicationDate ?? this.applicationDate,
    lotNumber: lotNumber ?? this.lotNumber,
    selectedLaboratoryId: selectedLaboratoryId ?? this.selectedLaboratoryId,
    laboratoryName: laboratoryName ?? this.laboratoryName,
    selectedSyringeId: selectedSyringeId ?? this.selectedSyringeId,
    syringeName: syringeName ?? this.syringeName,
    syringeLot: syringeLot ?? this.syringeLot,
    selectedDropperId: selectedDropperId ?? this.selectedDropperId,
    dropperName: dropperName ?? this.dropperName,
    diluent: diluent ?? this.diluent,
    pneumococcalTypeOptionId:
        pneumococcalTypeOptionId ?? this.pneumococcalTypeOptionId,
    pneumococcalTypeName: pneumococcalTypeName ?? this.pneumococcalTypeName,
    vialCount: vialCount ?? this.vialCount,
    selectedObservationId: selectedObservationId ?? this.selectedObservationId,
    observationName: observationName ?? this.observationName,
    customObservation: customObservation ?? this.customObservation,
    isCompleted: isCompleted ?? this.isCompleted,
  );
}
