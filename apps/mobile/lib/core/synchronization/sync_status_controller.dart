import 'dart:async';

import 'package:flutter/foundation.dart';

import '../network/network_info.dart';

import 'sync_engine.dart';
import 'sync_operation.dart';
import 'sync_outbox.dart';
import 'sync_status.dart';

enum SyncConnectionState {
  checking,
  offline,
  online,
  unavailable,
  sessionRequired,
}

/// Proyeccion observable del estado de sincronizacion para la UI.
///
/// No es un estado del contrato: cuenta cambios sin confirmar (incluidos fallos
/// y cuarentenas) y observa ciclos manuales y automaticos del [SyncEngine].
class SyncStatusController extends ChangeNotifier {
  SyncStatusController({
    required this.outbox,
    required this.engine,
    this.networkInfo,
  }) {
    _syncing = engine.isRunning;
    engine.addListener(_onEngineChanged);
    _subscription = outbox.watchUnresolvedEntries().listen(_updateEntries);
    if (networkInfo != null) {
      _networkSubscription = networkInfo!.connectivityChanges.listen(
        _onNetworkChanged,
        onError: (Object _) {},
      );
      unawaited(_readNetwork());
    }
  }

  final SyncOutboxRepository outbox;
  final SyncEngine engine;
  final NetworkInfo? networkInfo;
  StreamSubscription<bool>? _networkSubscription;
  SyncConnectionState _connection = SyncConnectionState.checking;
  int _networkVersion = 0;
  int _cycleNetworkVersion = 0;
  DateTime? _lastSuccessfulSync;

  SyncConnectionState get connection => _connection;
  DateTime? get lastSuccessfulSync => _lastSuccessfulSync;

  Future<void> _readNetwork() async {
    final version = _networkVersion;
    try {
      final connected = await networkInfo!.isConnected;
      if (!_disposed && version == _networkVersion) {
        _onNetworkChanged(connected);
      }
    } catch (_) {
      // No afirmar conexión cuando no se pudo comprobar.
    }
  }

  void _onNetworkChanged(bool connected) {
    if (_disposed) return;
    _networkVersion++;
    if (!connected) {
      _connection = SyncConnectionState.offline;
    } else if (_connection != SyncConnectionState.online) {
      _connection = SyncConnectionState.checking;
    }
    notifyListeners();
  }

  int _pendingCount = 0;
  bool _syncing = false;
  SyncOutcome? _lastOutcome;
  List<OutboxEntry> _entries = const [];
  StreamSubscription<List<OutboxEntry>>? _subscription;
  Future<void>? _completion;
  bool _disposed = false;

  int get pendingCount => _pendingCount;
  bool get syncing => _syncing;
  SyncOutcome? get lastOutcome => _lastOutcome;
  bool get hasPending => _pendingCount > 0;
  List<OutboxEntry> get entries => _entries;

  Future<void> refresh() async {
    _updateEntries(await outbox.unresolvedEntries());
  }

  void _updateEntries(List<OutboxEntry> entries) {
    if (_disposed) return;
    _entries = List.unmodifiable(entries);
    _pendingCount = entries.length;
    notifyListeners();
  }

  void _onEngineChanged() {
    if (_disposed) return;
    if (engine.isRunning) {
      _cycleNetworkVersion = _networkVersion;
      _syncing = true;
      _lastOutcome = null;
      notifyListeners();
    } else {
      _completion = _finishCycle();
    }
  }

  Future<void> _finishCycle() async {
    final outcome = engine.lastOutcome;
    final version = _cycleNetworkVersion;
    await refresh();
    if (_disposed) return;
    // Un ciclo más reciente puede haber empezado mientras se consultaba la cola.
    if (engine.isRunning || !identical(outcome, engine.lastOutcome)) return;
    _lastOutcome = outcome;
    _syncing = engine.isRunning;
    if (outcome?.offline == true && version == _networkVersion) {
      _connection = SyncConnectionState.offline;
    } else if (version == _networkVersion) {
      if (outcome?.isSuccess == true) {
        _connection = SyncConnectionState.online;
        _lastSuccessfulSync = DateTime.now();
      } else if (outcome?.skipped == true || outcome?.sessionRequired == true) {
        _connection = SyncConnectionState.sessionRequired;
      } else if (outcome?.error != null) {
        _connection = SyncConnectionState.unavailable;
      }
    }
    notifyListeners();
  }

  /// Comprobantes aun por subir (para la bandeja de pendientes).
  Future<List<OutboxEntry>> pendingEntries() => outbox.unresolvedEntries();

  Future<SyncOutcome> syncNow() async {
    if (_syncing || engine.isRunning) return const SyncOutcome(skipped: true);
    final outcome = await engine.syncOnce();
    await _completion;
    return outcome;
  }

  /// Reencola comprobantes en estado de revision (fallidos o en cuarentena)
  /// para permitir un nuevo intento manual cuando el servidor vuelve a estar disponible.
  Future<SyncOutcome> retryFailed() async {
    final failed = await outbox.operationsByStatus(SyncOutboxStatus.failed);
    final quarantined = await outbox.operationsByStatus(
      SyncOutboxStatus.quarantined,
    );
    for (final entry in [...failed, ...quarantined]) {
      await outbox.requeue(entry.operation.operationId);
    }
    return syncNow();
  }

  @override
  void dispose() {
    _disposed = true;
    engine.removeListener(_onEngineChanged);
    unawaited(_subscription?.cancel());
    unawaited(_networkSubscription?.cancel());
    super.dispose();
  }
}
