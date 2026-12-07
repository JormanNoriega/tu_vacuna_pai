import 'dart:convert';

import '../../../core/network/api_client.dart';
import '../../../core/storage/app_database.dart';
import '../../../core/utils/uuid.dart';

class ClinicalLot {
  const ClinicalLot({
    required this.id, required this.vaccineId, required this.lotNumber,
    required this.manufacturer, required this.expiresOn,
    this.provisional = false,
  });
  final String id;
  final String vaccineId;
  final String lotNumber;
  final String manufacturer;
  final String expiresOn;
  final bool provisional;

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

  Future<List<ClinicalLot>> forVaccine(String vaccineId) async {
    final key = await _key();
    final lots = [...await _read(key), ...await _read('$key:provisional')];
    return lots.where((lot) => lot.vaccineId == vaccineId).toList()
      ..sort((a, b) => a.expiresOn.compareTo(b.expiresOn));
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
  }
}
