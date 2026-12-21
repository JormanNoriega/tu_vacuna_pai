import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/features/attentions/presentation/widgets/steps/staged_dose_data.dart';

void main() {
  final now = DateTime(2026, 12, 20, 10, 30);

  StagedDose dose(DateTime date) => StagedDose(
    vaccineId: 'v',
    doseOptionId: 'o',
    vaccineName: 'BCG',
    doseDisplayName: 'Única',
    applicationDate: date,
    lotNumber: 'L-1',
  );

  DateTime sent(DateTime date) => DateTime.parse(
    dose(date).toRegistrationDose(now).data['applicationDate'] as String,
  );

  test(
    'una dosis de hoy lleva la hora actual, no la medianoche del selector',
    () {
      expect(sent(DateTime(2026, 12, 20)), now.toUtc());
      // Tampoco la hora en que se abrió el formulario.
      expect(sent(DateTime(2026, 12, 20, 7)), now.toUtc());
    },
  );

  test('una dosis de otro día se registra al mediodía de ese día', () {
    expect(sent(DateTime(2026, 12, 18)), DateTime(2026, 12, 18, 12).toUtc());
  });
}
