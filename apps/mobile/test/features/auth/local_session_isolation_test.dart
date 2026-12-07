import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/core/storage/app_database.dart';
import 'package:tu_vacuna_pai/features/auth/data/local_session_store.dart';
import 'package:tu_vacuna_pai/features/auth/domain/entities/auth_user.dart';

void main() {
  test(
    'cerrar sesión no permite que otra cuenta use la base clínica',
    () async {
      final database = AppDatabase(NativeDatabase.memory());
      addTearDown(database.close);
      final store = LocalSessionStore(database);
      AuthUser user(String id, String institution) => AuthUser(
        id: id,
        name: 'Usuario',
        email: '$id@example.com',
        institution: InstitutionProfile(
          id: institution,
          code: 'C',
          name: 'IPS',
        ),
        roles: const [],
        permissions: const [],
        offlineWindowHours: 72,
        lastOnlineValidation: DateTime.utc(2026),
      );

      await store.saveProfile(user('a', 'ips'));
      await store.clearProfile();
      await expectLater(store.saveProfile(user('b', 'ips')), throwsStateError);
      await expectLater(store.saveProfile(user('a', 'otra')), throwsStateError);
      expect(await store.loadProfile(), isNull);
      await store.saveProfile(user('a', 'ips'));
      expect((await store.loadProfile())!.id, 'a');
    },
  );
}
