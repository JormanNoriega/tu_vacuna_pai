import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/synchronization/command_payloads.dart';
import 'package:tu_vacuna_pai/features/inventory/data/clinical_lot_repository.dart';

ClinicalLot lot(String id, String expires, {int? vials, bool provisional = false}) => ClinicalLot(
  id: id, vaccineId: 'v', lotNumber: id, manufacturer: 'Lab', expiresOn: expires,
  provisional: provisional, custodyVials: vials);

void main() {
  final day = DateTime(2026, 12, 20, 15);

  test('sugiere el lote de la custodia que vence primero (FEFO)', () {
    final lots = [lot('A', '2027-06-01', vials: 3), lot('B', '2027-02-01', vials: 1), lot('C', '2027-01-01')];
    expect(ClinicalLotRepository.suggest(lots, day)?.id, 'B');
  });

  test('no elige a ciegas si dos lotes de la custodia vencen el mismo día', () {
    final lots = [lot('A', '2027-02-01', vials: 3), lot('B', '2027-02-01', vials: 1)];
    expect(ClinicalLotRepository.suggest(lots, day), isNull);
  });

  test('excluye lotes vencidos para la fecha de aplicación y sin saldo', () {
    final lots = [lot('A', '2026-12-19', vials: 3), lot('B', '2027-02-01', vials: 0), lot('C', '2026-12-20', vials: 2)];
    expect(ClinicalLotRepository.suggest(lots, day)?.id, 'C');
    expect(lots.first.expiredOn(day), isTrue);
    expect(lots.last.expiredOn(day), isFalse);
  });

  test('sin custodia no sugiere y no exige motivo', () {
    final lots = [lot('A', '2027-02-01'), lot('P', '2027-03-01', provisional: true)];
    expect(ClinicalLotRepository.suggest(lots, day), isNull);
    expect(ClinicalLotRepository.hasCustody(lots), isFalse);
  });

  test('el motivo de otro lote viaja en el payload solo si se escribió', () {
    final withNote = CommandPayloads.registerAppliedDose(
      attentionId: 'a', vaccineId: 'v', doseOptionId: 'd', lotId: 'L', lotOverrideNote: 'Prestado');
    final without = CommandPayloads.registerAppliedDose(attentionId: 'a', vaccineId: 'v', doseOptionId: 'd');
    expect(withNote['lotOverrideNote'], 'Prestado');
    expect(without.containsKey('lotOverrideNote'), isFalse);
  });
}
