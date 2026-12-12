import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/features/dashboard/presentation/widgets/admin_parameters_card.dart';

void main() {
  testWidgets('datos no disponibles no se presentan como cero ni como metas', (
    tester,
  ) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: AdminParametersCard(institutionName: 'Institución'),
        ),
      ),
    );
    expect(find.text('—'), findsNWidgets(3));
    expect(find.textContaining('500'), findsNothing);
    expect(find.text('Operativo'), findsNothing);
    expect(tester.takeException(), isNull);
  });
}
