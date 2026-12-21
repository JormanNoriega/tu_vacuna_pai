import 'dart:convert';

import 'package:flutter/foundation.dart';

import '../../../core/network/api_client.dart';
import '../../../core/storage/app_database.dart';

/// Lugar de una jornada. [mine]: asignado al vacunador.
class CampaignPlace {
  const CampaignPlace({
    required this.id,
    required this.name,
    this.municipalityName,
    this.mine = false,
  });

  factory CampaignPlace.fromJson(Map<String, dynamic> json) => CampaignPlace(
    id: json['id'] as String,
    name: json['name'] as String,
    municipalityName: json['municipalityName'] as String?,
    mine: json['mine'] == true,
  );

  final String id;
  final String name;
  final String? municipalityName;
  final bool mine;

  Map<String, dynamic> toJson() => {
    'id': id,
    'name': name,
    'municipalityName': municipalityName,
    'mine': mine,
  };
}

/// Jornada en la que participa el vacunador, con sus propias cifras.
class VaccinatorCampaign {
  const VaccinatorCampaign({
    required this.id,
    required this.name,
    required this.startsOn,
    required this.endsOn,
    required this.status,
    this.places = const [],
    this.attentions = 0,
    this.people = 0,
    this.doses = 0,
  });

  factory VaccinatorCampaign.fromJson(Map<String, dynamic> json) =>
      VaccinatorCampaign(
        id: json['id'] as String,
        name: json['name'] as String,
        startsOn: json['startsOn'] as String,
        endsOn: json['endsOn'] as String,
        status: json['status'] as String,
        places: [
          for (final place in json['places'] as List? ?? const [])
            CampaignPlace.fromJson(place as Map<String, dynamic>),
        ],
        attentions: (json['attentions'] as num?)?.toInt() ?? 0,
        people: (json['people'] as num?)?.toInt() ?? 0,
        doses: (json['doses'] as num?)?.toInt() ?? 0,
      );

  final String id;
  final String name;

  /// Fechas ISO (aaaa-mm-dd), inclusivas.
  final String startsOn;
  final String endsOn;
  final String status;
  final List<CampaignPlace> places;
  final int attentions;
  final int people;
  final int doses;

  bool get active => status == 'ACTIVE';

  /// Se puede elegir para una atención de ese día.
  bool admits(DateTime day) {
    String two(int n) => n.toString().padLeft(2, '0');
    final iso = '${day.year}-${two(day.month)}-${two(day.day)}';
    return active && startsOn.compareTo(iso) <= 0 && endsOn.compareTo(iso) >= 0;
  }

  CampaignPlace? place(String? id) =>
      places.where((place) => place.id == id).firstOrNull;

  Map<String, dynamic> toJson() => {
    'id': id,
    'name': name,
    'startsOn': startsOn,
    'endsOn': endsOn,
    'status': status,
    'places': [for (final place in places) place.toJson()],
    'attentions': attentions,
    'people': people,
    'doses': doses,
  };
}

/// Lo que eligió el vacunador, recordado para las siguientes atenciones.
///
/// [campaignId] nulo = «Sin jornada». [offered] guarda lo que había disponible
/// en ese momento: si después aparece otra jornada, se vuelve a preguntar.
class CampaignChoice {
  const CampaignChoice({
    this.campaignId,
    this.placeId,
    this.offered = const {},
  });

  factory CampaignChoice.fromJson(Map<String, dynamic> json) => CampaignChoice(
    campaignId: json['campaignId'] as String?,
    placeId: json['placeId'] as String?,
    offered: {...(json['offered'] as List? ?? const []).cast<String>()},
  );

  final String? campaignId;
  final String? placeId;
  final Set<String> offered;

  Map<String, dynamic> toJson() => {
    'campaignId': campaignId,
    'placeId': placeId,
    'offered': offered.toList(),
  };

  /// Campos de la atención. Vacío sin jornada.
  Map<String, dynamic> toAttention() => {
    'campaignId': ?campaignId,
    if (campaignId != null) 'campaignPlaceId': ?placeId,
  };
}

/// Jornadas del vacunador guardadas en el dispositivo y su elección recordada,
/// aisladas por usuario. Consultar o elegir nunca requiere red.
class CampaignRepository extends ChangeNotifier {
  CampaignRepository(this.database, this.api);
  final AppDatabase database;
  final ApiClient api;

  Future<String> _key() async {
    final user = await database.currentUserProfile();
    if (user == null) throw StateError('No hay perfil local.');
    return 'my_campaigns:${user.institutionId}:${user.id}';
  }

  Future<List<VaccinatorCampaign>> list() async {
    final raw = await database.syncMetadataValue(await _key());
    if (raw == null) return const [];
    return [
      for (final row in jsonDecode(raw) as List)
        VaccinatorCampaign.fromJson(row as Map<String, dynamic>),
    ];
  }

  Future<CampaignChoice?> choice() async {
    final raw = await database.syncMetadataValue('${await _key()}:choice');
    return raw == null
        ? null
        : CampaignChoice.fromJson(jsonDecode(raw) as Map<String, dynamic>);
  }

  Future<void> remember(CampaignChoice choice) async => database
      .setSyncMetadata('${await _key()}:choice', jsonEncode(choice.toJson()));

  /// Descarga las jornadas. Si falla se conserva la última copia.
  Future<void> refresh(String token) async {
    final user = await database.currentUserProfile();
    if (user == null ||
        !(jsonDecode(user.permissions) as List).contains('ATTENTION_CREATE')) {
      return;
    }
    final key = await _key();
    final List<VaccinatorCampaign> campaigns;
    try {
      campaigns = [
        for (final row in await api.inventoryList(
          token,
          user.institutionId,
          'my-campaigns',
        ))
          VaccinatorCampaign.fromJson(row),
      ];
    } catch (_) {
      return;
    }
    if (key != await _key()) return;
    await database.setSyncMetadata(
      key,
      jsonEncode([for (final campaign in campaigns) campaign.toJson()]),
    );
    notifyListeners();
  }

  /// Elección que sigue sirviendo para una atención de [day], o `null` si hay
  /// que preguntar. Sin jornadas disponibles no hay nada que preguntar.
  static CampaignChoice? resolve(
    List<VaccinatorCampaign> campaigns,
    CampaignChoice? choice,
    DateTime day,
  ) {
    final available = campaigns.where((c) => c.admits(day)).toList();
    if (choice?.campaignId != null) {
      final campaign = available
          .where((c) => c.id == choice!.campaignId)
          .firstOrNull;
      if (campaign == null) return null;
      // Un lugar retirado de la jornada se vuelve a preguntar.
      return choice!.placeId == null || campaign.place(choice.placeId) != null
          ? choice
          : null;
    }
    if (available.isEmpty) return const CampaignChoice();
    if (choice == null ||
        available.any((c) => !choice.offered.contains(c.id))) {
      return null;
    }
    return choice;
  }

  /// Lugar propuesto: el único asignado, o el único de la jornada.
  static CampaignPlace? suggestPlace(VaccinatorCampaign campaign) {
    final mine = campaign.places.where((place) => place.mine).toList();
    if (mine.length == 1) return mine.first;
    return campaign.places.length == 1 ? campaign.places.first : null;
  }
}
