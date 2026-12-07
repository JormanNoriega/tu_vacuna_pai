import 'package:connectivity_plus/connectivity_plus.dart';

/// Abstraccion de conectividad para no acoplar la logica a connectivity_plus.
abstract interface class NetworkInfo {
  /// True si hay alguna conexion de red disponible.
  Future<bool> get isConnected;

  /// Red disponible, no prueba de acceso al servidor. Actualiza el estado
  /// visual y dispara sincronización; no autoriza operaciones clínicas.
  Stream<bool> get connectivityChanges;
}

class ConnectivityNetworkInfo implements NetworkInfo {
  ConnectivityNetworkInfo([Connectivity? connectivity])
    : _connectivity = connectivity ?? Connectivity();

  final Connectivity _connectivity;

  @override
  Future<bool> get isConnected async {
    final results = await _connectivity.checkConnectivity();
    return results.any((result) => result != ConnectivityResult.none);
  }

  @override
  Stream<bool> get connectivityChanges =>
      _connectivity.onConnectivityChanged.map(
        (results) => results.any((result) => result != ConnectivityResult.none),
      );
}
