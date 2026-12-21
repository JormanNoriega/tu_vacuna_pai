/// Una dosis confirmada. Los textos locales no se envían como evidencia clínica:
/// el servidor resuelve sus propios snapshots del catálogo.
class RegistrationDose {
  const RegistrationDose({
    required this.id,
    required this.data,
    required this.vaccineName,
    required this.doseLabel,
  });

  final String id;
  final Map<String, dynamic> data;
  final String vaccineName;
  final String doseLabel;

  Map<String, dynamic> toJson() => {'id': id, 'data': data};
}
