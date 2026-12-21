import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/auth/offline_access.dart';
import 'package:tu_vacuna_pai/features/auth/domain/entities/session_restore_result.dart';
import 'package:tu_vacuna_pai/features/attentions/presentation/attention_controller.dart';
import 'package:tu_vacuna_pai/features/attentions/presentation/widgets/clinical_lot_picker.dart';
import 'package:tu_vacuna_pai/features/inventory/data/clinical_lot_repository.dart';

class _FakeController extends Fake implements AttentionController {
  _FakeController(this.lots);
  final List<ClinicalLot> lots;

  @override
  Future<List<ClinicalLot>> localLots(String vaccineId) async => lots;
}

ClinicalLot _lot(String id, String expires, {int? vials}) => ClinicalLot(
  id: id, vaccineId: 'v', lotNumber: id, manufacturer: 'Lab', expiresOn: expires, custodyVials: vials);

class _Host extends StatefulWidget {
  const _Host(this.lots);
  final List<ClinicalLot> lots;
  @override
  State<_Host> createState() => _HostState();
}

class _HostState extends State<_Host> {
  ClinicalLot? selected;
  String? note;
  bool required = false;

  @override
  Widget build(BuildContext context) => MaterialApp(home: Scaffold(body: SingleChildScrollView(
    child: ClinicalLotPicker(
      controller: _FakeController(widget.lots),
      offline: OfflineAccess(status: SessionStatus.values.first, permissions: const []),
      vaccineId: 'v',
      applicationDate: DateTime(2026, 12, 20),
      selected: selected,
      onSelected: (lot) => setState(() => selected = lot),
      onOverrideChanged: (n, r) { note = n; required = r; },
    ),
  )));
}

Future<_HostState> _pump(WidgetTester tester, List<ClinicalLot> lots) async {
  await tester.pumpWidget(_Host(lots));
  await tester.pumpAndSettle();
  return tester.state<_HostState>(find.byType(_Host));
}

void main() {
  testWidgets('preselecciona el lote de la custodia que vence primero', (tester) async {
    final host = await _pump(tester, [_lot('B', '2027-02-01', vials: 2), _lot('A', '2027-06-01', vials: 3)]);
    expect(host.selected?.id, 'B');
    expect(host.required, isFalse);
    expect(find.textContaining('De tu custodia (2 frascos'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('un lote fuera de la custodia avisa y exige motivo', (tester) async {
    final host = await _pump(tester, [_lot('B', '2027-02-01', vials: 2), _lot('X', '2027-03-01')]);
    await tester.tap(find.byType(DropdownMenu<String>));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).first, 'X');
    await tester.pumpAndSettle();
    await tester.tap(find.textContaining('X · Lab').last);
    await tester.pumpAndSettle();
    expect(host.selected?.id, 'X');
    expect(host.required, isTrue);
    expect(host.note, isNull);
    expect(find.textContaining('incidencia logística'), findsOneWidget);
    await tester.enterText(find.widgetWithText(TextField, 'Motivo para usar un lote fuera de tu custodia *'), 'Prestado');
    expect(host.note, 'Prestado');
  });

  testWidgets('no preselecciona un lote vencido', (tester) async {
    final host = await _pump(tester, [_lot('V', '2026-12-19', vials: 2)]);
    expect(host.selected, isNull);
  });
}
