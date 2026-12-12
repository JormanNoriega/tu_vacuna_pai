import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/features/dashboard/domain/entities/statistics_dashboard.dart';
import 'package:tu_vacuna_pai/features/dashboard/domain/repositories/statistics_repository.dart';
import 'package:tu_vacuna_pai/features/dashboard/presentation/statistics_controller.dart';
import 'package:tu_vacuna_pai/features/dashboard/presentation/widgets/admin_web_statistics_real_view.dart';

import '../admin/fake_admin_repository.dart';

void main() {
  testWidgets('la gráfica cabe con desplazamiento en una ventana estrecha', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(390, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final controller = StatisticsController(
      sessionManager: FakeSessionManager('token'),
      repository: _CachedStatistics(),
    );
    addTearDown(controller.dispose);
    await tester.pumpWidget(
      MaterialApp(
        home: AdminWebStatisticsRealView(
          institutionName: 'Centro de salud',
          offline: true,
          controller: controller,
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('Última consulta disponible'), findsOneWidget);
    final plot = find.byWidgetPredicate(
      (widget) =>
          widget is Scrollable && widget.axisDirection == AxisDirection.right,
    );
    expect(
      tester.state<ScrollableState>(plot).position.maxScrollExtent,
      greaterThan(0),
    );
    expect(tester.takeException(), isNull);
  });
}

class _CachedStatistics implements StatisticsRepository {
  @override
  Future<StatisticsDashboard?> local() async => StatisticsDashboard.fromJson({
    'status': {'source': 'cache'},
    'kpis': {'dosesApplied': 15, 'uniquePatients': 10},
    'doseSeries': [
      for (var day = 10; day <= 19; day++)
        {'label': '2026-12-$day', 'doses': day % 5},
    ],
  });

  @override
  Future<StatisticsDashboard> remote(
    String accessToken, {
    required DateTime from,
    required DateTime to,
    required String granularity,
  }) => throw StateError(
    'La consulta sin conexión debe usar los datos guardados.',
  );
}
