import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/auth/offline_access.dart';
import 'package:tu_vacuna_pai/core/auth/session_manager.dart';
import 'package:tu_vacuna_pai/features/auth/domain/entities/auth_user.dart';
import 'package:tu_vacuna_pai/features/auth/domain/entities/session_restore_result.dart';
import 'package:tu_vacuna_pai/features/catalogs/domain/entities/catalog_entities.dart';
import 'package:tu_vacuna_pai/features/catalogs/domain/repositories/catalog_repository.dart';
import 'package:tu_vacuna_pai/features/catalogs/domain/use_cases/catalog_use_cases.dart';
import 'package:tu_vacuna_pai/features/catalogs/presentation/catalog_controller.dart';
import 'package:tu_vacuna_pai/features/catalogs/presentation/widgets/admin_web_catalog_view.dart';

class _Repository implements CatalogRepository {
  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _Controller extends CatalogController {
  _Controller(CatalogRepository repository)
    : super(
        sessionManager: SessionManager(const FlutterSecureStorage()),
        repository: repository,
        listVaccines: ListVaccines(repository),
        saveVaccine: SaveVaccine(repository),
        toggle: ToggleInstitutionVaccine(repository),
        listAvailableVaccines: ListAvailableInstitutionVaccines(repository),
      );

  @override
  List<Vaccine> get filteredVaccines => const [
    Vaccine(
      id: 'v',
      name: 'Vacuna de prueba',
      code: 'V',
      category: 'PAI',
      maxDoses: 1,
      active: true,
      version: 1,
    ),
  ];
}

void main() {
  for (final online in [true, false]) {
    testWidgets('catálogo no confirma cambios locales, online=$online', (
      tester,
    ) async {
      tester.view.physicalSize = const Size(1440, 1000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      final controller = _Controller(_Repository());
      addTearDown(controller.dispose);
      var toggles = 0;
      final user = AuthUser(
        id: 'u',
        email: 'u@example.test',
        name: 'Usuario',
        institution: const InstitutionProfile(
          id: 'i',
          code: 'I',
          name: 'Institución',
        ),
        roles: const ['ADMIN_INSTITUTION'],
        permissions: const ['CATALOG_CONFIG_WRITE'],
        offlineWindowHours: 72,
        lastOnlineValidation: DateTime.now(),
      );
      await tester.pumpWidget(
        MaterialApp(
          home: AdminWebCatalogView(
            user: user,
            controller: controller,
            offline: OfflineAccess(
              status: online
                  ? SessionStatus.signedIn
                  : SessionStatus.offlineAuthorized,
              permissions: user.permissions,
            ),
            onRefresh: () async {},
            onConfigureVaccine: (_) {},
            onToggleVaccine: (_) => toggles++,
            onEnableAvailable: (_) {},
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('—'), findsOneWidget);
      final toggle = find.byTooltip('Deshabilitar vacuna');
      await tester.tap(toggle);
      await tester.pumpAndSettle();
      expect(toggles, online ? 1 : 0);
      // Un callback sin confirmación no altera el estado visible.
      expect(find.text('Habilitada'), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  }
}
