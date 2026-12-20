import 'dart:async';
import 'dart:convert';

import 'package:drift/native.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:tu_vacuna_pai/core/network/api_client.dart';
import 'package:tu_vacuna_pai/core/network/network_info.dart';
import 'package:tu_vacuna_pai/core/storage/app_database.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_engine.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_operation.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_outbox.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_status.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_status_controller.dart';
import 'package:tu_vacuna_pai/core/synchronization/sync_scheduler.dart';

import '../../features/admin/fake_admin_repository.dart';

class _Network implements NetworkInfo {
  bool connected = false;
  final changes = StreamController<bool>.broadcast(sync: true);
  @override
  Future<bool> get isConnected async => connected;
  @override
  Stream<bool> get connectivityChanges => changes.stream;
  void emit(bool value) {
    connected = value;
    changes.add(value);
  }
}

class _CountingEngine extends SyncEngine {
  _CountingEngine(AppDatabase db, SyncOutboxRepository outbox)
    : super(
        apiClient: ApiClient(baseUrl: 'http://unused.test'),
        database: db,
        outbox: outbox,
        sessionManager: FakeSessionManager('token'),
      );
  int calls = 0;
  Completer<void>? wait;
  @override
  Future<SyncOutcome> syncOnce() async {
    calls++;
    await wait?.future;
    return const SyncOutcome();
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('un resultado sin conexión o sin sesión no es exitoso', () {
    expect(const SyncOutcome(offline: true).isSuccess, isFalse);
    expect(const SyncOutcome(sessionRequired: true).isSuccess, isFalse);
    expect(const SyncOutcome().isSuccess, isTrue);
  });
  late AppDatabase db;
  late SyncOutboxRepository outbox;

  setUp(() {
    db = AppDatabase(NativeDatabase.memory());
    outbox = SyncOutboxRepository(db);
  });
  tearDown(() => db.close());

  Future<void> enqueue() => outbox.enqueue(
    const SyncOperation(
      operationId: 'op-1',
      commandType: SyncCommandType.createPatient,
      aggregateId: 'patient-1',
      payload: {},
    ),
  );

  SyncEngine engine(MockClient client, {NetworkInfo? network}) => SyncEngine(
    networkInfo: network,
    apiClient: ApiClient(baseUrl: 'http://api.test', httpClient: client),
    outbox: outbox,
    database: db,
    sessionManager: FakeSessionManager('token'),
  );

  test('un cambio nuevo activa sincronización sin esperar el intervalo', () async {
    final network = _Network()..connected = true;
    final sync = _CountingEngine(db, outbox);
    final first = Completer<void>();
    final second = Completer<void>();
    final scheduler = SyncScheduler(
      engine: sync,
      networkInfo: network,
      interval: const Duration(hours: 1),
      onAfterSync: () async {
        if (!first.isCompleted) {
          first.complete();
        } else if (!second.isCompleted) {
          second.complete();
        }
      },
    );
    scheduler.start();
    await first.future;
    await enqueue();
    await second.future.timeout(const Duration(seconds: 5));
    expect(sync.calls, 2);
    await scheduler.dispose();
    sync.dispose();
    await network.changes.close();
  });

  test(
    'comprueba por intervalo y al volver; deja de intentar al disponer',
    () async {
      final network = _Network()..connected = true;
      final sync = _CountingEngine(db, outbox);
      var completed = Completer<void>();
      final scheduler = SyncScheduler(
        engine: sync,
        networkInfo: network,
        interval: const Duration(milliseconds: 20),
        onAfterSync: () async {
          if (!completed.isCompleted) completed.complete();
        },
      );
      scheduler.start();
      await completed.future;
      expect(sync.calls, 1);
      completed = Completer<void>();
      await completed.future;
      expect(sync.calls, 2);
      completed = Completer<void>();
      scheduler.didChangeAppLifecycleState(AppLifecycleState.resumed);
      await completed.future;
      expect(sync.calls, 3);
      network.emit(false);
      await Future<void>.delayed(const Duration(milliseconds: 50));
      expect(sync.calls, 3);
      await scheduler.dispose();
      network.emit(true);
      await Future<void>.delayed(const Duration(milliseconds: 50));
      expect(sync.calls, 3);
      sync.dispose();
      await network.changes.close();
    },
  );

  test(
    'reconexión durante un intento no se pierde ni crea envíos paralelos',
    () async {
      final network = _Network()..connected = true;
      final sync = _CountingEngine(db, outbox)..wait = Completer<void>();
      final scheduler = SyncScheduler(engine: sync, networkInfo: network);
      scheduler.start();
      await Future<void>.delayed(Duration.zero);
      network.emit(false);
      network.emit(true);
      network.emit(true);
      await Future<void>.delayed(Duration.zero);
      expect(sync.calls, 1);
      sync.wait!.complete();
      await Future<void>.delayed(Duration.zero);
      expect(sync.calls, 2);
      await scheduler.dispose();
      sync.dispose();
      await network.changes.close();
    },
  );

  test(
    'sin red conserva pendientes y no consume reintentos ni hace HTTP',
    () async {
      final network = _Network();
      var requests = 0;
      await enqueue();
      final sync = engine(
        MockClient((_) async {
          requests++;
          return http.Response('{}', 200);
        }),
        network: network,
      );
      final controller = SyncStatusController(
        outbox: outbox,
        engine: sync,
        networkInfo: network,
      );
      await controller.syncNow();
      expect(requests, 0);
      expect(controller.connection, SyncConnectionState.offline);
      expect(controller.pendingCount, 1);
      expect(controller.entries.single.retryCount, 0);
      expect(controller.entries.single.status, SyncOutboxStatus.pending);
      controller.dispose();
      sync.dispose();
      await network.changes.close();
    },
  );

  test(
    'al recuperar red sincroniza automáticamente sin reiniciar la app',
    () async {
      final network = _Network();
      await enqueue();
      final sync = engine(
        MockClient(
          (request) async => http.Response(
            jsonEncode(
              request.url.path.endsWith('/sync/push')
                  ? {
                      'accepted': ['op-1'],
                      'rejected': [],
                    }
                  : {'operations': []},
            ),
            200,
          ),
        ),
        network: network,
      );
      final controller = SyncStatusController(
        outbox: outbox,
        engine: sync,
        networkInfo: network,
      );
      await controller.refresh();
      final completed = Completer<void>();
      final scheduler = SyncScheduler(
        engine: sync,
        networkInfo: network,
        onAfterSync: () async {
          await controller.refresh();
          if (!completed.isCompleted) completed.complete();
        },
      );
      scheduler.start();
      network.emit(true);
      await completed.future.timeout(const Duration(seconds: 5));
      expect(controller.pendingCount, 0);
      expect(controller.connection, SyncConnectionState.online);
      expect(controller.lastSuccessfulSync, isNotNull);
      await scheduler.dispose();
      controller.dispose();
      sync.dispose();
      await network.changes.close();
    },
  );

  test(
    'respuesta tardía no oculta una pérdida de red durante el envío',
    () async {
      final network = _Network()..connected = true;
      final response = Completer<http.Response>();
      final requested = Completer<void>();
      final sync = engine(
        MockClient((_) {
          requested.complete();
          return response.future;
        }),
        network: network,
      );
      final controller = SyncStatusController(
        outbox: outbox,
        engine: sync,
        networkInfo: network,
      );
      await controller.refresh();
      final cycle = controller.syncNow();
      await requested.future;
      network.emit(false);
      response.complete(http.Response(jsonEncode({'operations': []}), 200));
      await cycle;
      expect(controller.connection, SyncConnectionState.offline);
      controller.dispose();
      sync.dispose();
      await network.changes.close();
    },
  );

  test('detecta recuperación del servidor aunque no cambie el wifi', () async {
    final network = _Network()..connected = true;
    var available = false;
    final sync = engine(
      MockClient(
        (_) async => available
            ? http.Response(jsonEncode({'operations': []}), 200)
            : http.Response('No disponible', 503),
      ),
      network: network,
    );
    final controller = SyncStatusController(
      outbox: outbox,
      engine: sync,
      networkInfo: network,
    );
    await controller.refresh();
    await controller.syncNow();
    expect(controller.connection, SyncConnectionState.unavailable);
    available = true;
    await controller.syncNow();
    expect(controller.connection, SyncConnectionState.online);
    controller.dispose();
    sync.dispose();
    await network.changes.close();
  });

  test(
    'observa los envíos automáticos y refleja las confirmaciones del servidor',
    () async {
      await enqueue();
      final push = Completer<http.Response>();
      final sync = engine(
        MockClient((request) async {
          if (request.url.path.endsWith('/sync/push')) return push.future;
          return http.Response(jsonEncode({'operations': []}), 200);
        }),
      );
      final controller = SyncStatusController(outbox: outbox, engine: sync);
      await controller.refresh();
      final idle = Completer<void>();
      final processing = Completer<void>();
      controller.addListener(() {
        if (controller.entries.any(
              (entry) => entry.status == SyncOutboxStatus.processing,
            ) &&
            !processing.isCompleted) {
          processing.complete();
        }
        if (!controller.syncing &&
            controller.lastOutcome != null &&
            !idle.isCompleted) {
          idle.complete();
        }
      });
      final cycle = sync
          .syncOnce(); // El scheduler llama al engine directamente.
      expect(controller.syncing, isTrue);
      expect(controller.pendingCount, 1);
      await processing.future;

      push.complete(
        http.Response(
          jsonEncode({
            'accepted': ['op-1'],
            'rejected': [],
          }),
          200,
        ),
      );
      await cycle;
      await idle.future;
      expect(controller.syncing, isFalse);
      expect(controller.pendingCount, 0);
      expect(controller.lastOutcome!.pushed, 1);
      controller.dispose();
      sync.dispose();
    },
  );

  test(
    'los rechazos siguen visibles y no aparentan estar sincronizados',
    () async {
      await enqueue();
      final sync = engine(
        MockClient((request) async {
          if (request.url.path.endsWith('/sync/push')) {
            return http.Response(
              jsonEncode({
                'accepted': [],
                'rejected': [
                  {'operationId': 'op-1', 'reason': 'PERMISSION_DENIED'},
                ],
              }),
              200,
            );
          }
          return http.Response(jsonEncode({'operations': []}), 200);
        }),
      );
      final controller = SyncStatusController(outbox: outbox, engine: sync);
      await controller.syncNow();
      expect(controller.hasPending, isTrue);
      expect(controller.pendingCount, 1);
      expect(controller.entries.single.status, SyncOutboxStatus.quarantined);
      controller.dispose();
      sync.dispose();
    },
  );

  test(
    'un fallo de transporte conserva los pendientes aunque el pull funcione',
    () async {
      await enqueue();
      final sync = engine(
        MockClient((request) async {
          if (request.url.path.endsWith('/sync/push')) {
            return http.Response('Servidor no disponible', 503);
          }
          return http.Response(jsonEncode({'operations': []}), 200);
        }),
      );
      final controller = SyncStatusController(outbox: outbox, engine: sync);
      await controller.syncNow();
      expect(controller.pendingCount, 1);
      expect(controller.entries.single.status, SyncOutboxStatus.pending);
      expect(controller.syncing, isFalse);
      controller.dispose();
      sync.dispose();
    },
  );
}
