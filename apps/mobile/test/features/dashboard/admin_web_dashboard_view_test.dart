import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/features/dashboard/presentation/widgets/admin_web_dashboard_view.dart';

void main() {
  for (final width in [390.0, 1200.0, 1600.0]) {
    testWidgets('panel sin datos confirmados se adapta a $width', (tester) async {
      tester.view.physicalSize = Size(width, 1000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      await tester.pumpWidget(
        MaterialApp(
          home: AdminWebDashboardView(
            userName: 'Administración',
            institutionName: 'Centro de salud',
            institutionId: 'centro',
            onRefresh: () async {},
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Sin verificar'), findsOneWidget);
      expect(find.text('En Línea'), findsNothing);
      expect(find.text('—'), findsAtLeastNWidgets(2));
      expect(tester.takeException(), isNull);
    });
  }
}
