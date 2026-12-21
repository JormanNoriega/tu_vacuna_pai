import '../../features/patients/domain/entities/new_patient.dart';

/// Construye el `payload` de cada comando del MVP a partir del estado local.
///
/// Es la unica fuente de armado de cuerpos del outbox, de modo que el camino
/// offline y el online compartan exactamente el mismo formato.
class CommandPayloads {
  const CommandPayloads._();

  static Map<String, dynamic> createPatient(NewPatientInput input) => {
    'documentType': input.documentType,
    'documentNumber': input.documentNumber,
    'firstName': input.firstName,
    'lastName': input.lastName,
    'birthDate': input.birthDate,
    'sex': input.sex,
    'secondName': ?input.secondName,
    'secondLastName': ?input.secondLastName,
    'birthCountryId': ?input.birthCountryId,
    'birthPlace': ?input.birthPlace,
    'migrationStatus': ?input.migrationStatus,
    'gestationalAgeAtBirth': ?input.gestationalAgeAtBirth,
    'vaccinationCardType': ?input.vaccinationCardType,
    'authorizeCalls': ?input.authorizeCalls,
    'authorizeEmail': ?input.authorizeEmail,
    if (input.specialConditions case final conditions?) 'specialConditions': {
      'displaced': ?conditions.displaced, 'disabled': ?conditions.disabled,
      'deceased': ?conditions.deceased,
      'armedConflictVictim': ?conditions.armedConflictVictim,
      'currentlyStudying': ?conditions.currentlyStudying,
    },
    if (input.userCondition case final condition?) 'userCondition': {
      'userCondition': ?condition.userCondition,
      'lastMenstrualDate': ?condition.lastMenstrualDate,
      'gestationWeeks': ?condition.gestationWeeks,
      'probableDeliveryDate': ?condition.probableDeliveryDate,
      'previousPregnancies': ?condition.previousPregnancies,
      'hasGivenBirth': ?condition.hasGivenBirth,
      'birthPlaceDelivery': ?condition.birthPlaceDelivery,
    },
    if (input.demographics != null && !input.demographics!.isEmpty)
      'demographics': _demographics(input.demographics!),
    if (input.affiliation != null && !input.affiliation!.isEmpty)
      'affiliation': _affiliation(input.affiliation!),
    if (input.contacts.isNotEmpty) 'contacts': _contacts(input.contacts),
    if (input.addresses.any((address) => !address.isEmpty))
      'addresses': _addresses(input.addresses),
    if (input.guardians.isNotEmpty) 'guardians': _guardians(input.guardians),
    if (input.medicalHistories.isNotEmpty)
      'medicalHistories': _histories(input.medicalHistories),
  };

  static Map<String, dynamic> createAttention({
    required String patientId,
    String? attentionDate,
    String? observations,
    double? latitude,
    double? longitude,
  }) => {
    'patientId': patientId,
    if (_filled(attentionDate)) 'attentionDate': attentionDate,
    if (_filled(observations)) 'observations': observations,
    'latitude': ?latitude,
    'longitude': ?longitude,
  };

  static Map<String, dynamic> registerAppliedDose({
    required String attentionId,
    required String vaccineId,
    required String doseOptionId,
    String? vaccineName,
    String? doseLabel,
    String? pneumococcalTypeOptionId,
    String? lotNumber,
    String? applicationDate,
    String? selectedLaboratoryId,
    String? selectedSyringeId,
    String? selectedDropperId,
    String? selectedObservationId,
    String? lotId,
    Map<String, dynamic>? provisionalLot,
    String? lotOverrideNote,
    String? syringeLot,
    String? diluent,
    int? vialCount,
    String? customObservation,
  }) => {
    'attentionId': attentionId,
    'vaccineId': vaccineId,
    'doseOptionId': doseOptionId,
    'lotId': ?lotId,
    'provisionalLot': ?provisionalLot,
    if (_filled(lotOverrideNote)) 'lotOverrideNote': lotOverrideNote,
    'syringeLot': ?syringeLot,
    'diluent': ?diluent,
    'vialCount': ?vialCount,
    'customObservation': ?customObservation,
    if (_filled(vaccineName)) 'vaccineName': vaccineName,
    if (_filled(doseLabel)) 'doseLabel': doseLabel,
    if (_filled(pneumococcalTypeOptionId))
      'pneumococcalTypeOptionId': pneumococcalTypeOptionId,
    if (_filled(lotNumber)) 'lotNumber': lotNumber,
    if (_filled(applicationDate)) 'applicationDate': applicationDate,
    if (_filled(selectedLaboratoryId))
      'selectedLaboratoryId': selectedLaboratoryId,
    if (_filled(selectedSyringeId)) 'selectedSyringeId': selectedSyringeId,
    if (_filled(selectedDropperId)) 'selectedDropperId': selectedDropperId,
    if (_filled(selectedObservationId))
      'selectedObservationId': selectedObservationId,
  };

  static const Map<String, dynamic> completeAttention = {};

  static Map<String, dynamic> _demographics(NewPatientDemographic value) => {
    'sexualOrientation': ?value.sexualOrientation,
    if (_filled(value.gender)) 'gender': value.gender,
    if (_filled(value.ethnicity)) 'ethnicity': value.ethnicity,
    if (_filled(value.educationLevel)) 'educationLevel': value.educationLevel,
  };

  static Map<String, dynamic> _affiliation(NewPatientAffiliation value) => {
    if (_filled(value.affiliationRegime))
      'affiliationRegime': value.affiliationRegime,
    if (_filled(value.insurer)) 'insurer': value.insurer,
    if (_filled(value.insurerCode)) 'insurerCode': value.insurerCode,
  };

  static List<Map<String, dynamic>> _contacts(
    List<NewPatientContact> contacts,
  ) => [
    for (final contact in contacts)
      {
        'type': contact.type,
        'value': contact.value,
        'phoneKind': ?contact.phoneKind,
        'primary': contact.primary,
      },
  ];

  static List<Map<String, dynamic>> _addresses(
    List<NewPatientAddress> addresses,
  ) => [
    for (final address in addresses)
      if (!address.isEmpty)
        {
          if (_filled(address.street)) 'street': address.street,
          if (_filled(address.departmentId))
            'departmentId': address.departmentId,
          if (_filled(address.municipalityId))
            'municipalityId': address.municipalityId,
          if (_filled(address.countryId)) 'countryId': address.countryId,
          if (_filled(address.locality)) 'locality': address.locality,
          if (_filled(address.area)) 'area': address.area,
          'primary': address.primary,
        },
  ];

  static List<Map<String, dynamic>> _guardians(
    List<NewPatientGuardian> guardians,
  ) => [
    for (final guardian in guardians)
      {
        'relationship': guardian.relationship,
        'fullName': guardian.fullName,
        'secondName': ?guardian.secondName,
        'secondLastName': ?guardian.secondLastName,
        'landline': ?guardian.landline,
        'cellphone': ?guardian.cellphone,
        'email': ?guardian.email,
        'ethnicity': ?guardian.ethnicity,
        'displaced': ?guardian.displaced,
        if (_filled(guardian.documentType))
          'documentType': guardian.documentType,
        if (_filled(guardian.documentNumber))
          'documentNumber': guardian.documentNumber,
        if (_filled(guardian.phone)) 'phone': guardian.phone,
        if (_filled(guardian.affiliationRegime))
          'affiliationRegime': guardian.affiliationRegime,
        if (_filled(guardian.insurer)) 'insurer': guardian.insurer,
        if (_filled(guardian.insurerCode)) 'insurerCode': guardian.insurerCode,
      },
  ];

  static List<Map<String, dynamic>> _histories(
    List<NewPatientMedicalHistory> histories,
  ) => [
    for (final history in histories)
      {
        'condition': history.condition,
        'hasContraindication': ?history.hasContraindication,
        'contraindicationDetails': ?history.contraindicationDetails,
        'hasPreviousReaction': ?history.hasPreviousReaction,
        'reactionDetails': ?history.reactionDetails,
        'historyType': ?history.historyType,
        'specialObservations': ?history.specialObservations,
        if (_filled(history.diagnosedAt)) 'diagnosedAt': history.diagnosedAt,
        if (_filled(history.notes)) 'notes': history.notes,
      },
  ];

  static bool _filled(String? value) => value != null && value.isNotEmpty;
}
