import 'dart:convert';

import '../../../core/network/api_client.dart';
import '../../../core/storage/app_database.dart';
import '../../../core/utils/uuid.dart';

class ClinicalLot {
  const ClinicalLot({
    required this.id, required this.vaccineId, required this.lotNumber,
    required this.manufacturer, required this.expiresOn,
    this.provisional = false, this.custodyVials,
  });
  final String id;
  final String vaccineId;
  final String lotNumber;
  final String manufacturer;
  final String expiresOn;
  final bool provisional;

  /// Frascos cerrados en la custodia propia según la última copia descargada; `null` si el lote no
  /// está en su custodia. Es solo una ayuda de selección, no una cuota: el servidor decide el consumo.
  final int? custodyVials;

  bool get inCustody => (custodyVials ?? 0) > 0;

  /// Vencido para el día [day] (fecha local), sin hora.
  bool expiredOn(DateTime day) =>
      DateTime(day.year, day.month, day.day).isAfter(DateTime.parse(expiresOn));

  ClinicalLot withCustody(int? vials) => ClinicalLot(id: id, vaccineId: vaccineId,
    lotNumber: lotNumber, manufacturer: manufacturer, expiresOn: expiresOn,
    provisional: provisional, custodyVials: vials);

  Map<String, dynamic> toJson() => {
    'id': id, 'vaccineId': vaccineId, 'lotNumber': lotNumber,
    'manufacturer': manufacturer, 'expiresOn': expiresOn,
    'provisional': provisional,
  };

  factory ClinicalLot.fromJson(Map<String, dynamic> json) => ClinicalLot(
    id: json['id'] as String, vaccineId: json['vaccineId'] as String,
    lotNumber: json['lotNumber'] as String,
    manufacturer: json['manufacturer'] as String,
    expiresOn: json['expiresOn'] as String,
    provisional: json['provisional'] == true,
  );
}

/// Snapshot de inventario y declaraciones provisionales aislados por usuario.
/// Consultar/crear aqui nunca requiere acceso a red.
class ClinicalLotRepository {
  ClinicalLotRepository(this.database, this.api);
  final AppDatabase database;
  final ApiClient api;

  Future<String> _key() async {
    final user = await database.currentUserProfile();
    if (user == null) throw StateError('No hay perfil local.');
    return 'clinical_lots:${user.institutionId}:${user.id}';
  }

  Future<List<ClinicalLot>> _read(String key) async {
    final raw = await database.syncMetadataValue(key);
    return raw == null ? [] : (jsonDecode(raw) as List)
        .map((item) => ClinicalLot.fromJson(item as Map<String, dynamic>)).toList();
  }

  /// Lotes de la vacuna: primero los de la custodia propia, cada grupo por vencimiento (FEFO).
  Future<List<ClinicalLot>> forVaccine(String vaccineId) async {
    final key = await _key();
    final custody = await _custody(key);
    final lots = [...await _read(key), ...await _read('$key:provisional')]
        .where((lot) => lot.vaccineId == vaccineId)
        .map((lot) => lot.provisional ? lot : lot.withCustody(custody[lot.id]))
        .toList();
    return lots..sort((a, b) {
      if (a.inCustody != b.inCustody) return a.inCustody ? -1 : 1;
      return a.expiresOn.compareTo(b.expiresOn);
    });
  }

  /// Lote sugerido: el de la custodia propia que vence primero y no está vencido el [day]. Si dos
  /// lotes distintos vencen ese mismo día, no se elige a ciegas: devuelve `null`.
  static ClinicalLot? suggest(List<ClinicalLot> lots, DateTime day) {
    final usable = lots.where((lot) => lot.inCustody && !lot.expiredOn(day)).toList()
      ..sort((a, b) => a.expiresOn.compareTo(b.expiresOn));
    if (usable.isEmpty) return null;
    if (usable.length > 1 && usable[1].expiresOn == usable.first.expiresOn) return null;
    return usable.first;
  }

  /// Hay lotes de esta vacuna en la custodia propia (para pedir motivo al usar otro).
  static bool hasCustody(List<ClinicalLot> lots) => lots.any((lot) => lot.inCustody);

  Future<Map<String, int>> _custody(String key) async {
    final raw = await database.syncMetadataValue('$key:custody');
    if (raw == null) return const {};
    return (jsonDecode(raw) as Map<String, dynamic>).map((k, v) => MapEntry(k, v as int));
  }

  Future<ClinicalLot> declare({
    required String vaccineId, required String lotNumber,
    required String manufacturer, required String expiresOn,
  }) => database.transaction(() async {
    final key = await _key();
    final lots = await forVaccine(vaccineId);
    for (final lot in lots) {
      if (lot.lotNumber.trim().toLowerCase() == lotNumber.trim().toLowerCase() &&
          lot.manufacturer.trim().toLowerCase() == manufacturer.trim().toLowerCase()) {
        if (lot.expiresOn != expiresOn) {
          throw StateError('El lote ya existe con otra fecha de vencimiento.');
        }
        return lot;
      }
    }
    final lot = ClinicalLot(
      id: uuidV4(), vaccineId: vaccineId, lotNumber: lotNumber.trim(),
      manufacturer: manufacturer.trim(), expiresOn: expiresOn, provisional: true,
    );
    final provisional = await _read('$key:provisional');
    await database.setSyncMetadata('$key:provisional',
      jsonEncode([...provisional, lot].map((e) => e.toJson()).toList()));
    return lot;
  });

  Future<void> refresh(String token) async {
    final user = await database.currentUserProfile();
    if (user == null || !(jsonDecode(user.permissions) as List).contains('ATTENTION_CREATE')) return;
    final key = await _key();
    final rows = await api.inventoryList(token, user.institutionId, 'clinical-lots');
    // Validar antes de reemplazar la ultima copia util.
    final lots = rows.map(ClinicalLot.fromJson).toList();
    if (key != await _key()) return;
    await database.setSyncMetadata(key, jsonEncode(lots.map((e) => e.toJson()).toList()));
    await _refreshCustody(token, user.institutionId, key);
  }

  /// Copia de «Mi custodia» (lote → frascos cerrados). Si falla se conserva la anterior: la
  /// preselección es una ayuda, y sin ella el vacunador sigue eligiendo el lote a mano.
  Future<void> _refreshCustody(String token, String institutionId, String key) async {
    try {
      final rows = await api.inventoryList(token, institutionId, 'my-custody');
      final held = <String, int>{
        for (final row in rows)
          if (((row['heldVials'] as num?) ?? 0) > 0) row['lotId'] as String: (row['heldVials'] as num).toInt(),
      };
      if (key != await _key()) return;
      await database.setSyncMetadata('$key:custody', jsonEncode(held));
    } catch (_) {
      // Sin custodia descargada: se mantiene la última copia.
    }
  }
}
