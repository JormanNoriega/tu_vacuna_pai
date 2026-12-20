import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/auth/session_manager.dart';
import 'package:tu_vacuna_pai/core/network/api_client.dart';
import 'package:tu_vacuna_pai/features/auth/domain/entities/auth_user.dart';
import 'package:tu_vacuna_pai/features/auth/domain/entities/session_restore_result.dart';
import 'package:tu_vacuna_pai/features/dashboard/presentation/pages/dashboard_page.dart';
import 'package:tu_vacuna_pai/features/geography/geography_controller.dart';

AuthUser user(List<String> roles) => AuthUser(
  id: 'user', email: 'u@example.test', name: 'Usuario',
  institution: const InstitutionProfile(id: 'i', code: 'i', name: 'Institución'),
  roles: roles, permissions: const ['ATTENTION_READ'],
  offlineWindowHours: 72, lastOnlineValidation: DateTime.now(),
);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  // Sin vistas de escritorio: tablets en horizontal usan el mismo diseño móvil.
  for (final width in [390.0, 1280.0]) {
    testWidgets('acceso institucional en ancho $width', (tester) async {
      await tester.binding.setSurfaceSize(Size(width, 850));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      final controller = GeographyController(
        api: ApiClient(baseUrl: 'https://example.test/api/v1'),
        sessionManager: SessionManager(const FlutterSecureStorage()),
      );
      await tester.pumpWidget(MaterialApp(home: DashboardPage(
        user: user(['ADMIN_INSTITUTION']), onSignOut: () {},
        geographyController: controller, sessionStatus: SessionStatus.offlineAuthorized,
      )));
      await tester.pumpAndSettle();
      await tester.tap(find.byTooltip('Visor geográfico'));
      await tester.pumpAndSettle();
      expect(find.text('El visor requiere una sesión y conexión en línea.'), findsOneWidget);
    });
  }

  for (final roles in [
    ['VACCINATOR'],
    ['ADMIN_INSTITUTION', 'VACCINATOR'],
    ['SUPER_ADMIN', 'ADMIN_INSTITUTION'],
  ]) {
    testWidgets('oculta acceso para $roles', (tester) async {
      await tester.pumpWidget(MaterialApp(home: DashboardPage(
        user: user(roles), onSignOut: () {},
        geographyController: GeographyController(
          api: ApiClient(baseUrl: 'https://example.test/api/v1'),
          sessionManager: SessionManager(const FlutterSecureStorage()),
        ),
      )));
      await tester.pump();
      expect(find.byTooltip('Visor geográfico'), findsNothing);
    });
  }
}
