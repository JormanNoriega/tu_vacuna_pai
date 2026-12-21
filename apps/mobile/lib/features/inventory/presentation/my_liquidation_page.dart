import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../../app/theme/app_theme.dart';
import '../../../core/utils/uuid.dart';
import 'inventory_controller.dart';

/// Operaciones locales que el servidor aún no confirma.
typedef PendingOperations = Future<int> Function();

const _statusLabels = {
  'COUNTED': 'En revisión',
  'CLOSED': 'Cerrada',
  'CANCELLED': 'Anulada',
};

const _reasonLabels = {
  'BROKEN': 'Rotura o daño',
  'LOST': 'Pérdida o robo',
  'COLD_CHAIN': 'Descarte por cadena de frío',
  'REGISTRATION_ERROR': 'Error de registro',
  'UNEXPLAINED': 'Sin explicar',
};

int _n(Map<String, dynamic> m, String key) => (m[key] as num?)?.toInt() ?? 0;

List<Map<String, dynamic>> _maps(Object? value) =>
    (value as List?)?.cast<Map<String, dynamic>>() ?? const [];

String _signed(int n) => n == 0 ? '0' : '${n > 0 ? '+' : '−'}${n.abs()}';

String _dateTime(Object? iso) {
  final d = DateTime.tryParse('$iso')?.toLocal();
  if (d == null) return '—';
  String two(int n) => n.toString().padLeft(2, '0');
  return '${two(d.day)}/${two(d.month)}/${d.year} ${two(d.hour)}:${two(d.minute)}';
}

/// Conteo físico de toda la custodia propia (doc 20).
///
/// Enviar el conteo fija el corte en el servidor; por eso exige conexión y ninguna
/// operación por sincronizar. No muestra el saldo del libro, para no inducir lo contado.
class LiquidationCountPage extends StatefulWidget {
  const LiquidationCountPage({
    super.key,
    required this.controller,
    required this.institutionId,
    this.pendingOperations,
  });
  final InventoryController controller;
  final String institutionId;
  final PendingOperations? pendingOperations;

  @override
  State<LiquidationCountPage> createState() => _LiquidationCountPageState();
}

class _LiquidationCountPageState extends State<LiquidationCountPage> {
  static const _evidence = {
    'openVials': 'Frascos abiertos',
    'exhaustedVials': 'Frascos agotados',
    'discardedVials': 'Frascos descartados',
    'discardedDoses': 'Dosis descartadas',
  };

  final _form = GlobalKey<FormState>();
  final _fields = <String, TextEditingController>{};
  final _note = TextEditingController();
  Map<String, dynamic>? _sheet;
  List<String> _blockers = const [];
  String? _campaign;
  String? _error;
  bool _loading = true, _sending = false;

  /// Cuerpo enviado sin confirmación: un reintento conserva el mismo id y los mismos datos.
  Map<String, dynamic>? _request;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) _load();
    });
  }

  @override
  void dispose() {
    for (final c in _fields.values) {
      c.dispose();
    }
    _note.dispose();
    super.dispose();
  }

  Future<String?> _pendingBlocker() async {
    final pending = await widget.pendingOperations?.call() ?? 0;
    if (pending == 0) return null;
    return pending == 1
        ? 'Tienes 1 registro sin sincronizar. Sincronízalo antes de contar.'
        : 'Tienes $pending registros sin sincronizar. Sincronízalos antes de contar.';
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final pending = await _pendingBlocker();
    final sheet = await widget.controller.loadLiquidationSheet(
      widget.institutionId,
    );
    if (!mounted) return;
    setState(() {
      _loading = false;
      _sheet = sheet;
      if (sheet == null) {
        _error = widget.controller.error ?? 'No se pudo preparar el conteo.';
      }
      _blockers = [
        ?pending,
        ...(sheet?['blockers'] as List? ?? const []).cast<String>(),
      ];
    });
  }

  TextEditingController _field(String custody, String key) =>
      _fields.putIfAbsent('$custody/$key', TextEditingController.new);

  int _value(String custody, String key) =>
      int.tryParse(_field(custody, key).text) ?? 0;

  Future<void> _submit() async {
    if (_sending) return;
    if (_request == null) {
      if (!_form.currentState!.validate()) return;
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('¿Enviar el conteo?'),
          content: const Text(
            'Se fija el corte en este momento y ya no podrás cambiarlo. Puedes seguir vacunando: lo que registres después queda en el siguiente período.',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: const Text('Revisar'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, true),
              child: const Text('Enviar conteo'),
            ),
          ],
        ),
      );
      if (confirmed != true || !mounted) return;
    }
    setState(() {
      _sending = true;
      _error = null;
    });
    // Pudo registrarse algo sin conexión mientras se contaba.
    final pending = await _pendingBlocker();
    if (!mounted) return;
    if (pending != null) {
      setState(() {
        _sending = false;
        _error = pending;
      });
      return;
    }
    final request = _request ??= {
      'id': uuidV4(),
      if (_campaign != null) 'campaignId': _campaign,
      if (_note.text.trim().isNotEmpty) 'note': _note.text.trim(),
      'lines': [
        for (final l in _maps(_sheet!['lines']))
          {
            'custodyId': l['custodyId'],
            'closedVials': _value('${l['custodyId']}', 'closedVials'),
            if (l['multidose'] == true)
              for (final key in _evidence.keys)
                key: _value('${l['custodyId']}', key),
          },
      ],
    };
    final ok = await widget.controller.post(
      widget.institutionId,
      'my-liquidations',
      request,
    );
    if (!mounted) return;
    if (ok) {
      Navigator.pop(context, true);
      return;
    }
    setState(() {
      _sending = false;
      _error = widget.controller.error ?? 'No se pudo confirmar el conteo.';
      // Rechazado con certeza: se puede corregir. Si no hubo respuesta, se reintenta lo mismo.
      if (const {
        400,
        403,
        404,
        409,
        422,
      }.contains(widget.controller.lastPostStatus)) {
        _request = null;
      }
    });
  }

  String? _quantity(String? v, {required bool required}) {
    if (v == null || v.trim().isEmpty) {
      return required ? 'Indica cuántos hay, aunque sea 0.' : null;
    }
    final n = int.tryParse(v);
    return n == null || n > 100000 ? 'Cantidad no válida.' : null;
  }

  Widget _number(
    String custody,
    String key,
    String label, {
    bool required = false,
  }) => Padding(
    padding: const EdgeInsets.only(top: 12),
    child: TextFormField(
      key: Key('$custody-$key'),
      controller: _field(custody, key),
      enabled: !_sending && _request == null,
      decoration: InputDecoration(labelText: label),
      keyboardType: TextInputType.number,
      inputFormatters: [FilteringTextInputFormatter.digitsOnly],
      validator: (v) => _quantity(v, required: required),
    ),
  );

  Widget _line(Map<String, dynamic> l) {
    final id = '${l['custodyId']}';
    final multidose = l['multidose'] == true;
    return Card(
      elevation: 0,
      margin: const EdgeInsets.only(bottom: 12),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: const BorderSide(color: Color(0xFFE2E8F0)),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              '${l['vaccineName']}',
              style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 15),
            ),
            Text(
              'Lote ${l['lotNumber']} · vence ${l['expiresOn']}',
              style: const TextStyle(fontSize: 12.5, color: AppColors.slate),
            ),
            if (l['expired'] == true)
              Text(
                'Vencido: cuéntalo y devuélvelo al depósito.',
                style: TextStyle(
                  fontSize: 12.5,
                  color: Theme.of(context).colorScheme.error,
                ),
              ),
            if (_n(l, 'toReceiveVials') > 0)
              Text(
                '${_n(l, 'toReceiveVials')} frascos por recibir: confírmalos antes o no los incluyas.',
                style: const TextStyle(fontSize: 12.5, color: AppColors.slate),
              ),
            _number(id, 'closedVials', 'Frascos cerrados', required: true),
            if (multidose) ...[
              for (final e in _evidence.entries) _number(id, e.key, e.value),
              const SizedBox(height: 8),
              const Text(
                'Multidosis: tu conteo queda como evidencia, sin comparar todavía.',
                style: TextStyle(fontSize: 12.5, color: AppColors.slate),
              ),
            ],
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final lines = _maps(_sheet?['lines']);
    final campaigns = _maps(_sheet?['campaigns']);
    return PopScope(
      canPop: !_sending,
      child: Scaffold(
        backgroundColor: const Color(0xFFF8FAFC),
        appBar: AppBar(title: const Text('Contar mi custodia')),
        body: SafeArea(
          child: _loading
              ? const Center(child: CircularProgressIndicator())
              : _sheet == null || _blockers.isNotEmpty
              ? ListView(
                  padding: const EdgeInsets.all(16),
                  children: [
                    const Text(
                      'Todavía no puedes contar',
                      style: TextStyle(
                        fontWeight: FontWeight.w700,
                        fontSize: 16,
                      ),
                    ),
                    const SizedBox(height: 8),
                    for (final b in [?_error, ..._blockers])
                      Padding(
                        padding: const EdgeInsets.only(bottom: 8),
                        child: Text(b),
                      ),
                    const SizedBox(height: 8),
                    OutlinedButton(
                      onPressed: _load,
                      child: const Text('Volver a comprobar'),
                    ),
                  ],
                )
              : Form(
                  key: _form,
                  child: ListView(
                    padding: const EdgeInsets.all(16),
                    children: [
                      const Text(
                        'Cuenta los frascos cerrados que tienes de cada lote. Antes, declara las devoluciones y novedades que falten.',
                      ),
                      const SizedBox(height: 12),
                      for (final l in lines) _line(l),
                      if (campaigns.isNotEmpty)
                        DropdownButtonFormField<String?>(
                          initialValue: _campaign,
                          isExpanded: true,
                          decoration: const InputDecoration(
                            labelText: 'Jornada (opcional)',
                          ),
                          items: [
                            const DropdownMenuItem(child: Text('Sin jornada')),
                            for (final c in campaigns)
                              DropdownMenuItem(
                                value: '${c['id']}',
                                child: Text(
                                  '${c['name']}',
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                          ],
                          onChanged: _sending || _request != null
                              ? null
                              : (v) => setState(() => _campaign = v),
                        ),
                      const SizedBox(height: 12),
                      TextFormField(
                        controller: _note,
                        enabled: !_sending && _request == null,
                        maxLength: 1000,
                        minLines: 1,
                        maxLines: 4,
                        decoration: const InputDecoration(
                          labelText: 'Observación (opcional)',
                        ),
                      ),
                      if (_error != null)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 12),
                          child: Text(
                            _error!,
                            style: TextStyle(
                              color: Theme.of(context).colorScheme.error,
                            ),
                          ),
                        ),
                      FilledButton(
                        onPressed: _sending ? null : _submit,
                        child: Text(
                          _sending
                              ? 'Enviando…'
                              : _request == null
                              ? 'Enviar conteo'
                              : 'Reintentar el mismo conteo',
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

/// Resultado de una liquidación propia. Solo lectura.
class LiquidationDetailPage extends StatefulWidget {
  const LiquidationDetailPage({
    super.key,
    required this.controller,
    required this.institutionId,
    required this.liquidationId,
  });
  final InventoryController controller;
  final String institutionId, liquidationId;

  @override
  State<LiquidationDetailPage> createState() => _LiquidationDetailPageState();
}

class _LiquidationDetailPageState extends State<LiquidationDetailPage> {
  Map<String, dynamic>? _data;
  String? _error;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) _load();
    });
  }

  Future<void> _load() async {
    final data = await widget.controller.loadMyLiquidation(
      widget.institutionId,
      widget.liquidationId,
    );
    if (!mounted) return;
    setState(() {
      _data = data;
      _error = data == null
          ? widget.controller.error ?? 'No se pudo consultar la liquidación.'
          : null;
    });
  }

  Widget _line(Map<String, dynamic> l, bool cancelled) {
    final difference = (l['difference'] as num?)?.toInt();
    final parts = [
      ('Inicial', _n(l, 'opening')),
      ('Recibidos', _n(l, 'received')),
      ('Adoptados', _n(l, 'adopted')),
      ('Devueltos', -_n(l, 'returned')),
      ('Novedades', -_n(l, 'incidents')),
      ('Consumidos', -_n(l, 'consumed')),
      ('Revertidos', _n(l, 'reversed')),
    ].where((p) => p.$2 != 0);
    return Card(
      elevation: 0,
      margin: const EdgeInsets.only(bottom: 10),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: const BorderSide(color: Color(0xFFE2E8F0)),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              '${l['vaccineName']} · lote ${l['lotNumber']}',
              style: const TextStyle(fontWeight: FontWeight.w700),
            ),
            const SizedBox(height: 4),
            if (!cancelled && parts.isNotEmpty)
              Text(
                parts
                    .map(
                      (p) =>
                          '${p.$1} ${p.$1 == 'Inicial' ? p.$2 : _signed(p.$2)}',
                    )
                    .join(' · '),
                style: const TextStyle(fontSize: 12.5, color: AppColors.slate),
              ),
            const SizedBox(height: 4),
            Text(
              difference == null
                  ? 'Contaste ${_n(l, 'counted')} cerrados. No conciliable: multidosis pendiente.'
                  : 'Esperado ${_n(l, 'expected')} · contaste ${_n(l, 'counted')} · diferencia ${_signed(difference)}',
              style: const TextStyle(fontWeight: FontWeight.w600),
            ),
            for (final a in _maps(l['adjustments']))
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(
                  '${_signed(_n(a, 'signedVials'))} ${_reasonLabels[a['explanationReason'] ?? a['reason']] ?? a['reason']}: ${a['explanationNote'] ?? a['note']}',
                  style: const TextStyle(fontSize: 13),
                ),
              ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final d = _data;
    return Scaffold(
      backgroundColor: const Color(0xFFF8FAFC),
      appBar: AppBar(
        title: Text(
          d == null ? 'Liquidación' : 'Liquidación N.º ${d['number']}',
        ),
      ),
      body: SafeArea(
        child: _error != null
            ? Center(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(_error!, textAlign: TextAlign.center),
                    TextButton(
                      onPressed: _load,
                      child: const Text('Reintentar'),
                    ),
                  ],
                ),
              )
            : d == null
            ? const Center(child: CircularProgressIndicator())
            : ListView(
                padding: const EdgeInsets.all(16),
                children: [
                  Text(
                    '${_statusLabels[d['status']] ?? d['status']} · corte ${_dateTime(d['cutAt'])}',
                    style: const TextStyle(
                      fontWeight: FontWeight.w700,
                      fontSize: 15,
                    ),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    switch (d['status']) {
                      'COUNTED' =>
                        'El administrador revisa las diferencias y la cierra. Puedes seguir trabajando.',
                      'CANCELLED' =>
                        'El conteo se anuló${d['finishNote'] == null ? '' : ': ${d['finishNote']}'}. Puedes contar de nuevo.',
                      _ =>
                        'Cerrada por ${d['finishedByName']} el ${_dateTime(d['finishedAt'])}. No tienes que devolver los frascos que conservas.',
                    },
                    style: const TextStyle(color: AppColors.slate),
                  ),
                  if (_n(d, 'pendingIncidents') > 0)
                    Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: Text(
                        '${_n(d, 'pendingIncidents')} dosis por conciliar antes del cierre.',
                      ),
                    ),
                  const SizedBox(height: 12),
                  for (final l in _maps(d['lines']))
                    _line(l, d['status'] == 'CANCELLED'),
                  if (_maps(d['doses']).isNotEmpty) ...[
                    const SizedBox(height: 8),
                    const Text(
                      'Dosis del período',
                      style: TextStyle(fontWeight: FontWeight.w700),
                    ),
                    for (final s in _maps(d['doses']))
                      Padding(
                        padding: const EdgeInsets.only(top: 6),
                        child: Text(
                          '${s['vaccineName']} · ${s['lotNumber'] ?? 'lote sin identificar'}: '
                          '${[if (_n(s, 'consumed') > 0) '${_n(s, 'consumed')} con consumo', if (_n(s, 'documented') > 0) '${_n(s, 'documented')} documentadas', if (_n(s, 'multidosePending') > 0) '${_n(s, 'multidosePending')} multidosis pendientes', if (_n(s, 'cancelled') > 0) '${_n(s, 'cancelled')} anuladas'].join(', ')}',
                          style: const TextStyle(fontSize: 13),
                        ),
                      ),
                  ],
                ],
              ),
      ),
    );
  }
}

/// Fila de una liquidación propia dentro de «Mi custodia».
class LiquidationTile extends StatelessWidget {
  const LiquidationTile({
    super.key,
    required this.liquidation,
    required this.onTap,
  });
  final Map<String, dynamic> liquidation;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Card(
    margin: const EdgeInsets.only(bottom: 8),
    child: ListTile(
      onTap: onTap,
      title: Text('Liquidación N.º ${liquidation['number']}'),
      subtitle: Text(
        [
          _dateTime(liquidation['cutAt']),
          if (liquidation['campaignName'] != null) liquidation['campaignName'],
        ].join(' · '),
      ),
      trailing: Text(
        _statusLabels[liquidation['status']] ?? '${liquidation['status']}',
        style: const TextStyle(fontWeight: FontWeight.w600),
      ),
    ),
  );
}
