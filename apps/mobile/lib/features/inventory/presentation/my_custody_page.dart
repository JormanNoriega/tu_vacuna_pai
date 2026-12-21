import 'package:flutter/material.dart';

import '../../../app/theme/app_theme.dart';
import 'inventory_controller.dart';
import 'my_liquidation_page.dart';

/// «Mi custodia» (doc 18): frascos cerrados registrados a cargo del vacunador, por lote.
///
/// En línea. El saldo sale del libro de custodia: lo aumenta la recepción y lo descuentan
/// las devoluciones, las novedades y, con el consumo activo, las dosis monodosis. Desde
/// aquí el vacunador cuenta su custodia para liquidarla (doc 20). Si hay entregas anteriores sin adoptar, el saldo es
/// incompleto (no cero) hasta que el administrador las revise.
class MyCustodyPage extends StatefulWidget {
  const MyCustodyPage({
    super.key,
    required this.controller,
    required this.institutionId,
    required this.online,
    this.pendingOperations,
  });
  final InventoryController controller;
  final String institutionId;
  final bool online;

  /// Registros locales sin confirmar: impiden contar.
  final PendingOperations? pendingOperations;

  @override
  State<MyCustodyPage> createState() => _MyCustodyPageState();
}

class _MyCustodyPageState extends State<MyCustodyPage> {
  bool _loading = true;
  String? _error;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) _load();
    });
  }

  Future<void> _load() async {
    if (!widget.online) {
      setState(() => _loading = false);
      return;
    }
    setState(() {
      _loading = true;
      _error = null;
    });
    await widget.controller.loadMyCustody(widget.institutionId);
    if (!mounted) return;
    setState(() {
      _error = widget.controller.error;
      _loading = false;
    });
  }

  Future<void> _count() async {
    final sent = await Navigator.of(context).push<bool>(
      MaterialPageRoute(
        builder: (_) => LiquidationCountPage(
          controller: widget.controller,
          institutionId: widget.institutionId,
          pendingOperations: widget.pendingOperations,
        ),
      ),
    );
    if (!mounted) return;
    if (sent == true) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('Conteo enviado. El administrador lo revisará.'),
        ),
      );
    }
    await _load();
  }

  void _openLiquidation(Map<String, dynamic> liquidation) =>
      Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => LiquidationDetailPage(
            controller: widget.controller,
            institutionId: widget.institutionId,
            liquidationId: '${liquidation['id']}',
          ),
        ),
      );

  Future<void> _openLedger(Map<String, dynamic> custody) async {
    final movements = await widget.controller.loadMyCustodyMovements(
      widget.institutionId,
      '${custody['id']}',
    );
    if (!mounted) return;
    if (movements == null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            widget.controller.error ?? 'No se pudo consultar el libro.',
          ),
        ),
      );
      return;
    }
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => _LedgerSheet(custody: custody, movements: movements),
    );
  }

  @override
  Widget build(BuildContext context) {
    final custodies = widget.controller.myCustody;
    final incomplete = custodies.any((c) => c['complete'] == false);
    final held = custodies.fold<int>(
      0,
      (n, c) => n + ((c['heldVials'] as num?)?.toInt() ?? 0),
    );
    return Scaffold(
      backgroundColor: const Color(0xFFF8FAFC),
      appBar: AppBar(title: const Text('Mi custodia por lote')),
      body: RefreshIndicator(
        onRefresh: _load,
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            if (!widget.online)
              const _Notice(
                text: 'Sin conexión. La custodia se consulta en línea.',
                warning: true,
              )
            else if (_loading)
              const Padding(
                padding: EdgeInsets.all(32),
                child: Center(child: CircularProgressIndicator()),
              )
            else if (_error != null)
              _Notice(text: _error!, warning: true, onRetry: _load)
            else ...[
              _Notice(
                text: incomplete
                    ? 'Tienes $held frascos registrados, pero hay entregas anteriores que el administrador aún no revisa: tu saldo está incompleto.'
                    : 'Tienes $held frascos cerrados registrados. Desde que tu institución activa el '
                      'consumo, cada dosis monodosis aplicada descuenta un frasco.',
                warning: incomplete,
              ),
              const SizedBox(height: 12),
              if (custodies.isEmpty)
                const Padding(
                  padding: EdgeInsets.all(24),
                  child: Text(
                    'No tienes frascos ni entregas pendientes.',
                    textAlign: TextAlign.center,
                    style: TextStyle(color: AppColors.slate),
                  ),
                ),
              for (final c in custodies)
                _CustodyCard(custody: c, onTap: () => _openLedger(c)),
              const SizedBox(height: 4),
              FilledButton.icon(
                onPressed: _count,
                icon: const Icon(Icons.fact_check_outlined, size: 18),
                label: const Text('Contar mi custodia'),
              ),
              if (widget.controller.myLiquidations.isNotEmpty) ...[
                const SizedBox(height: 16),
                const Text('Mis liquidaciones',
                    style: TextStyle(fontWeight: FontWeight.w700, fontSize: 15)),
                const SizedBox(height: 8),
                for (final q in widget.controller.myLiquidations.take(10))
                  LiquidationTile(
                    liquidation: q,
                    onTap: () => _openLiquidation(q),
                  ),
              ],
              if (widget.controller.myConsumptionIncidents.isNotEmpty) ...[
                const SizedBox(height: 16),
                const Text('Dosis por conciliar',
                    style: TextStyle(fontWeight: FontWeight.w700, fontSize: 15)),
                const SizedBox(height: 4),
                const Text(
                  'Están registradas; el administrador revisa su efecto en las existencias.',
                  style: TextStyle(color: AppColors.slate, fontSize: 13),
                ),
                const SizedBox(height: 8),
                for (final d in widget.controller.myConsumptionIncidents)
                  _IncidentTile(dose: d),
              ],
            ],
          ],
        ),
      ),
    );
  }
}

class _CustodyCard extends StatelessWidget {
  const _CustodyCard({required this.custody, required this.onTap});
  final Map<String, dynamic> custody;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final c = custody;
    final complete = c['complete'] != false;
    int n(String key) => (c[key] as num?)?.toInt() ?? 0;
    return Card(
      margin: const EdgeInsets.only(bottom: 10),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: const BorderSide(color: Color(0xFFE2E8F0)),
      ),
      elevation: 0,
      child: InkWell(
        borderRadius: BorderRadius.circular(14),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(
                      '${c['vaccineName']}',
                      style: const TextStyle(
                        fontWeight: FontWeight.w700,
                        fontSize: 15,
                      ),
                    ),
                  ),
                  Text(
                    '${n('heldVials')} frascos',
                    style: const TextStyle(
                      fontWeight: FontWeight.w700,
                      color: Color(0xFF2563EB),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 4),
              Text(
                'Lote ${c['lotNumber']} · vence ${c['expiresOn']} · ${n('dosesPerVial')} dosis/frasco',
                style: const TextStyle(fontSize: 12.5, color: AppColors.slate),
              ),
              if (n('returnsInTransitVials') > 0 ||
                  n('inTransitToVaccinatorVials') > 0) ...[
                const SizedBox(height: 4),
                Text(
                  [
                    if (n('returnsInTransitVials') > 0)
                      '${n('returnsInTransitVials')} devueltos en camino al depósito',
                    if (n('inTransitToVaccinatorVials') > 0)
                      '${n('inTransitToVaccinatorVials')} por recibir',
                  ].join(' · '),
                  style: const TextStyle(
                    fontSize: 12.5,
                    color: AppColors.slate,
                  ),
                ),
              ],
              if (!complete) ...[
                const SizedBox(height: 6),
                Text(
                  '${n('unadoptedAssignments')} entregas anteriores sin revisar: saldo incompleto',
                  style: const TextStyle(
                    fontSize: 12.5,
                    color: Color(0xFFB45309),
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

const _movementLabels = {
  'RECEIPT_IN': 'Recepción',
  'RETURN_OUT': 'Devolución declarada',
  'INCIDENT_OUT': 'Novedad',
  'HISTORICAL_OPENING': 'Entrega anterior adoptada',
  'ADOPTION_CORRECTION_IN': 'Corrección (+)',
  'ADOPTION_CORRECTION_OUT': 'Corrección (−)',
  'CONSUMPTION_OPEN': 'Dosis aplicada (frasco abierto)',
  'CONSUMPTION_REVERSAL_IN': 'Consumo revertido',
  'CUSTODY_ADJUSTMENT_IN': 'Ajuste de liquidación (+)',
  'CUSTODY_ADJUSTMENT_OUT': 'Ajuste de liquidación (−)',
};

const _reasonLabels = {
  'LOT_UNRESOLVED': 'Lote provisional sin identificar',
  'NOT_IN_CUSTODY': 'Lote fuera de tu custodia',
  'NO_BALANCE': 'Sin frascos en tu custodia',
  'CUSTODY_INCOMPLETE': 'Custodia incompleta',
  'EXPIRED_LOT': 'Lote vencido a la fecha de aplicación',
  'AFTER_LIQUIDATION': 'Anterior a una liquidación ya cerrada',
};

class _IncidentTile extends StatelessWidget {
  const _IncidentTile({required this.dose});
  final Map<String, dynamic> dose;

  @override
  Widget build(BuildContext context) {
    final critical = dose['critical'] == true;
    final multidose = dose['state'] == 'MULTIDOSE_PENDING';
    final applied = DateTime.tryParse('${dose['appliedAt']}')?.toLocal();
    final reason = multidose
        ? 'Multidosis: pendiente de reglas de consumo'
        : _reasonLabels[dose['reason']] ?? (dose['doseCancelled'] == true ? 'Dosis anulada en revisión' : 'Pendiente');
    return Card(
      margin: const EdgeInsets.only(bottom: 8),
      child: ListTile(
        leading: Icon(
          critical ? Icons.error_outline : Icons.pending_actions_outlined,
          color: critical ? Theme.of(context).colorScheme.error : AppColors.slate,
        ),
        title: Text('${dose['vaccineName']} · lote ${dose['lotNumber'] ?? 'sin lote'}'),
        subtitle: Text([
          reason,
          if (applied != null)
            '${applied.day.toString().padLeft(2, '0')}/${applied.month.toString().padLeft(2, '0')}/${applied.year}',
        ].join(' · ')),
      ),
    );
  }
}

class _LedgerSheet extends StatelessWidget {
  const _LedgerSheet({required this.custody, required this.movements});
  final Map<String, dynamic> custody;
  final List<Map<String, dynamic>> movements;

  @override
  Widget build(BuildContext context) => SafeArea(
    child: Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            '${custody['vaccineName']} · lote ${custody['lotNumber']}',
            style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16),
          ),
          const SizedBox(height: 8),
          if (movements.isEmpty)
            const Text(
              'Sin movimientos registrados.',
              style: TextStyle(color: AppColors.slate),
            ),
          Flexible(
            child: ListView(
              shrinkWrap: true,
              children: [
                for (final m in movements)
                  ListTile(
                    dense: true,
                    contentPadding: EdgeInsets.zero,
                    title: Text(_movementLabels[m['kind']] ?? '${m['kind']}'),
                    subtitle: Text(
                      '${m['recordedAt']}'
                          .replaceFirst('T', ' ')
                          .split('.')
                          .first,
                    ),
                    trailing: Text(
                      '${((m['signedVials'] as num?) ?? 0) > 0 ? '+' : ''}${m['signedVials']} → ${m['balanceAfter']}',
                      style: const TextStyle(fontWeight: FontWeight.w600),
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    ),
  );
}

class _Notice extends StatelessWidget {
  const _Notice({required this.text, this.warning = false, this.onRetry});
  final String text;
  final bool warning;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.all(12),
    decoration: BoxDecoration(
      color: warning ? const Color(0xFFFFFBEB) : const Color(0xFFEFF6FF),
      borderRadius: BorderRadius.circular(12),
      border: Border.all(
        color: warning ? const Color(0xFFFDE68A) : const Color(0xFFBFDBFE),
      ),
    ),
    child: Row(
      children: [
        Expanded(child: Text(text, style: const TextStyle(fontSize: 13.5))),
        if (onRetry != null)
          TextButton(onPressed: onRetry, child: const Text('Reintentar')),
      ],
    ),
  );
}
