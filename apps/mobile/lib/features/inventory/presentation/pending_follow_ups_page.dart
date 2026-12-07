import 'package:flutter/material.dart';

import 'inventory_controller.dart';

/// Consulta online: no confirma devoluciones ni regulariza existencias.
class PendingFollowUpsPage extends StatefulWidget {
  const PendingFollowUpsPage({
    super.key,
    required this.controller,
    required this.institutionId,
    required this.online,
    required this.canRead,
  });

  final InventoryController controller;
  final String institutionId;
  final bool online;
  final bool canRead;

  @override
  State<PendingFollowUpsPage> createState() => _PendingFollowUpsPageState();
}

class _PendingFollowUpsPageState extends State<PendingFollowUpsPage> {
  List<Map<String, dynamic>>? _items;
  String? _error;
  List<Map<String, dynamic>>? _clinicalLots;
  String? _clinicalError;
  bool _loading = false;
  int _request = 0;

  @override
  void initState() {
    super.initState();
    if (widget.online && widget.canRead) _load();
  }

  @override
  void didUpdateWidget(covariant PendingFollowUpsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.online != widget.online ||
        oldWidget.canRead != widget.canRead ||
        oldWidget.institutionId != widget.institutionId) {
      _request++;
      _items = null;
      _clinicalLots = null;
      _clinicalError = null;
      _error = null;
      _loading = false;
      if (widget.online && widget.canRead) _load();
    }
  }

  Future<void> _load() async {
    if (!widget.online || !widget.canRead || _loading) return;
    final request = ++_request;
    setState(() {
      _items = null;
      _error = null;
      _clinicalLots = null;
      _clinicalError = null;
      _loading = true;
    });
    final result = await widget.controller.loadPendingFollowUps(
      widget.institutionId,
    );
    if (!mounted || request != _request) return;
    final followUpError = widget.controller.error;
    final clinicalLots = await widget.controller.loadPendingClinicalLots(
      widget.institutionId,
    );
    if (!mounted || request != _request) return;
    setState(() {
      _loading = false;
      _items = result;
      _error = result == null
          ? followUpError ?? 'No se pudo consultar el seguimiento.'
          : null;
      _clinicalLots = clinicalLots;
      _clinicalError = clinicalLots == null
          ? widget.controller.error ?? 'No se pudieron consultar los lotes.'
          : null;
    });
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final items = _items;
    final returns = items?.where((e) => e['kind'] == 'RETURN_PENDING').toList();
    final corrections = items
        ?.where((e) => e['kind'] == 'DISPATCH_CORRECTION')
        .toList();
    final unknown = items
        ?.where(
          (e) =>
              e['kind'] != 'RETURN_PENDING' &&
              e['kind'] != 'DISPATCH_CORRECTION',
        )
        .toList();
    return Scaffold(
      appBar: AppBar(title: const Text('Seguimiento pendiente')),
      body: !widget.canRead
          ? const Center(child: Text('No tienes permiso para esta consulta.'))
          : !widget.online
          ? const Center(child: Text('Esta consulta requiere conexión.'))
          : RefreshIndicator(
              onRefresh: _load,
              child: ListView(
                physics: const AlwaysScrollableScrollPhysics(),
                padding: const EdgeInsets.all(16),
                children: [
                  Text('Revisión logística', style: theme.textTheme.titleLarge),
                  const SizedBox(height: 8),
                  const Text(
                    'Estas cantidades no son saldos disponibles ni confirman ubicación o aptitud sanitaria.',
                  ),
                  const SizedBox(height: 20),
                  if (_loading) ...[
                    const LinearProgressIndicator(),
                    const SizedBox(height: 12),
                    const Text('Consultando pendientes…'),
                  ] else if (_error != null) ...[
                    Text(_error!),
                    Align(
                      alignment: Alignment.centerLeft,
                      child: TextButton(
                        onPressed: _load,
                        child: const Text('Reintentar'),
                      ),
                    ),
                  ] else if (items != null) ...[
                    if (items.isEmpty)
                      const Text('No hay pendientes en esta consulta.')
                    else ...[
                      _section(context, 'Devoluciones pendientes', returns!),
                      const SizedBox(height: 24),
                      _section(
                        context,
                        'Correcciones sin regularizar',
                        corrections!,
                      ),
                      if (unknown!.isNotEmpty) ...[
                        const SizedBox(height: 24),
                        _section(context, 'Tipo no reconocido', unknown),
                      ],
                    ],
                  ],
                  if (!_loading) ...[
                    const SizedBox(height: 32),
                    Text(
                      'Lotes clínicos provisionales',
                      style: theme.textTheme.titleLarge,
                    ),
                    const SizedBox(height: 8),
                    const Text(
                      'Declaraciones sincronizadas pendientes de conciliación. '
                      'No representan existencias ni movimientos de inventario. '
                      'Los registros aún sin sincronizar no aparecen aquí.',
                    ),
                    const SizedBox(height: 12),
                    if (_clinicalError != null) ...[
                      Text(_clinicalError!),
                      TextButton(
                        onPressed: _load,
                        child: const Text('Reintentar'),
                      ),
                    ] else if (_clinicalLots?.isEmpty == true)
                      const Text(
                        'No hay declaraciones pendientes en el servidor.',
                      )
                    else if (_clinicalLots != null)
                      for (final lot in _clinicalLots!) ...[
                        const Divider(height: 24),
                        Text(
                          '${lot['vaccineName'] ?? 'Vacuna no indicada'} · '
                          'Lote ${lot['lotNumber'] ?? 'no indicado'}',
                          style: theme.textTheme.titleSmall,
                        ),
                        Text(
                          'Fabricante: ${lot['manufacturer'] ?? 'no indicado'}',
                        ),
                        Text(
                          'Vencimiento: ${lot['expiresOn'] ?? 'no indicado'}',
                        ),
                        Text(
                          'Declarado: ${lot['declaredAt'] ?? 'fecha no disponible'}',
                        ),
                      ],
                  ],
                ],
              ),
            ),
    );
  }

  Widget _section(
    BuildContext context,
    String title,
    List<Map<String, dynamic>> items,
  ) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(title, style: Theme.of(context).textTheme.titleMedium),
      const SizedBox(height: 6),
      if (items.isEmpty)
        const Text('Sin registros en esta categoría.')
      else
        for (final item in items) _record(context, item),
    ],
  );

  Widget _record(BuildContext context, Map<String, dynamic> item) {
    final pending = item['pendingVials'];
    final count = pending is int && pending > 0
        ? '$pending frascos'
        : 'Cantidad no disponible';
    final isReturn = item['kind'] == 'RETURN_PENDING';
    final isCorrection = item['kind'] == 'DISPATCH_CORRECTION';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Divider(height: 24),
        Text(
          '${item['vaccineName'] ?? 'Vacuna no indicada'} · Lote ${item['lotNumber'] ?? 'no indicado'}',
          style: Theme.of(context).textTheme.titleSmall,
        ),
        const SizedBox(height: 4),
        Text(
          isReturn
              ? '$count pendientes de recepción en depósito'
              : isCorrection
              ? '$count sin regularizar'
              : 'Tipo de seguimiento no reconocido · $count',
        ),
        if (isCorrection)
          const Text(
            'La ubicación y la aptitud deben verificarse; no se presume pérdida.',
          ),
        if (item['note'] is String && (item['note'] as String).isNotEmpty)
          Text('Observación: ${item['note']}'),
        if (item['assignmentId'] != null)
          Text(
            'Entrega: ${item['assignmentId']}',
            style: Theme.of(context).textTheme.bodySmall,
          ),
      ],
    );
  }
}
