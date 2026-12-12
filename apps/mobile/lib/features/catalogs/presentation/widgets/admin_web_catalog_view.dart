import 'package:flutter/material.dart';

import '../../../../app/theme/app_theme.dart';
import '../../../../core/auth/offline_access.dart';
import '../../../auth/domain/entities/auth_user.dart';
import '../../../auth/domain/entities/session_restore_result.dart';
import '../../../inventory/presentation/inventory_controller.dart';
import '../../../inventory/presentation/inventory_form_page.dart';
import '../../../inventory/presentation/pending_follow_ups_page.dart';
import '../../domain/entities/catalog_entities.dart';
import '../catalog_controller.dart';

// THESIS: catálogo y existencias verificables, con acciones sobre cada registro.
// OWN-WORLD: lienzo azul claro, tabla blanca, tinta azul y estados explícitos.
// STORY: buscar vacuna, consultar lotes, abrir su configuración o registrar entrada.
// FIRST VIEWPORT: institución, acciones, búsqueda y tabla con estado de consulta.
// FORM: escritorio administrativo solicitado; los formularios operativos se comparten.
class AdminWebCatalogView extends StatefulWidget {
  const AdminWebCatalogView({
    super.key,
    required this.user,
    required this.controller,
    required this.offline,
    required this.onRefresh,
    required this.onConfigureVaccine,
    required this.onToggleVaccine,
    required this.onEnableAvailable,
    this.stockController,
    this.stockLoaded = false,
    this.onNewVaccine,
    this.onOpenOptions,
    this.initialSubAction,
    this.onSubActionHandled,
  });

  final AuthUser user;
  final CatalogController controller;
  final OfflineAccess offline;
  final Future<void> Function() onRefresh;
  final ValueChanged<Vaccine> onConfigureVaccine;
  final ValueChanged<Vaccine> onToggleVaccine;
  final ValueChanged<Vaccine> onEnableAvailable;
  final InventoryController? stockController;
  final bool stockLoaded;
  final VoidCallback? onNewVaccine;
  final ValueChanged<Vaccine>? onOpenOptions;
  final String? initialSubAction;
  final VoidCallback? onSubActionHandled;

  @override
  State<AdminWebCatalogView> createState() => _AdminWebCatalogViewState();
}

class _AdminWebCatalogViewState extends State<AdminWebCatalogView> {
  late final _search = TextEditingController(text: widget.controller.query);
  final _horizontalScroll = ScrollController();
  bool _enabledOnly = false;
  bool get _online => widget.offline.status == SessionStatus.signedIn;
  bool get _busy => widget.controller.isLoading;
  bool get _institutionAdmin => widget.user.hasRole('ADMIN_INSTITUTION');
  bool get _canWriteStock =>
      _online &&
      !_busy &&
      widget.user.hasPermission('INVENTORY_WRITE') &&
      widget.stockController != null;

  @override
  void initState() {
    super.initState();
    _handleAction();
  }

  @override
  void didUpdateWidget(covariant AdminWebCatalogView oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.initialSubAction != oldWidget.initialSubAction) _handleAction();
  }

  void _handleAction() {
    if (widget.initialSubAction == null) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      if (widget.initialSubAction == 'ajustes' &&
          _online &&
          widget.stockController != null) {
        _open(
          PendingFollowUpsPage(
            controller: widget.stockController!,
            institutionId: widget.user.institution.id,
            online: _online,
            canRead: widget.user.hasPermission('INVENTORY_READ'),
          ),
        );
      }
      widget.onSubActionHandled?.call();
    });
  }

  Future<void> _open(Widget page) async {
    await Navigator.of(context)
        .push(MaterialPageRoute<void>(builder: (_) => page));
    if (mounted && _online) await widget.onRefresh();
  }

  @override
  void dispose() {
    _search.dispose();
    _horizontalScroll.dispose();
    super.dispose();
  }

  bool _enabled(Vaccine v) => _institutionAdmin
      ? widget.controller.institutionEnabled[v.id] ?? true
      : v.active;

  List<Map<String, dynamic>> _lots(Vaccine v) =>
      widget.stockController?.lots
          .where((lot) => lot['vaccineId'] == v.id)
          .toList() ??
      [];

  Future<void> _showLots(Vaccine vaccine) async {
    final lots = _lots(vaccine);
    await showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text('Lotes · ${vaccine.name}'),
        content: SizedBox(
          width: 640,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                if (lots.isEmpty)
                  const Text('No hay lotes registrados para esta vacuna.'),
                for (final lot in lots)
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    title: Text('${lot['lotNumber'] ?? 'Sin número'}'),
                    subtitle: Text(
                      'Vence: ${lot['expiresOn'] ?? 'Sin fecha'} · '
                      '${lot['availableVials'] ?? '—'} frascos disponibles',
                    ),
                    trailing: _canWriteStock
                        ? TextButton(
                            onPressed: () {
                              Navigator.pop(context);
                              _open(
                                InventoryFormPage(
                                  controller: widget.stockController!,
                                  institutionId: widget.user.institution.id,
                                  isLot: false,
                                  lot: lot,
                                ),
                              );
                            },
                            child: const Text('Registrar entrada'),
                          )
                        : null,
                  ),
              ],
            ),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('Cerrar'),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final vaccines = widget.controller.filteredVaccines
        .where((v) => !_enabledOnly || _enabled(v))
        .toList();
    final stockAvailable =
        _online &&
        widget.stockLoaded &&
        widget.stockController?.error == null &&
        widget.stockController != null;
    return Scaffold(
      backgroundColor: AppColors.background,
      body: RefreshIndicator(
        onRefresh: widget.onRefresh,
        child: ListView(
          padding: const EdgeInsets.all(32),
          children: [
            Text(
              widget.user.institution.name,
              style: const TextStyle(
                color: AppColors.success,
                fontWeight: FontWeight.w600,
              ),
            ),
            const SizedBox(height: 8),
            Wrap(
              alignment: WrapAlignment.spaceBetween,
              runSpacing: 16,
              spacing: 24,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  'Inventario y catálogo',
                  style: Theme.of(context).textTheme.headlineSmall,
                ),
                Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  children: [
                    OutlinedButton.icon(
                      onPressed: _busy || !_online ? null : widget.onRefresh,
                      icon: const Icon(Icons.refresh),
                      label: const Text('Actualizar'),
                    ),
                    if (widget.onNewVaccine != null)
                      FilledButton.icon(
                        onPressed: _online && !_busy
                            ? widget.onNewVaccine
                            : null,
                        icon: const Icon(Icons.add),
                        label: const Text('Nueva vacuna'),
                      ),
                    if (widget.user.hasPermission('INVENTORY_WRITE'))
                      FilledButton.icon(
                        onPressed: _canWriteStock
                            ? () => _open(
                                InventoryFormPage(
                                  controller: widget.stockController!,
                                  institutionId: widget.user.institution.id,
                                  isLot: true,
                                ),
                              )
                            : null,
                        icon: const Icon(Icons.add),
                        label: const Text('Registrar lote'),
                      ),
                  ],
                ),
              ],
            ),
            const SizedBox(height: 12),
            const Text(
              'Consulta vacunas, existencias y configuración institucional.',
              style: TextStyle(color: AppColors.slate),
            ),
            const SizedBox(height: 28),
            if (!_online || !stockAvailable) ...[
              Text(
                !_online
                    ? 'Sin conexión: el catálogo puede contener datos guardados. Las existencias requieren consulta online.'
                    : 'Existencias no disponibles. Actualiza para consultar los saldos del depósito.',
                style: const TextStyle(color: AppColors.slate),
              ),
              const SizedBox(height: 16),
            ],
            TextField(
              controller: _search,
              onChanged: widget.controller.setQuery,
              decoration: InputDecoration(
                labelText: 'Buscar vacuna por nombre o código',
                prefixIcon: const Icon(Icons.search),
                suffixIcon: IconButton(
                  tooltip: 'Limpiar búsqueda',
                  onPressed: () {
                    _search.clear();
                    widget.controller.setQuery('');
                  },
                  icon: const Icon(Icons.close),
                ),
              ),
            ),
            const SizedBox(height: 16),
            Wrap(
              spacing: 12,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                FilterChip(
                  label: const Text('Solo habilitadas'),
                  selected: _enabledOnly,
                  onSelected: (value) => setState(() => _enabledOnly = value),
                ),
                Text('${vaccines.length} vacunas en la consulta'),
              ],
            ),
            const SizedBox(height: 16),
            if (_busy) const LinearProgressIndicator(),
            if (widget.controller.error != null)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 20),
                child: Text(
                  widget.controller.error!,
                  style: const TextStyle(color: AppColors.danger),
                ),
              )
            else if (!_busy && vaccines.isEmpty)
              const Padding(
                padding: EdgeInsets.all(32),
                child: Text('No hay vacunas que coincidan con la búsqueda.'),
              )
            else
              Card(
                clipBehavior: Clip.antiAlias,
                child: LayoutBuilder(
                  builder: (context, constraints) {
                    return Scrollbar(
                      controller: _horizontalScroll,
                      thumbVisibility: constraints.maxWidth < 1000,
                      child: SingleChildScrollView(
                        controller: _horizontalScroll,
                        scrollDirection: Axis.horizontal,
                        child: ConstrainedBox(
                          constraints: BoxConstraints(
                            minWidth: constraints.maxWidth,
                          ),
                          child: DataTable(
                            headingRowColor: const WidgetStatePropertyAll(
                              AppColors.surfaceAlt,
                            ),
                            dataRowMinHeight: 64,
                            dataRowMaxHeight: 88,
                            columns: const [
                              DataColumn(label: Text('Vacuna')),
                              DataColumn(label: Text('Código')),
                              DataColumn(label: Text('Estado')),
                              DataColumn(label: Text('Frascos'), numeric: true),
                              DataColumn(label: Text('Acciones')),
                            ],
                            rows: vaccines.map((v) {
                              final stock = _lots(v).fold<int>(
                                0,
                                (sum, lot) =>
                                    sum +
                                    ((lot['availableVials'] as num?)?.toInt() ??
                                        0),
                              );
                              return DataRow(
                                cells: [
                                  DataCell(
                                    SizedBox(width: 220, child: Text(v.name)),
                                  ),
                                  DataCell(Text(v.code)),
                                  DataCell(
                                    Text(
                                      _enabled(v)
                                          ? 'Habilitada'
                                          : 'Deshabilitada',
                                    ),
                                  ),
                                  DataCell(
                                    Text(stockAvailable ? '$stock' : '—'),
                                  ),
                                  DataCell(
                                    Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        TextButton(
                                          onPressed: stockAvailable
                                              ? () => _showLots(v)
                                              : null,
                                          child: const Text('Lotes'),
                                        ),
                                        if (_institutionAdmin)
                                          TextButton(
                                            onPressed: _online && !_busy
                                                ? () => widget
                                                      .onConfigureVaccine(v)
                                                : null,
                                            child: const Text('Configurar'),
                                          ),
                                        if (widget.onOpenOptions != null)
                                          TextButton(
                                            onPressed: _online && !_busy
                                                ? () => widget.onOpenOptions!(v)
                                                : null,
                                            child: const Text('Opciones'),
                                          ),
                                        if (_institutionAdmin &&
                                            widget.user.hasPermission(
                                              'CATALOG_CONFIG_WRITE',
                                            ))
                                          IconButton(
                                            tooltip: _enabled(v)
                                                ? 'Deshabilitar vacuna'
                                                : 'Habilitar vacuna',
                                            onPressed: _online && !_busy
                                                ? () =>
                                                      widget.onToggleVaccine(v)
                                                : null,
                                            icon: Icon(
                                              _enabled(v)
                                                  ? Icons.toggle_on
                                                  : Icons.toggle_off,
                                            ),
                                          ),
                                      ],
                                    ),
                                  ),
                                ],
                              );
                            }).toList(),
                          ),
                        ),
                      ),
                    );
                  },
                ),
              ),
            if (_institutionAdmin &&
                widget.controller.hasAvailableVaccines) ...[
              const SizedBox(height: 28),
              Text(
                'Vacunas disponibles para habilitar',
                style: Theme.of(context).textTheme.titleLarge,
              ),
              const SizedBox(height: 12),
              for (final vaccine in widget.controller.availableVaccines)
                ListTile(
                  title: Text(vaccine.name),
                  trailing: TextButton(
                    onPressed: _online && !_busy
                        ? () => widget.onEnableAvailable(vaccine)
                        : null,
                    child: const Text('Habilitar'),
                  ),
                ),
            ],
          ],
        ),
      ),
    );
  }
}
