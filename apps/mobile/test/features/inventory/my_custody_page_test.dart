import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/auth/session_manager.dart';
import 'package:tu_vacuna_pai/core/network/api_client.dart';
import 'package:tu_vacuna_pai/features/inventory/presentation/inventory_controller.dart';
import 'package:tu_vacuna_pai/features/inventory/presentation/my_custody_page.dart';

class _FakeController extends InventoryController {
  _FakeController(this.data)
    : super(
        sessionManager: SessionManager(const FlutterSecureStorage()),
        api: ApiClient(baseUrl: 'http://localhost'),
      );
  final List<Map<String, dynamic>> data;
  int loads = 0;

  @override
  Future<void> loadMyCustody(String institution) async {
    loads++;
    myCustody = data;
    clearError();
  }

  @override
  Future<List<Map<String, dynamic>>?> loadMyCustodyMovements(
    String institution,
    String custodyId,
  ) async => [
    {
      'id': 'm1',
      'kind': 'RECEIPT_IN',
      'signedVials': 5,
      'balanceAfter': 5,
      'recordedAt': '2026-12-20T10:00:00Z',
    },
    {
      'id': 'm2',
      'kind': 'RETURN_OUT',
      'signedVials': -2,
      'balanceAfter': 3,
      'recordedAt': '2026-12-20T11:00:00Z',
    },
  ];
}

Map<String, dynamic> _custody({bool complete = true, int held = 3}) => {
  'id': 'c1',
  'vaccineName': 'Pentavalente',
  'lotNumber': 'L-77',
  'expiresOn': '2028-01-01',
  'dosesPerVial': 1,
  'heldVials': held,
  'returnsInTransitVials': 2,
  'inTransitToVaccinatorVials': 0,
  'unadoptedAssignments': complete ? 0 : 1,
  'complete': complete,
};

Future<void> _pump(
  WidgetTester tester,
  InventoryController controller, {
  bool online = true,
}) async {
  await tester.pumpWidget(
    MaterialApp(
      home: MyCustodyPage(
        controller: controller,
        institutionId: 'inst',
        online: online,
      ),
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('muestra el saldo por lote y las devoluciones en camino', (
    tester,
  ) async {
    await _pump(tester, _FakeController([_custody()]));
    expect(find.text('Pentavalente'), findsOneWidget);
    expect(find.text('3 frascos'), findsOneWidget);
    expect(
      find.textContaining('2 devueltos en camino al depósito'),
      findsOneWidget,
    );
    expect(
      find.textContaining('Tienes 3 frascos cerrados registrados'),
      findsOneWidget,
    );
  });

  testWidgets(
    'una custodia con historia sin adoptar se presenta incompleta, no en cero',
    (tester) async {
      await _pump(
        tester,
        _FakeController([_custody(complete: false, held: 0)]),
      );
      expect(find.textContaining('saldo está incompleto'), findsOneWidget);
      expect(
        find.textContaining('1 entregas anteriores sin revisar'),
        findsOneWidget,
      );
    },
  );

  testWidgets('abre el libro de la custodia en solo lectura', (tester) async {
    await _pump(tester, _FakeController([_custody()]));
    await tester.tap(find.text('Pentavalente'));
    await tester.pumpAndSettle();
    expect(find.text('Recepción'), findsOneWidget);
    expect(find.text('Devolución declarada'), findsOneWidget);
    expect(find.text('-2 → 3'), findsOneWidget);
  });

  testWidgets('sin conexión no consulta', (tester) async {
    final controller = _FakeController([_custody()]);
    await _pump(tester, controller, online: false);
    expect(controller.loads, 0);
    expect(find.textContaining('Sin conexión'), findsOneWidget);
  });
}
