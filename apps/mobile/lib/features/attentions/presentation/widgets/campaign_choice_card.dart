import 'package:flutter/material.dart';

import '../../../../app/theme/app_theme.dart';
import '../../data/campaign_repository.dart';

/// Muestra a qué jornada irá la atención y permite cambiarla.
///
/// [choice] nulo = falta elegir (primera vez, cambió la fecha o la jornada ya
/// no está disponible).
class CampaignChoiceCard extends StatelessWidget {
  const CampaignChoiceCard({
    super.key,
    required this.campaigns,
    required this.choice,
    required this.onChoose,
  });

  /// Jornadas disponibles para la fecha de la atención.
  final List<VaccinatorCampaign> campaigns;
  final CampaignChoice? choice;
  final VoidCallback? onChoose;

  @override
  Widget build(BuildContext context) {
    final campaign = campaigns
        .where((c) => c.id == choice?.campaignId)
        .firstOrNull;
    final place = campaign?.place(choice?.placeId);
    final pending = choice == null;
    final text = pending
        ? 'Indica si esta atención es de una jornada'
        : campaign == null
        ? 'Sin jornada'
        : [
            campaign.name,
            if (campaign.places.isNotEmpty) place?.name ?? 'Otro lugar',
          ].join(' · ');
    return Semantics(
      container: true,
      child: Material(
        color: pending ? const Color(0xFFFEF3C7) : Colors.white,
        child: InkWell(
          key: const Key('campaign-choice'),
          onTap: onChoose,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
            child: Row(
              children: [
                Icon(
                  Icons.event_available_outlined,
                  size: 20,
                  color: pending ? const Color(0xFF92400E) : AppColors.primary,
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        'Jornada',
                        style: TextStyle(fontSize: 12, color: AppColors.slate),
                      ),
                      Text(
                        text,
                        style: const TextStyle(
                          fontWeight: FontWeight.w600,
                          color: AppColors.ink,
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 8),
                Text(
                  pending ? 'Elegir' : 'Cambiar',
                  style: const TextStyle(
                    color: AppColors.primary,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Pide jornada y lugar. Devuelve `null` si se cierra sin elegir.
Future<CampaignChoice?> showCampaignChoice(
  BuildContext context, {
  required List<VaccinatorCampaign> campaigns,
  CampaignChoice? current,
}) => showModalBottomSheet<CampaignChoice>(
  context: context,
  isScrollControlled: true,
  showDragHandle: true,
  useSafeArea: true,
  builder: (_) => _CampaignChoiceSheet(campaigns: campaigns, current: current),
);

class _CampaignChoiceSheet extends StatefulWidget {
  const _CampaignChoiceSheet({required this.campaigns, this.current});
  final List<VaccinatorCampaign> campaigns;
  final CampaignChoice? current;

  @override
  State<_CampaignChoiceSheet> createState() => _CampaignChoiceSheetState();
}

class _CampaignChoiceSheetState extends State<_CampaignChoiceSheet> {
  static const _none = '';

  /// Nulo = sin elegir; [_none] = «Sin jornada» u «Otro lugar».
  String? _campaign;
  String? _place;

  VaccinatorCampaign? get _selected =>
      widget.campaigns.where((c) => c.id == _campaign).firstOrNull;

  @override
  void initState() {
    super.initState();
    final current = widget.current;
    if (current == null) return;
    _campaign = current.campaignId ?? _none;
    if (_selected != null) _place = current.placeId ?? _none;
  }

  bool get _ready {
    final campaign = _selected;
    if (_campaign == _none) return true;
    return campaign != null && (campaign.places.isEmpty || _place != null);
  }

  void _confirm() => Navigator.pop(
    context,
    CampaignChoice(
      campaignId: _selected?.id,
      placeId: _selected?.place(_place)?.id,
      offered: {for (final c in widget.campaigns) c.id},
    ),
  );

  @override
  Widget build(BuildContext context) {
    final campaign = _selected;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            '¿A qué jornada pertenece?',
            style: Theme.of(context).textTheme.titleLarge,
          ),
          const SizedBox(height: 4),
          const Text(
            'Se recordará para las siguientes atenciones. Puedes cambiarla cuando quieras.',
            style: TextStyle(color: AppColors.slate),
          ),
          Flexible(
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  RadioGroup<String>(
                    groupValue: _campaign,
                    onChanged: (value) => setState(() {
                      _campaign = value;
                      _place = _selected == null
                          ? null
                          : CampaignRepository.suggestPlace(_selected!)?.id;
                    }),
                    child: Column(
                      children: [
                        for (final c in widget.campaigns)
                          RadioListTile<String>(
                            contentPadding: EdgeInsets.zero,
                            value: c.id,
                            title: Text(c.name),
                          ),
                        const RadioListTile<String>(
                          contentPadding: EdgeInsets.zero,
                          value: _none,
                          title: Text('Sin jornada'),
                        ),
                      ],
                    ),
                  ),
                  if (campaign != null && campaign.places.isNotEmpty) ...[
                    const Divider(),
                    Text(
                      'Lugar',
                      style: Theme.of(context).textTheme.titleMedium,
                    ),
                    RadioGroup<String>(
                      groupValue: _place,
                      onChanged: (value) => setState(() => _place = value),
                      child: Column(
                        children: [
                          for (final p in campaign.places)
                            RadioListTile<String>(
                              contentPadding: EdgeInsets.zero,
                              value: p.id,
                              title: Text(p.name),
                              subtitle: Text(
                                [
                                  ?p.municipalityName,
                                  if (p.mine) 'Asignado a ti',
                                ].join(' · '),
                              ),
                            ),
                          const RadioListTile<String>(
                            contentPadding: EdgeInsets.zero,
                            value: _none,
                            title: Text('Otro lugar'),
                          ),
                        ],
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),
          FilledButton(
            onPressed: _ready ? _confirm : null,
            child: const Text('Confirmar'),
          ),
        ],
      ),
    );
  }
}
