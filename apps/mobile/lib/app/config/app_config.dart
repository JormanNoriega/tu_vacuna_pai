import 'package:flutter/foundation.dart';

/// Configuracion de la aplicacion a partir de variables de compilacion.
///
/// Se inyectan con `--dart-define`:
///   flutter run --dart-define=SUPABASE_URL=... --dart-define=SUPABASE_PUBLISHABLE_KEY=...
///               --dart-define=API_BASE_URL=...
///
/// Desarrollo: flutter run --dart-define-from-file=.env
/// El archivo .env es local y no se versiona.
abstract final class AppConfig {
  static const String supabaseUrl = String.fromEnvironment(
    'SUPABASE_URL',
  );

  /// Clave publica de Supabase (publishable key, formato `sb_publishable_...`).
  /// No es secreta, pero se inyecta en compilacion para no versionarla como
  /// constante del codigo fuente. El valor por defecto corresponde al proyecto
  /// de desarrollo y se usa cuando no se pasa `--dart-define`.
  static const String supabasePublishableKey = String.fromEnvironment(
    'SUPABASE_PUBLISHABLE_KEY',
  );

  /// URL base del API. En Android emulador se traduce `localhost` a `10.0.2.2`.
  /// `API_BASE_URL` permite cambiar el destino en cualquier modo de compilacion.
  static String get apiBaseUrl {
    final configured = const String.fromEnvironment(
      'API_BASE_URL',
      defaultValue: 'http://localhost:8080/api/v1',
    );

    if (!kIsWeb && defaultTargetPlatform == TargetPlatform.android) {
      return configured.replaceFirst('localhost', '10.0.2.2');
    }
    return configured;
  }
}
