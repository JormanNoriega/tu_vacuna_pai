import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/auth/session_manager.dart';
import 'package:tu_vacuna_pai/core/network/api_client.dart';
import 'package:tu_vacuna_pai/features/inventory/presentation/inventory_controller.dart';
import 'package:tu_vacuna_pai/features/inventory/presentation/my_custody_page.dart';
import 'package:tu_vacuna_pai/features/inventory/presentation/my_liquidation_page.dart';

class _Controller extends InventoryController {
  _Controller()
    : super(
        sessionManager: SessionManager(const FlutterSecureStorage()),
        api: ApiClient(baseUrl: 'http://localhost'),
      );

  List<String> blockers = [];
  int? failStatus;
  bool failing = false;
  final bodies = <Map<String, dynamic>>[];
  String? resource;
  Map<String, dynamic>? detail;

  @override
  Future<void> loadMyCustody(String institution) async {
    myCustody = const [];
    myLiquidations = [
      {
        'id': 'q1',
        'number': 7,
        'status': 'CLOSED',
        'cutAt': '2026-12-20T15:00:00Z',
      },
    ];
    clearError();
  }

  @override
  Future<Map<String, dynamic>?> loadLiquidationSheet(
    String institution,
  ) async => {
    'blockers': blockers,
    'campaigns': [
      {'id': 'j1', 'name': 'Vereda Alta'},
    ],
    'lines': [
      {
        'custodyId': 'c1',
        'vaccineName': 'BCG',
        'lotNumber': 'L-1',
        'expiresOn': '2028-01-01',
        'multidose': false,
        'toReceiveVials': 0,
      },
      {
        'custodyId': 'c2',
        'vaccineName': 'Polio',
        'lotNumber': 'L-2',
        'expiresOn': '2028-01-01',
        'multidose': true,
        'toReceiveVials': 0,
      },
    ],
  };

  @override
  Future<Map<String, dynamic>?> loadMyLiquidation(
    String institution,
    String id,
  ) async => detail;

  @override
  Future<bool> post(
    String institution,
    String resource,
    Map<String, dynamic> body,
  ) async {
    this.resource = resource;
    bodies.add(Map.of(body));
    lastPostStatus = failStatus;
    return !failing;
  }
}

Future<void> _open(WidgetTester tester, Widget page) async {
  tester.view.physicalSize = const Size(1200, 3600);
  tester.view.devicePixelRatio = 2;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(MaterialApp(home: page));
  await tester.pumpAndSettle();
}

LiquidationCountPage _count(_Controller c, {PendingOperations? pending}) =>
    LiquidationCountPage(
      controller: c,
      institutionId: 'i',
      pendingOperations: pending,
    );

Future<void> _fill(WidgetTester tester, String key, String value) =>
    tester.enterText(find.byKey(Key(key)), value);

Future<void> _send(WidgetTester tester) async {
  await tester.tap(find.widgetWithText(FilledButton, 'Enviar conteo'));
  await tester.pumpAndSettle();
  final confirm = find.descendant(
    of: find.byType(AlertDialog),
    matching: find.text('Enviar conteo'),
  );
  if (confirm.evaluate().isNotEmpty) {
    await tester.tap(confirm);
    await tester.pumpAndSettle();
  }
}

void main() {
  testWidgets('envía todos los lotes; la evidencia solo en multidosis', (
    tester,
  ) async {
    final c = _Controller();
    await _open(tester, _count(c));
    await _send(tester);
    // Un lote sin contar no equivale a cero.
    expect(find.text('Indica cuántos hay, aunque sea 0.'), findsNWidgets(2));
    expect(c.bodies, isEmpty);

    await _fill(tester, 'c1-closedVials', '0');
    await _fill(tester, 'c2-closedVials', '3');
    await _fill(tester, 'c2-openVials', '1');
    await _send(tester);
    expect(c.resource, 'my-liquidations');
    expect(c.bodies.single['lines'], [
      {'custodyId': 'c1', 'closedVials': 0},
      {
        'custodyId': 'c2',
        'closedVials': 3,
        'openVials': 1,
        'exhaustedVials': 0,
        'discardedVials': 0,
        'discardedDoses': 0,
      },
    ]);
  });

  testWidgets('con registros sin sincronizar no permite contar', (
    tester,
  ) async {
    var pending = 2;
    final c = _Controller();
    await _open(tester, _count(c, pending: () async => pending));
    expect(
      find.textContaining('2 registros sin sincronizar'),
      findsOneWidget,
    );
    expect(find.text('Enviar conteo'), findsNothing);

    pending = 0;
    await tester.tap(find.text('Volver a comprobar'));
    await tester.pumpAndSettle();
    await _fill(tester, 'c1-closedVials', '1');
    await _fill(tester, 'c2-closedVials', '1');
    // Se registró una dosis sin conexión mientras se contaba.
    pending = 1;
    await _send(tester);
    expect(find.textContaining('1 registro sin sincronizar'), findsOneWidget);
    expect(c.bodies, isEmpty);
  });

  testWidgets('muestra por qué el servidor no permite contar', (tester) async {
    final c = _Controller()..blockers = ['Hay entregas anteriores sin adoptar'];
    await _open(tester, _count(c));
    expect(find.text('Hay entregas anteriores sin adoptar'), findsOneWidget);
    expect(find.text('Enviar conteo'), findsNothing);
  });

  testWidgets('sin respuesta reintenta el mismo conteo; un rechazo se corrige', (
    tester,
  ) async {
    final c = _Controller()..failing = true;
    await _open(tester, _count(c));
    await _fill(tester, 'c1-closedVials', '1');
    await _fill(tester, 'c2-closedVials', '1');
    await _send(tester);
    await tester.tap(find.text('Reintentar el mismo conteo'));
    await tester.pumpAndSettle();
    expect(c.bodies, hasLength(2));
    expect(c.bodies[1], c.bodies[0]);

    c.failStatus = 400;
    await tester.tap(find.text('Reintentar el mismo conteo'));
    await tester.pumpAndSettle();
    await _fill(tester, 'c1-closedVials', '2');
    await _send(tester);
    expect(c.bodies.last['id'], isNot(c.bodies.first['id']));
    expect((c.bodies.last['lines'] as List).first['closedVials'], 2);
  });

  testWidgets('Mi custodia ofrece contar y abre el resultado propio', (
    tester,
  ) async {
    final c = _Controller()
      ..detail = {
        'number': 7,
        'status': 'CLOSED',
        'cutAt': '2026-12-20T15:00:00Z',
        'finishedByName': 'Admin',
        'finishedAt': '2026-12-20T16:00:00Z',
        'pendingIncidents': 0,
        'doses': [
          {'vaccineName': 'BCG', 'lotNumber': 'L-1', 'consumed': 15},
        ],
        'lines': [
          {
            'vaccineName': 'BCG',
            'lotNumber': 'L-1',
            'opening': 4,
            'received': 20,
            'returned': 3,
            'consumed': 15,
            'expected': 6,
            'counted': 5,
            'difference': -1,
            'adjustments': [
              {'signedVials': -1, 'reason': 'BROKEN', 'note': 'Se cayó'},
            ],
          },
          {
            'vaccineName': 'Polio',
            'lotNumber': 'L-2',
            'counted': 3,
            'difference': null,
            'adjustments': [],
          },
        ],
      };
    await _open(
      tester,
      MyCustodyPage(controller: c, institutionId: 'i', online: true),
    );
    expect(find.text('Contar mi custodia'), findsOneWidget);
    await tester.tap(find.text('Liquidación N.º 7'));
    await tester.pumpAndSettle();
    expect(
      find.text('Esperado 6 · contaste 5 · diferencia −1'),
      findsOneWidget,
    );
    expect(
      find.text('Inicial 4 · Recibidos +20 · Devueltos −3 · Consumidos −15'),
      findsOneWidget,
    );
    expect(find.text('−1 Rotura o daño: Se cayó'), findsOneWidget);
    expect(find.textContaining('No conciliable'), findsOneWidget);
    expect(find.textContaining('15 con consumo'), findsOneWidget);
  });
}
