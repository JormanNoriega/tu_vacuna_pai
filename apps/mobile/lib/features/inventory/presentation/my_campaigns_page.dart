import 'package:flutter/material.dart';

import '../../../app/theme/app_theme.dart';
import '../../attentions/data/campaign_repository.dart';
import 'inventory_controller.dart';

String _day(String iso) => iso.split('-').reversed.join('/');

/// Jornadas del vacunador con sus propias cifras (doc 21).
class MyCampaignsPage extends StatefulWidget {
  const MyCampaignsPage({
    super.key,
    required this.controller,
    required this.institutionId,
  });
  final InventoryController controller;
  final String institutionId;

  @override
  State<MyCampaignsPage> createState() => _MyCampaignsPageState();
}

class _MyCampaignsPageState extends State<MyCampaignsPage> {
  List<VaccinatorCampaign>? _campaigns;
  String? _error;
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) _load();
    });
  }

  Future<void> _load() async {
    setState(() => _loading = true);
    final rows = await widget.controller.loadMyCampaigns(widget.institutionId);
    if (!mounted) return;
    setState(() {
      _loading = false;
      _error = rows == null
          ? widget.controller.error ?? 'No se pudieron consultar las jornadas.'
          : null;
      if (rows != null) {
        _campaigns = rows.map(VaccinatorCampaign.fromJson).toList();
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final campaigns = _campaigns;
    return Scaffold(
      appBar: AppBar(title: const Text('Mis jornadas')),
      body: RefreshIndicator(
        onRefresh: _load,
        child: ListView(
          padding: const EdgeInsets.all(16),
          physics: const AlwaysScrollableScrollPhysics(),
          children: [
            const Text(
              'Solo cuenta lo que ya se sincronizó.',
              style: TextStyle(color: AppColors.slate),
            ),
            const SizedBox(height: 12),
            if (_loading && campaigns == null)
              const Center(child: CircularProgressIndicator()),
            if (_error != null) ...[
              Text(_error!, style: const TextStyle(color: AppColors.danger)),
              Align(
                alignment: Alignment.centerLeft,
                child: TextButton(
                  onPressed: _loading ? null : _load,
                  child: const Text('Reintentar'),
                ),
              ),
            ],
            if (campaigns != null && campaigns.isEmpty)
              const Text('No participas en ninguna jornada reciente.'),
            for (final c in campaigns ?? const <VaccinatorCampaign>[])
              Card(
                child: Padding(
                  padding: const EdgeInsets.all(16),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        c.name,
                        style: Theme.of(context).textTheme.titleMedium,
                      ),
                      const SizedBox(height: 4),
                      Text(
                        '${c.active ? 'Activa' : 'Finalizada'} · '
                        '${_day(c.startsOn)} a ${_day(c.endsOn)}',
                        style: const TextStyle(color: AppColors.slate),
                      ),
                      if (c.places.any((p) => p.mine)) ...[
                        const SizedBox(height: 8),
                        Text(
                          'Cubres: ${c.places.where((p) => p.mine).map((p) => p.name).join(', ')}',
                        ),
                      ],
                      const SizedBox(height: 8),
                      Text(
                        'Atenciones: ${c.attentions} · Personas: ${c.people} · Dosis: ${c.doses}',
                        style: const TextStyle(fontWeight: FontWeight.w600),
                      ),
                    ],
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
