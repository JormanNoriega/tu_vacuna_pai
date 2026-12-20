import 'dart:async';

import 'package:flutter/widgets.dart';

import '../network/network_info.dart';
import 'sync_engine.dart';
import 'sync_operation.dart';
import 'sync_status.dart';

/// Dispara el [SyncEngine] por reconexion, por intervalo y bajo demanda.
///
/// No autoriza operaciones: solo decide *cuando* intentar sincronizar. El
/// engine ignora los ciclos solapados.
class SyncScheduler with WidgetsBindingObserver {
  SyncScheduler({
    required this.engine,
    required this.networkInfo,
    this.interval = const Duration(seconds: 30),
    this.onAfterSync,
  });

  final SyncEngine engine;
  final NetworkInfo networkInfo;
  final Duration interval;

  /// Callback opcional tras cada ciclo (exito o error). Sirve para refrescar la
  /// proyeccion de estado en la UI ([SyncStatusController.refresh]).
  final Future<void> Function()? onAfterSync;

  StreamSubscription<bool>? _connectivitySubscription;
  StreamSubscription<List<OutboxEntry>>? _outboxSubscription;
  final Set<String> _knownOperations = {};
  Timer? _timer;
  bool _started = false;
  bool _running = false;
  bool _rerun = false;

  Future<void> _run() async {
    if (!_started) return;
    if (_running) {
      _rerun = true;
      return;
    }
    _running = true;
    try {
      do {
        _rerun = false;
        if (await networkInfo.isConnected && _started) {
          await engine.syncOnce();
          await onAfterSync?.call();
        }
      } while (_started && _rerun);
    } catch (_) {
      // Un fallo del plugin o del refresco no detiene el siguiente intento.
    } finally {
      _running = false;
    }
  }

  void start() {
    if (_started) return;
    _started = true;
    WidgetsBinding.instance.addObserver(this);
    _connectivitySubscription = networkInfo.connectivityChanges.listen(
      (connected) {
        if (connected) unawaited(_run());
      },
      onError: (Object _) {
        // El intervalo y el retorno a primer plano siguen comprobando la red.
      },
    );
    // Solo las operaciones nuevas disparan un ciclo: los cambios de estado
    // de una operación existente no deben crear un bucle de reintentos.
    _outboxSubscription = engine.outbox.watchUnresolvedEntries().listen(
      (entries) {
        final ids = entries.map((entry) => entry.operation.operationId).toSet();
        final hasNewPending = entries.any(
          (entry) =>
              entry.status == SyncOutboxStatus.pending &&
              !_knownOperations.contains(entry.operation.operationId),
        );
        _knownOperations
          ..clear()
          ..addAll(ids);
        if (hasNewPending) unawaited(_run());
      },
      onError: (Object _) {},
    );
    _timer = Timer.periodic(interval, (_) => unawaited(_run()));
    unawaited(_run());
  }

  Future<SyncOutcome> trigger() => engine.syncOnce();

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && _started) unawaited(_run());
  }

  Future<void> dispose() async {
    _started = false;
    await _connectivitySubscription?.cancel();
    _connectivitySubscription = null;
    await _outboxSubscription?.cancel();
    _outboxSubscription = null;
    _knownOperations.clear();
    _timer?.cancel();
    _timer = null;
    _started = false;
    WidgetsBinding.instance.removeObserver(this);
  }
}
