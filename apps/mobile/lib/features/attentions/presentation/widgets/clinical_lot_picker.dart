import 'package:flutter/material.dart';
import '../../../../core/auth/offline_access.dart';
import '../../../inventory/data/clinical_lot_repository.dart';
import '../attention_controller.dart';

class ClinicalLotPicker extends StatefulWidget {
  const ClinicalLotPicker({super.key, required this.controller,
    required this.offline, required this.vaccineId, this.selected,
    required this.onSelected});
  final AttentionController controller;
  final OfflineAccess offline;
  final String vaccineId;
  final ClinicalLot? selected;
  final ValueChanged<ClinicalLot?> onSelected;

  @override
  State<ClinicalLotPicker> createState() => _ClinicalLotPickerState();
}

class _ClinicalLotPickerState extends State<ClinicalLotPicker> {
  late Future<List<ClinicalLot>> _lots;
  final _number = TextEditingController();
  final _manufacturer = TextEditingController();
  final _search = TextEditingController();
  DateTime? _expires;
  bool _declaring = false;
  bool _saving = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _lots = widget.controller.localLots(widget.vaccineId);
    _search.text = widget.selected?.lotNumber ?? '';
  }

  @override
  void dispose() {
    _number.dispose();
    _manufacturer.dispose();
    _search.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    if (_saving) return;
    if (_number.text.trim().isEmpty || _manufacturer.text.trim().isEmpty ||
        _expires == null) {
      setState(() => _error = 'Completa lote, fabricante y vencimiento.');
      return;
    }
    setState(() { _saving = true; _error = null; });
    try {
      final lot = await widget.controller.declareLot(
        vaccineId: widget.vaccineId, lotNumber: _number.text,
        manufacturer: _manufacturer.text,
        expiresOn: _expires!.toIso8601String().substring(0, 10),
        offline: widget.offline,
      );
      if (!mounted) return;
      widget.onSelected(lot);
      _search.text = lot.lotNumber;
      setState(() {
        _declaring = false;
        _lots = widget.controller.localLots(widget.vaccineId);
      });
    } catch (error) {
      if (mounted) setState(() => _error = error.toString());
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      FutureBuilder<List<ClinicalLot>>(
        future: _lots,
        builder: (context, snapshot) {
          if (snapshot.connectionState != ConnectionState.done) {
            return const LinearProgressIndicator();
          }
          final lots = snapshot.data ?? [];
          return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            DropdownMenu<String>(
              controller: _search,
              expandedInsets: EdgeInsets.zero,
              enableFilter: true,
              enableSearch: true,
              requestFocusOnTap: true,
              menuHeight: 260,
              label: const Text('Buscar lote local *'),
              initialSelection: widget.selected?.id,
              dropdownMenuEntries: lots.map((lot) => DropdownMenuEntry(
                value: lot.id,
                label: '${lot.lotNumber} · ${lot.manufacturer} · ${lot.expiresOn}'
                    '${lot.provisional ? ' · Provisional' : ''}',
              )).toList(),
              onSelected: (id) => widget.onSelected(
                id == null ? null : lots.firstWhere((lot) => lot.id == id)),
            ),
            if (snapshot.hasError)
              const Text('No se pudo leer el inventario local.')
            else if (lots.isEmpty)
              const Text('No hay lotes descargados para esta vacuna.'),
            if (widget.selected != null)
              Text(widget.selected!.provisional
                  ? 'Lote provisional: pendiente de conciliación.'
                  : 'Lote seleccionado del inventario local.'),
          ]);
        },
      ),
      TextButton.icon(
        onPressed: () => setState(() => _declaring = !_declaring),
        icon: const Icon(Icons.add),
        label: const Text('Registrar lote no listado'),
      ),
      if (_declaring) ...[
        const Text('Registra el lote que tienes físicamente. Se guardará como '
            'provisional sin modificar existencias confirmadas.'),
        const SizedBox(height: 12),
        TextField(controller: _number, maxLength: 60,
          decoration: const InputDecoration(labelText: 'Número de lote *')),
        const SizedBox(height: 12),
        TextField(controller: _manufacturer, maxLength: 200,
          decoration: const InputDecoration(labelText: 'Fabricante *')),
        TextButton.icon(
          icon: const Icon(Icons.event),
          label: Text(_expires == null ? 'Seleccionar vencimiento *'
              : 'Vence: ${_expires!.toIso8601String().substring(0, 10)}'),
          onPressed: () async {
            final now = DateTime.now();
            final date = await showDatePicker(context: context,
              initialDate: _expires ?? now, firstDate: DateTime(now.year - 10),
              lastDate: DateTime(now.year + 20));
            if (date != null && mounted) setState(() => _expires = date);
          },
        ),
        FilledButton(onPressed: _saving ? null : _save,
          child: Text(_saving ? 'Guardando…' : 'Guardar y seleccionar lote')),
      ],
      if (_error != null) Text(_error!,
        style: TextStyle(color: Theme.of(context).colorScheme.error)),
    ],
  );
}
