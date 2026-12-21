import 'package:flutter/material.dart';
import '../../../../core/auth/offline_access.dart';
import '../../../inventory/data/clinical_lot_repository.dart';
import '../attention_controller.dart';

/// Selector del lote de la dosis (doc 19, §5). Preselecciona el lote de la custodia propia que vence
/// primero (FEFO); usar un lote fuera de la custodia pide un motivo y la dosis quedará como incidencia
/// logística, nunca rechazada. La copia de custodia es una ayuda local, no una cuota.
class ClinicalLotPicker extends StatefulWidget {
  const ClinicalLotPicker({super.key, required this.controller,
    required this.offline, required this.vaccineId, this.selected,
    required this.onSelected, this.applicationDate, this.overrideNote,
    this.onOverrideChanged});
  final AttentionController controller;
  final OfflineAccess offline;
  final String vaccineId;
  final ClinicalLot? selected;
  final ValueChanged<ClinicalLot?> onSelected;
  final DateTime? applicationDate;
  final String? overrideNote;

  /// Motivo escrito y si es obligatorio (hay lotes de esta vacuna en la custodia y se eligió otro).
  final void Function(String? note, bool required)? onOverrideChanged;

  @override
  State<ClinicalLotPicker> createState() => _ClinicalLotPickerState();
}

class _ClinicalLotPickerState extends State<ClinicalLotPicker> {
  late Future<List<ClinicalLot>> _lots;
  final _number = TextEditingController();
  final _manufacturer = TextEditingController();
  final _search = TextEditingController();
  final _override = TextEditingController();
  bool _suggested = false;
  DateTime? _expires;
  bool _declaring = false;
  bool _saving = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _lots = widget.controller.localLots(widget.vaccineId);
    _search.text = widget.selected?.lotNumber ?? '';
    _override.text = widget.overrideNote ?? '';
    _lots.then((lots) {
      if (!mounted) return;
      if (widget.selected == null && !_suggested) {
        _suggested = true;
        final suggestion = ClinicalLotRepository.suggest(lots, _day);
        if (suggestion != null) {
          _search.text = suggestion.lotNumber;
          widget.onSelected(suggestion);
        }
      }
      _report(lots, widget.selected);
    }).catchError((_) {});
  }

  DateTime get _day => widget.applicationDate ?? DateTime.now();

  /// Lote seleccionado con su custodia actual (el borrador guardado no la conserva).
  ClinicalLot? _current(List<ClinicalLot> lots, ClinicalLot? selected) {
    if (selected == null) return null;
    for (final lot in lots) {
      if (lot.id == selected.id) return lot;
    }
    return selected;
  }

  bool _needsReason(List<ClinicalLot> lots, ClinicalLot? selected) {
    final current = _current(lots, selected);
    return current != null && !current.inCustody && ClinicalLotRepository.hasCustody(lots);
  }

  void _report(List<ClinicalLot> lots, ClinicalLot? selected) {
    final note = _override.text.trim();
    final current = _current(lots, selected);
    final outside = current != null && !current.inCustody;
    widget.onOverrideChanged?.call(outside && note.isNotEmpty ? note : null, _needsReason(lots, selected));
  }

  @override
  void dispose() {
    _number.dispose();
    _manufacturer.dispose();
    _search.dispose();
    _override.dispose();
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
      final lots = widget.controller.localLots(widget.vaccineId);
      setState(() {
        _declaring = false;
        _lots = lots;
      });
      _report(await lots, lot);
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
                // Un lote vencido para la fecha de aplicación no se puede elegir.
                enabled: !lot.expiredOn(_day),
                label: '${lot.lotNumber} · ${lot.manufacturer} · ${lot.expiresOn}'
                    '${lot.provisional ? ' · Provisional' : ''}'
                    '${lot.inCustody ? ' · En tu custodia: ${lot.custodyVials}' : ''}'
                    '${lot.expiredOn(_day) ? ' · Vencido' : ''}',
              )).toList(),
              onSelected: (id) {
                final lot = id == null ? null : lots.firstWhere((lot) => lot.id == id);
                widget.onSelected(lot);
                _report(lots, lot);
              },
            ),
            if (snapshot.hasError)
              const Text('No se pudo leer el inventario local.')
            else if (lots.isEmpty)
              const Text('No hay lotes descargados para esta vacuna.'),
            if (_current(lots, widget.selected) case final current?) ...[
              Text(current.provisional
                  ? 'Lote provisional: la dosis quedará pendiente de conciliación.'
                  : current.inCustody
                      ? 'De tu custodia (${current.custodyVials} frascos según la última descarga).'
                      : 'Este lote no está en tu custodia: la dosis se registrará y quedará '
                        'como incidencia logística para que el administrador la concilie.'),
              if (!current.inCustody) TextField(
                controller: _override,
                maxLength: 500,
                decoration: InputDecoration(
                  labelText: _needsReason(lots, widget.selected)
                      ? 'Motivo para usar un lote fuera de tu custodia *'
                      : 'Motivo (opcional)',
                ),
                onChanged: (_) => _report(lots, widget.selected),
              ),
            ],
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
