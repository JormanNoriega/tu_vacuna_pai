import 'package:flutter/material.dart';

import '../../../../app/theme/app_theme.dart';
import '../../../../app/widgets/clinical_components.dart';
import '../../../../core/auth/offline_access.dart';
import '../../../../core/presentation/widgets/app_snackbar.dart';
import '../../../../core/utils/document_input.dart';
import '../../../../core/widgets/admin_page_header.dart';
import '../../../auth/domain/entities/session_restore_result.dart';
import '../../../patients/domain/entities/patient.dart';
import '../../../patients/presentation/pages/patient_detail_page.dart';
import '../../../patients/presentation/patient_detail_controller.dart';
import '../../../reports/presentation/export_report_controller.dart';
import '../history_controller.dart';

enum _HistoryWebTab {
  registroGeneral,
  expediente,
  reportes,
}

/// Vista de Escritorio / Web para el Administrador del módulo Historial Clínico.
///
/// Proporciona:
/// 1. Registro General de Atenciones y Dosis (Consulta Institucional con filtros avanzados).
/// 2. Búsqueda y Expediente Clínico (Carnet Digital de Vacunación PAI).
/// 3. Exportación del registro diario PAI.
///
/// Implementado sobre un SingleChildScrollView con scroll natural y vista expandida,
/// permitiendo visualizar la lista de atenciones completa con holgura.
class AdminWebHistoryView extends StatefulWidget {
  const AdminWebHistoryView({
    super.key,
    required this.controller,
    required this.patientDetailController,
    required this.offline,
    required this.institutionId,
    required this.institutionName,
    required this.userId,
    required this.isAdmin,
    this.exportReportController,
    this.initialSubAction,
    this.onSubActionHandled,
  });

  final HistoryController controller;
  final PatientDetailController patientDetailController;
  final OfflineAccess offline;
  final String institutionId;
  final String institutionName;
  final String userId;
  final bool isAdmin;
  final ExportReportController? exportReportController;
  final String? initialSubAction;
  final VoidCallback? onSubActionHandled;

  @override
  State<AdminWebHistoryView> createState() => _AdminWebHistoryViewState();
}

class _AdminWebHistoryViewState extends State<AdminWebHistoryView> {
  _HistoryWebTab _activeTab = _HistoryWebTab.registroGeneral;

  // Filtros de la pestaña de Registro General
  final TextEditingController _searchFilterController = TextEditingController();
  final _tableScroll = ScrollController();
  String _selectedVaccineFilter = 'TODAS';
  late DateTimeRange _dateRange;
  int _currentPage = 0;
  bool _isLoadingGeneral = false;
  String? _generalError;
  List<Map<String, dynamic>> _realItems = [];
  bool _hasNextReal = false;

  // Búsqueda de paciente en Expediente Clínico
  final TextEditingController _docNumberController = TextEditingController();
  String _selectedDocType = 'CC';
  bool _isSearchingPatient = false;
  Patient? _activePatient;
  List<Map<String, dynamic>> _activePatientDoses = [];

  // Pestaña de Exportación
  DateTime _exportStart = DateTime.now().subtract(const Duration(days: 30));
  DateTime _exportEnd = DateTime.now();
  String _exportFormat = 'xlsx';

  @override
  void initState() {
    super.initState();

    final now = DateTime.now();
    final today = DateTime(now.year, now.month, now.day);
    _dateRange = DateTimeRange(
      start: today.subtract(const Duration(days: 365)),
      end: today,
    );

    _handleInitialSubAction();
    _loadGeneralHistory(0);
    widget.controller.loadDocumentTypes();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      widget.exportReportController?.setDateRange(
        _exportStart, _exportEnd, institutionId: widget.institutionId,
      );
    });
  }

  void _handleInitialSubAction() {
    if (widget.initialSubAction != null) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted) return;
        switch (widget.initialSubAction) {
          case 'expediente':
          case 'busqueda':
            setState(() => _activeTab = _HistoryWebTab.expediente);
            break;
          case 'exportar':
          case 'reportes':
            setState(() => _activeTab = _HistoryWebTab.reportes);
            break;
          default:
            setState(() => _activeTab = _HistoryWebTab.registroGeneral);
        }
        widget.onSubActionHandled?.call();
      });
    }
  }

  @override
  void didUpdateWidget(AdminWebHistoryView oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.initialSubAction != null &&
        widget.initialSubAction != oldWidget.initialSubAction) {
      _handleInitialSubAction();
    }
  }

  @override
  void dispose() {
    _tableScroll.dispose();
    _searchFilterController.dispose();
    _docNumberController.dispose();
    super.dispose();
  }

  Future<void> _loadGeneralHistory(int page) async {
    setState(() {
      _isLoadingGeneral = true;
      _generalError = null;
      _currentPage = page;
    });

    try {
      final end = DateTime(
        _dateRange.end.year,
        _dateRange.end.month,
        _dateRange.end.day + 1,
      );
      final result = await widget.controller.recentPage(
        admin: widget.isAdmin,
        institutionId: widget.institutionId,
        userId: widget.userId,
        from: _dateRange.start,
        to: end,
        page: page,
        offline: widget.offline.status != SessionStatus.signedIn,
      );
      if (!mounted) return;
      setState(() {
        _realItems = (result['items'] as List)
            .map((item) => Map<String, dynamic>.from(item as Map))
            .toList();
        _hasNextReal = result['hasNext'] == true;
      });
    } catch (_) {
      if (mounted) {
        setState(() {
          _generalError = 'No se pudieron consultar las atenciones.';
          _realItems = [];
          _hasNextReal = false;
        });
      }
    } finally {
      if (mounted) setState(() => _isLoadingGeneral = false);
    }
  }

  Future<void> _pickDateRange() async {
    final now = DateTime.now();
    final picked = await showDateRangePicker(
      context: context,
      firstDate: DateTime(2020),
      lastDate: DateTime(now.year, now.month, now.day),
      initialDateRange: _dateRange,
      helpText: 'Seleccionar período de atenciones',
    );
    if (picked != null && mounted) {
      setState(() => _dateRange = picked);
      await _loadGeneralHistory(0);
    }
  }

  Future<void> _searchPatient() async {
    final docNumber = _docNumberController.text.trim();
    if (docNumber.isEmpty) {
      AppSnackbar.warning(context, 'Ingresa el número de documento.');
      return;
    }

    if (_isSearchingPatient) return;
    setState(() {
      _isSearchingPatient = true;
      _activePatient = null;
      _activePatientDoses = [];
    });

    try {
      await widget.controller.loadHistory(
        documentType: _selectedDocType,
        documentNumber: docNumber,
      );
      if (!mounted) return;
      if (widget.controller.error != null) {
        AppSnackbar.error(context, widget.controller.error!);
        return;
      }

      if (widget.controller.patient != null) {
        setState(() {
          _activePatient = widget.controller.patient;
          _activePatientDoses = widget.controller.history.expand((a) {
            final doses = a.doses;
            return doses.map((d) => {
              'stage': 'Historial Clínico',
              'date': _formatIsoDate(a.attentionDate),
              'vaccine': d.vaccineNameSnapshot,
              'dose': d.doseLabelSnapshot,
              'lot': d.lotNumber ?? 'Lote N/A',
              'institution': 'Institución no informada',
              'vaccinator': 'Vacunador no informado',
              'via': 'No informada',
            });
          }).toList();
        });
      } else {
        setState(() {
          _activePatient = null;
          _activePatientDoses = [];
        });
        AppSnackbar.warning(context, 'No se encontró paciente con documento $docNumber.');
      }
    } catch (_) {
      if (mounted) {
        setState(() {
          _activePatient = null;
          _activePatientDoses = [];
        });
        AppSnackbar.error(context, 'Error al consultar el expediente del paciente.');
      }
    } finally {
      if (mounted) setState(() => _isSearchingPatient = false);
    }
  }

  void _loadPatient(String docType, String docNumber) {
    _selectedDocType = docType;
    _docNumberController.text = docNumber;
    _searchPatient();
  }

  String _formatDate(DateTime d) =>
      '${d.day.toString().padLeft(2, '0')}/${d.month.toString().padLeft(2, '0')}/${d.year}';

  String _formatIsoDate(DateTime? d) {
    if (d == null) return '';
    return '${d.day.toString().padLeft(2, '0')}/${d.month.toString().padLeft(2, '0')}/${d.year}';
  }

  // ===========================================================================
  // Build Principal: SingleChildScrollView holgado y responsive
  // ===========================================================================
  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      body: SingleChildScrollView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: EdgeInsets.all(MediaQuery.sizeOf(context).width < 600 ? 16 : 32),
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 1400),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _buildHeader(),
                const SizedBox(height: 20),
                _buildTabBar(),
                const SizedBox(height: 22),
                if (_activeTab == _HistoryWebTab.registroGeneral &&
                    _realItems.isNotEmpty && !_isLoadingGeneral &&
                    _generalError == null) ...[
                  _buildKpisBar(),
                  const SizedBox(height: 22),
                ],
                switch (_activeTab) {
                  _HistoryWebTab.registroGeneral => _buildGeneralHistoryTab(),
                  _HistoryWebTab.expediente => _buildClinicalRecordTab(),
                  _HistoryWebTab.reportes => widget.exportReportController == null
                      ? _buildExportReportsTab()
                      : AnimatedBuilder(
                          animation: widget.exportReportController!,
                          builder: (_, _) => _buildExportReportsTab(),
                        ),
                },
                const SizedBox(height: 40),
              ],
            ),
          ),
        ),
      ),
    );
  }

  // ===========================================================================
  // 1. Header Superior
  // ===========================================================================
  Widget _buildHeader() {
    return AdminPageHeader(
      institution: widget.institutionName,
      title: 'Pacientes e historial',
      description:
          'Consulta atenciones, abre el expediente de un paciente o exporta registros.',
      actions: [
        OutlinedButton.icon(
          onPressed: () => setState(() => _activeTab = _HistoryWebTab.reportes),
          icon: const Icon(Icons.file_download_outlined, size: 18),
          label: const Text('Exportar reporte'),
          style: OutlinedButton.styleFrom(backgroundColor: AppColors.surface),
        ),
        FilledButton.icon(
          onPressed: _isLoadingGeneral
              ? null
              : () => _loadGeneralHistory(_currentPage),
          icon: const Icon(Icons.refresh_rounded, size: 18),
          label: const Text('Actualizar'),
          style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
        ),
      ],
    );
  }

  // ===========================================================================
  // 2. Fila de KPIs Operativos
  // ===========================================================================
  Widget _buildKpisBar() {
    final totalDoses = _realItems.fold<int>(0, (acc, item) {
      final doses = item['doses'] as List? ?? [];
      return acc + doses.length;
    });

    final uniqueVaccines = <String>{};
    for (final item in _realItems) {
      final doses = item['doses'] as List? ?? [];
      for (final d in doses) {
        if (d is Map && d['vaccine'] != null) {
          uniqueVaccines.add(d['vaccine'].toString());
        }
      }
    }

    final cards = [
      _buildKpiCard(
        title: 'Dosis Aplicadas',
        value: '$totalDoses',
        subtitle: 'En esta página',
        icon: Icons.vaccines_rounded,
        color: AppColors.primary,
      ),
      _buildKpiCard(
        title: 'Atenciones consultadas',
        value: '${_realItems.length}',
        subtitle: 'En esta página',
        icon: Icons.people_alt_rounded,
        color: Colors.indigo,
      ),
      _buildKpiCard(
        title: 'Biológicos Aplicados',
        value: '${uniqueVaccines.length}',
        subtitle: 'En esta página',
        icon: Icons.medication_liquid_rounded,
        color: AppColors.success,
      ),
    ];

    return LayoutBuilder(
      builder: (context, constraints) {
        if (constraints.maxWidth < 650) {
          return Column(
            children: [
              for (int i = 0; i < cards.length; i++) ...[
                if (i > 0) const SizedBox(height: 12),
                cards[i],
              ],
            ],
          );
        }

        return Row(
          children: [
            for (int i = 0; i < cards.length; i++) ...[
              if (i > 0) const SizedBox(width: 16),
              Expanded(child: cards[i]),
            ],
          ],
        );
      },
    );
  }

  Widget _buildKpiCard({
    required String title,
    required String value,
    required String subtitle,
    required IconData icon,
    required Color color,
  }) {
    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.border),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.02),
            blurRadius: 8,
            offset: const Offset(0, 3),
          ),
        ],
      ),
      child: Row(
        children: [
          Container(
            width: 44,
            height: 44,
            decoration: BoxDecoration(
              color: color.withValues(alpha: 0.12),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Icon(icon, color: color, size: 22),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  value,
                  style: const TextStyle(
                    fontSize: 20,
                    fontWeight: FontWeight.bold,
                    color: AppColors.ink,
                  ),
                ),
                Text(
                  title,
                  style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: AppColors.slate),
                ),
                Text(
                  subtitle,
                  style: TextStyle(fontSize: 11, color: AppColors.slate.withValues(alpha: 0.8)),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  // ===========================================================================
  // 3. Barra de Navegación por Pestañas
  // ===========================================================================
  Widget _buildTabBar() {
    return Container(
      decoration: const BoxDecoration(
        border: Border(
          bottom: BorderSide(color: AppColors.border, width: 1),
        ),
      ),
      child: Wrap(
        spacing: 12,
        children: [
          _buildTabItem(
            tab: _HistoryWebTab.registroGeneral,
            label: 'Registro de dosis',
            icon: Icons.table_chart_outlined,
            badgeCount: _realItems.length,
          ),
          _buildTabItem(
            tab: _HistoryWebTab.expediente,
            label: 'Expediente clínico',
            icon: Icons.badge_outlined,
          ),
          _buildTabItem(
            tab: _HistoryWebTab.reportes,
            label: 'Reportes',
            icon: Icons.download_for_offline_outlined,
          ),
        ],
      ),
    );
  }

  Widget _buildTabItem({
    required _HistoryWebTab tab,
    required String label,
    required IconData icon,
    int? badgeCount,
  }) {
    final isSelected = _activeTab == tab;
    return InkWell(
      onTap: () => setState(() => _activeTab = tab),
      borderRadius: const BorderRadius.vertical(top: Radius.circular(8)),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        decoration: BoxDecoration(
          border: Border(
            bottom: BorderSide(
              color: isSelected ? AppColors.primary : Colors.transparent,
              width: 3,
            ),
          ),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              icon,
              size: 19,
              color: isSelected ? AppColors.primary : AppColors.slate,
            ),
            const SizedBox(width: 8),
            Text(
              label,
              style: TextStyle(
                fontSize: 14,
                fontWeight: isSelected ? FontWeight.bold : FontWeight.w500,
                color: isSelected ? AppColors.primary : AppColors.slate,
              ),
            ),
            if (badgeCount != null && badgeCount > 0) ...[
              const SizedBox(width: 8),
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                decoration: BoxDecoration(
                  color: isSelected ? AppColors.primary : const Color(0xFFE2E8F0),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Text(
                  '$badgeCount',
                  style: TextStyle(
                    fontSize: 11,
                    fontWeight: FontWeight.bold,
                    color: isSelected ? Colors.white : AppColors.ink,
                  ),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  // ===========================================================================
  // Pestaña 1: Registro General de Dosis y Atenciones (Desplegado Holgado)
  // ===========================================================================
  Widget _buildGeneralHistoryTab() {
    final filteredItems = _applyFilters(_realItems);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Barra de Filtros
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: AppColors.surface,
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: AppColors.border),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: 0.02),
                blurRadius: 8,
                offset: const Offset(0, 2),
              ),
            ],
          ),
          child: LayoutBuilder(
            builder: (context, constraints) {
              final isNarrow = constraints.maxWidth < 920;
              final searchField = TextField(
                controller: _searchFilterController,
                decoration: InputDecoration(
                  hintText: 'Buscar por paciente, documento o lote...',
                  prefixIcon: const Icon(Icons.search_rounded, size: 20),
                  suffixIcon: _searchFilterController.text.isNotEmpty
                      ? IconButton(
                          icon: const Icon(Icons.clear_rounded, size: 18),
                          onPressed: () => setState(() => _searchFilterController.clear()),
                        )
                      : null,
                  contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
                  border: OutlineInputBorder(borderRadius: BorderRadius.circular(8)),
                ),
                style: const TextStyle(fontSize: 13),
                onChanged: (_) => setState(() {}),
              );

              final datePicker = InkWell(
                onTap: _pickDateRange,
                borderRadius: BorderRadius.circular(8),
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
                  decoration: BoxDecoration(
                    border: Border.all(color: AppColors.border),
                    borderRadius: BorderRadius.circular(8),
                    color: const Color(0xFFF8FAFC),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      const Icon(Icons.calendar_today_rounded, size: 16, color: AppColors.primary),
                      const SizedBox(width: 8),
                      Flexible(
                        child: Text(
                          '${_formatDate(_dateRange.start)} – ${_formatDate(_dateRange.end)}',
                          style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: AppColors.ink),
                        ),
                      ),
                      const SizedBox(width: 6),
                      const Icon(Icons.arrow_drop_down_rounded, size: 18, color: AppColors.slate),
                    ],
                  ),
                ),
              );

              final vaccineFilter = SizedBox(
                width: isNarrow ? 200 : 220,
                child: DropdownButtonFormField<String>(
                  initialValue: _selectedVaccineFilter,
                  isExpanded: true,
                  decoration: InputDecoration(
                    contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 11),
                    border: OutlineInputBorder(borderRadius: BorderRadius.circular(8)),
                    labelText: 'Biológico',
                  ),
                  items: const [
                    DropdownMenuItem(value: 'TODAS', child: Text('Todos los biológicos', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'Pentavalente', child: Text('Pentavalente', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'Polio', child: Text('Polio (IPV)', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'Triple Viral', child: Text('Triple Viral (SRP)', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'Influenza', child: Text('Influenza Estacional', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'VPH', child: Text('VPH (Papiloma)', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'DPT', child: Text('DPT', style: TextStyle(fontSize: 12))),
                  ],
                  onChanged: (val) => setState(() => _selectedVaccineFilter = val ?? 'TODAS'),
                ),
              );

              if (isNarrow) {
                return Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    searchField,
                    const SizedBox(height: 12),
                    Wrap(
                      spacing: 12,
                      runSpacing: 10,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        datePicker,
                        vaccineFilter,
                      ],
                    ),
                  ],
                );
              }

              return Row(
                children: [
                  Expanded(flex: 3, child: searchField),
                  const SizedBox(width: 14),
                  datePicker,
                  const SizedBox(width: 14),
                  vaccineFilter,
                ],
              );
            },
          ),
        ),
        const SizedBox(height: 18),

        // Tabla de Datos Desplegada hacia abajo
        Container(
          decoration: BoxDecoration(
            color: AppColors.surface,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AppColors.border),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: 0.02),
                blurRadius: 10,
                offset: const Offset(0, 3),
              ),
            ],
          ),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(14),
            child: LayoutBuilder(
              builder: (context, constraints) {
                Widget tableContent = Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _buildGeneralTableHeader(),
                    const Divider(height: 1, thickness: 1, color: AppColors.border),
                    for (var i = 0; i < filteredItems.length; i++) ...[
                      if (i > 0) const Divider(height: 1, color: AppColors.border),
                      _buildGeneralTableRow(filteredItems[i]),
                    ],
                  ],
                );

                if (constraints.maxWidth < 960) {
                  tableContent = Scrollbar(
                    controller: _tableScroll,
                    thumbVisibility: true,
                    child: SingleChildScrollView(
                      controller: _tableScroll,
                      scrollDirection: Axis.horizontal,
                      child: SizedBox(
                        width: 960,
                        child: tableContent,
                      ),
                    ),
                  );
                }

                return Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    if (_isLoadingGeneral)
                      const LinearProgressIndicator()
                    else if (_generalError != null)
                      Padding(
                        padding: const EdgeInsets.all(24),
                        child: Column(
                          children: [
                            Text(_generalError!, textAlign: TextAlign.center),
                            TextButton(
                              onPressed: () => _loadGeneralHistory(_currentPage),
                              child: const Text('Reintentar'),
                            ),
                          ],
                        ),
                      )
                    else ...[
                      if (filteredItems.isEmpty)
                        const Padding(
                          padding: EdgeInsets.all(24),
                          child: Text(
                            'No hay atenciones en esta página con los filtros seleccionados.',
                            textAlign: TextAlign.center,
                            style: TextStyle(color: AppColors.slate),
                          ),
                        )
                      else
                        tableContent,
                      const Divider(height: 1),
                      _buildPaginationBar(filteredItems.length),
                    ],
                  ],
                );
              },
            ),
          ),
        ),
      ],
    );
  }

  List<Map<String, dynamic>> _applyFilters(List<Map<String, dynamic>> items) {
    final query = _searchFilterController.text.trim().toLowerCase();
    return items.where((item) {
      final pName = (item['patientName'] ?? '').toString().toLowerCase();
      final doc = (item['document'] ?? '').toString().toLowerCase();
      final doses = (item['doses'] as List? ?? []);
      final matchesDose = doses.whereType<Map>().any((dose) =>
          (dose['vaccine']?.toString().toLowerCase().contains(query) ?? false) ||
          (dose['lot']?.toString().toLowerCase().contains(query) ?? false));

      // Filtro de texto
      if (query.isNotEmpty) {
        if (!pName.contains(query) && !doc.contains(query) && !matchesDose) {
          return false;
        }
      }

      // Filtro de biológico
      if (_selectedVaccineFilter != 'TODAS') {
        final match = doses.any((d) {
          final vName = (d is Map ? d['vaccine'] : '')?.toString() ?? '';
          return vName.toLowerCase().contains(_selectedVaccineFilter.toLowerCase());
        });
        if (!match) return false;
      }

      return true;
    }).toList();
  }

  Widget _buildGeneralTableHeader() {
    return Container(
      color: const Color(0xFFF1F5F9),
      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 14),
      child: const Row(
        children: [
          SizedBox(width: 105, child: Text('Fecha y Hora', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 12.5, color: AppColors.ink))),
          SizedBox(width: 12),
          Expanded(flex: 2, child: Text('Paciente / Documento', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 12.5, color: AppColors.ink))),
          SizedBox(width: 14),
          Expanded(flex: 3, child: Text('Biológicos y Dosis Aplicadas', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 12.5, color: AppColors.ink))),
          SizedBox(width: 14),
          Expanded(flex: 2, child: Center(child: Text('Vacunador Responsable', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 12.5, color: AppColors.ink)))),
          SizedBox(width: 12),
          SizedBox(width: 120, child: Center(child: Text('Estado', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 12.5, color: AppColors.ink)))),
          SizedBox(width: 14),
          SizedBox(width: 80, child: Center(child: Text('Acciones', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 12.5, color: AppColors.ink)))),
        ],
      ),
    );
  }

  Widget _buildGeneralTableRow(Map<String, dynamic> item) {
    final rawDate = item['date']?.toString();
    final date = DateTime.tryParse(rawDate ?? '')?.toLocal();
    final patientName = item['patientName'] ?? 'Paciente';
    final document = item['document'] ?? '';
    final age = item['age'] ?? '';
    final regime = item['regime'] ?? '';
    final doses = (item['doses'] as List? ?? []);
    final vaccinator = item['professionalName']?.toString() ?? '—';
    final patientId = item['patientId']?.toString();
    final (status, tone) = switch (item['status']) {
      'COMPLETED' => ('Completada', StatusTone.applied),
      'CANCELLED' => ('Anulada', StatusTone.cancelled),
      'DRAFT' => ('Borrador', StatusTone.draft),
      _ => (item['status']?.toString() ?? 'No informado', StatusTone.neutral),
    };

    return Container(
      color: Colors.white,
      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 14),
      child: Row(
        children: [
          // 1. Fecha y Hora
          SizedBox(
            width: 105,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  date == null ? '—' : _formatDate(date),
                  style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 12.5, color: AppColors.ink),
                ),
                const SizedBox(height: 2),
                if (date != null) Text(
                  '${date.hour.toString().padLeft(2, '0')}:${date.minute.toString().padLeft(2, '0')} hrs',
                  style: const TextStyle(fontSize: 11, color: AppColors.slate),
                ),
              ],
            ),
          ),
          const SizedBox(width: 12),

          // 2. Paciente / Documento en 4 renglones ordenados
          Expanded(
            flex: 2,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // Renglón 1: Nombre completo
                Text(
                  patientName,
                  style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 13, color: AppColors.ink),
                  overflow: TextOverflow.ellipsis,
                ),
                const SizedBox(height: 2),
                // Renglón 2: Documento
                Text(
                  document,
                  style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w600, color: AppColors.slate),
                  overflow: TextOverflow.ellipsis,
                ),
                if (age.isNotEmpty) ...[
                  const SizedBox(height: 2),
                  // Renglón 3: Edad
                  Text(
                    age,
                    style: const TextStyle(fontSize: 11, color: AppColors.slate),
                    overflow: TextOverflow.ellipsis,
                  ),
                ],
                if (regime.isNotEmpty) ...[
                  const SizedBox(height: 2),
                  // Renglón 4: IPS / Régimen de salud
                  Text(
                    regime,
                    style: TextStyle(fontSize: 10.5, color: AppColors.slate.withValues(alpha: 0.85)),
                    overflow: TextOverflow.ellipsis,
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(width: 14),

          // 3. Biológicos y Dosis Aplicadas (rodado hacia la izquierda)
          Expanded(
            flex: 3,
            child: Wrap(
              spacing: 6,
              runSpacing: 5,
              children: doses.whereType<Map>().map((d) {
                final vaccine = d['vaccine']?.toString() ?? 'Biológico no informado';
                final label = d['label']?.toString().trim() ?? '';
                final lot = d['lot']?.toString().trim() ?? '';
                return Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3.5),
                  decoration: BoxDecoration(
                    color: AppColors.primarySoft,
                    borderRadius: BorderRadius.circular(6),
                    border: Border.all(color: AppColors.primary.withValues(alpha: 0.2)),
                  ),
                  child: Text(
                    [vaccine, if (label.isNotEmpty) label, if (lot.isNotEmpty) 'Lote $lot'].join(' · '),
                    style: const TextStyle(fontSize: 11, fontWeight: FontWeight.w600, color: AppColors.primary),
                  ),
                );
              }).toList(),
            ),
          ),
          const SizedBox(width: 14),

          // 4. Vacunador Responsable (centrado y con más holgura)
          Expanded(
            flex: 2,
            child: Center(
              child: Text(
                vaccinator,
                style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w500, color: AppColors.ink),
                textAlign: TextAlign.center,
                overflow: TextOverflow.ellipsis,
              ),
            ),
          ),
          const SizedBox(width: 12),

          // Estado clínico de la atención.
          SizedBox(
            width: 120,
            child: Center(child: StatusPill(label: status, tone: tone)),
          ),
          const SizedBox(width: 14),

          // 7. Acciones (centrado y ordenado)
          SizedBox(
            width: 80,
            child: Center(
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  IconButton(
                    tooltip: 'Ver Expediente Clínico',
                    icon: const Icon(Icons.badge_outlined, size: 20, color: AppColors.primary),
                    visualDensity: VisualDensity.compact,
                    padding: EdgeInsets.zero,
                    constraints: const BoxConstraints(minWidth: 32, minHeight: 32),
                    onPressed: document.toString().trim().isEmpty ? null : () {
                      final docParts = document.split(' ');
                      final type = docParts.isNotEmpty ? docParts[0] : 'CC';
                      final num = docParts.length > 1 ? docParts[1].replaceAll('.', '') : document;
                      _loadPatient(type, num);
                      setState(() => _activeTab = _HistoryWebTab.expediente);
                    },
                  ),
                  if (patientId != null && patientId.isNotEmpty) ...[
                    const SizedBox(width: 4),
                    IconButton(
                      tooltip: 'Ficha Técnica Integral',
                      icon: const Icon(Icons.open_in_new_rounded, size: 19, color: AppColors.slate),
                      visualDensity: VisualDensity.compact,
                      padding: EdgeInsets.zero,
                      constraints: const BoxConstraints(minWidth: 32, minHeight: 32),
                      onPressed: () {
                        Navigator.of(context).push(
                          MaterialPageRoute(
                            builder: (_) => PatientDetailPage(
                              controller: widget.patientDetailController,
                              offline: widget.offline,
                              patientId: patientId,
                            ),
                          ),
                        );
                      },
                    ),
                  ],
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPaginationBar(int totalCount) {
    return Container(
      color: const Color(0xFFF8FAFC),
      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 14),
      child: Wrap(
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 12,
        runSpacing: 10,
        children: [
          Text(
            'Atenciones mostradas en esta página: $totalCount',
            style: const TextStyle(fontSize: 13, color: AppColors.slate),
          ),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              OutlinedButton.icon(
                onPressed: _currentPage > 0 ? () => _loadGeneralHistory(_currentPage - 1) : null,
                icon: const Icon(Icons.chevron_left_rounded, size: 18),
                label: const Text('Anterior'),
                style: OutlinedButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
                  shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
                ),
              ),
              const SizedBox(width: 12),
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                decoration: BoxDecoration(
                  color: AppColors.surface,
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: AppColors.border),
                ),
                child: Text(
                  'Página ${_currentPage + 1}',
                  style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.bold, color: AppColors.ink),
                ),
              ),
              const SizedBox(width: 12),
              OutlinedButton.icon(
                onPressed: _hasNextReal ? () => _loadGeneralHistory(_currentPage + 1) : null,
                icon: const Icon(Icons.chevron_right_rounded, size: 18),
                label: const Text('Siguiente'),
                iconAlignment: IconAlignment.end,
                style: OutlinedButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
                  shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  // ===========================================================================
  // Pestaña 2: Búsqueda y Expediente Clínico (Carnet Digital)
  // ===========================================================================
  Widget _buildClinicalRecordTab() {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Buscador Superior
        Container(
          padding: const EdgeInsets.all(20),
          decoration: BoxDecoration(
            color: AppColors.surface,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AppColors.border),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: 0.02),
                blurRadius: 8,
                offset: const Offset(0, 2),
              ),
            ],
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AppColors.primarySoft,
                      borderRadius: BorderRadius.circular(10),
                    ),
                    child: const Icon(Icons.person_search_rounded, color: AppColors.primary, size: 22),
                  ),
                  const SizedBox(width: 14),
                  const Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'Consultar Expediente y Carnet de Vacunación',
                          style: TextStyle(fontSize: 16, fontWeight: FontWeight.bold, color: AppColors.ink),
                        ),
                        Text(
                          'Ingresa el documento para consultar el historial completo de biológicos aplicados.',
                          style: TextStyle(fontSize: 12.5, color: AppColors.slate),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 16),
              LayoutBuilder(
                builder: (context, constraints) {
                  final isNarrow = constraints.maxWidth < 720;
                  final docDropdown = SizedBox(
                    width: isNarrow ? double.infinity : 230,
                    child: DropdownButtonFormField<String>(
                      initialValue: _selectedDocType,
                      isExpanded: true,
                      decoration: InputDecoration(
                        labelText: 'Tipo de Documento',
                        contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 11),
                        border: OutlineInputBorder(borderRadius: BorderRadius.circular(8)),
                      ),
                      items: const [
                        DropdownMenuItem(value: 'CC', child: Text('CC - Cédula de Ciudadanía', style: TextStyle(fontSize: 12))),
                        DropdownMenuItem(value: 'TI', child: Text('TI - Tarjeta de Identidad', style: TextStyle(fontSize: 12))),
                        DropdownMenuItem(value: 'RC', child: Text('RC - Registro Civil', style: TextStyle(fontSize: 12))),
                        DropdownMenuItem(value: 'CE', child: Text('CE - Cédula de Extranjería', style: TextStyle(fontSize: 12))),
                        DropdownMenuItem(value: 'PA', child: Text('PA - Pasaporte', style: TextStyle(fontSize: 12))),
                        DropdownMenuItem(value: 'MS', child: Text('MS - Menor sin Identificación', style: TextStyle(fontSize: 12))),
                        DropdownMenuItem(value: 'AS', child: Text('AS - Adulto sin Identificación', style: TextStyle(fontSize: 12))),
                      ],
                      onChanged: (val) => setState(() => _selectedDocType = val ?? 'CC'),
                    ),
                  );

                  final docField = TextField(
                    controller: _docNumberController,
                    keyboardType: documentKeyboardType(_selectedDocType),
                    inputFormatters: documentInputFormatters(_selectedDocType),
                    decoration: InputDecoration(
                      labelText: 'Número de Documento',
                      hintText: 'Ej. 1098765432',
                      prefixIcon: const Icon(Icons.badge_outlined, size: 20),
                      suffixIcon: _docNumberController.text.isNotEmpty
                          ? IconButton(
                              icon: const Icon(Icons.clear_rounded, size: 18),
                              onPressed: () => setState(() => _docNumberController.clear()),
                            )
                          : null,
                      contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
                      border: OutlineInputBorder(borderRadius: BorderRadius.circular(8)),
                    ),
                    style: const TextStyle(fontSize: 13),
                    onSubmitted: (_) => _searchPatient(),
                  );

                  final searchBtn = FilledButton.icon(
                    onPressed: _isSearchingPatient ? null : _searchPatient,
                    icon: _isSearchingPatient
                        ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
                        : const Icon(Icons.search_rounded, size: 19),
                    label: const Text('Buscar Paciente'),
                    style: FilledButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 13),
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
                    ),
                  );

                  if (isNarrow) {
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        docDropdown,
                        const SizedBox(height: 12),
                        docField,
                        const SizedBox(height: 12),
                        searchBtn,
                      ],
                    );
                  }

                  return Row(
                    children: [
                      docDropdown,
                      const SizedBox(width: 14),
                      Expanded(child: docField),
                      const SizedBox(width: 14),
                      searchBtn,
                    ],
                  );
                },
              ),
            ],
          ),
        ),
        const SizedBox(height: 20),

        // Ficha del Paciente y Carnet Digital
        if (_activePatient == null)
          Container(
            padding: const EdgeInsets.symmetric(vertical: 60, horizontal: 20),
            decoration: BoxDecoration(
              color: AppColors.surface,
              borderRadius: BorderRadius.circular(14),
              border: Border.all(color: AppColors.border),
            ),
            child: const Center(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(Icons.folder_shared_outlined, size: 56, color: AppColors.slate),
                  SizedBox(height: 14),
                  Text(
                     'Busca un paciente por su documento',
                     textAlign: TextAlign.center,
                    style: TextStyle(fontSize: 15, fontWeight: FontWeight.bold, color: AppColors.ink),
                  ),
                  SizedBox(height: 4),
                  Text(
                     'Aquí aparecerán sus datos y las dosis registradas.',
                     textAlign: TextAlign.center,
                    style: TextStyle(fontSize: 12.5, color: AppColors.slate),
                  ),
                ],
              ),
            ),
          )
        else
          LayoutBuilder(
            builder: (context, constraints) {
              final isStacked = constraints.maxWidth < 920;
              if (isStacked) {
                return Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _buildPatientDemographicCard(),
                    const SizedBox(height: 20),
                    _buildPatientCarnetTimeline(),
                  ],
                );
              }
              return Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  // Perfil Demográfico Lateral
                  SizedBox(
                    width: 340,
                    child: _buildPatientDemographicCard(),
                  ),
                  const SizedBox(width: 20),
                  // Línea de Tiempo y Carnet Digital PAI
                  Expanded(
                    child: _buildPatientCarnetTimeline(),
                  ),
                ],
              );
            },
          ),
      ],
    );
  }

  Widget _buildPatientDemographicCard() {
    final patient = _activePatient!;
    return Container(
      padding: const EdgeInsets.all(22),
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.border),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.02),
            blurRadius: 8,
            offset: const Offset(0, 2),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              CircleAvatar(
                radius: 28,
                backgroundColor: AppColors.primarySoft,
                child: Text(
                  patient.firstName.isNotEmpty ? patient.firstName[0] : 'P',
                  style: const TextStyle(fontSize: 24, fontWeight: FontWeight.bold, color: AppColors.primary),
                ),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      patient.fullName,
                      style: const TextStyle(fontSize: 17, fontWeight: FontWeight.bold, color: AppColors.ink),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      '${patient.documentType} ${patient.documentNumber}',
                      style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: AppColors.slate),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 18),
          const Divider(color: AppColors.border),
          const SizedBox(height: 14),
          _buildInfoRow('Edad / Nacimiento', '${patient.ageYears != null ? '${patient.ageYears} años' : 'Sin fecha de nacimiento'}${patient.birthDate != null ? ' (${_formatDate(patient.birthDate!)})' : ''}'),
          _buildInfoRow('Sexo Biológico', patient.sex),
          _buildInfoRow('Estado', patient.status),
          _buildInfoRow('Lugar de Nacimiento', patient.birthPlace ?? 'No registrado'),
          _buildInfoRow('Estado Migratorio', patient.migrationStatus ?? 'No registrado'),
          const SizedBox(height: 24),
          OutlinedButton.icon(
            onPressed: () {
              Navigator.of(context).push(
                MaterialPageRoute(
                  builder: (_) => PatientDetailPage(
                    controller: widget.patientDetailController,
                    offline: widget.offline,
                    patientId: patient.id,
                  ),
                ),
              );
            },
            icon: const Icon(Icons.open_in_new_rounded, size: 16),
            label: const Text('Abrir Ficha Integral'),
            style: OutlinedButton.styleFrom(
              padding: const EdgeInsets.symmetric(vertical: 13),
              shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildInfoRow(String label, String value) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 9),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 115,
            child: Text(label, style: const TextStyle(fontSize: 12, color: AppColors.slate)),
          ),
          Expanded(
            child: Text(
              value,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: AppColors.ink),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPatientCarnetTimeline() {
    final doses = _activePatientDoses;

    return Container(
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.border),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.02),
            blurRadius: 8,
            offset: const Offset(0, 2),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.all(18),
            decoration: const BoxDecoration(
              border: Border(bottom: BorderSide(color: AppColors.border)),
            ),
            child: Row(
              children: [
                const Icon(Icons.verified_user_outlined, size: 22, color: AppColors.success),
                const SizedBox(width: 12),
                const Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        'Esquema de Vacunación Registrado (Carnet Digital PAI)',
                        style: TextStyle(fontSize: 15, fontWeight: FontWeight.bold, color: AppColors.ink),
                      ),
                      Text(
                        'Historial nominal de biológicos aplicados con validación de lote y vía de administración.',
                        style: TextStyle(fontSize: 12, color: AppColors.slate),
                      ),
                    ],
                  ),
                ),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
                  decoration: BoxDecoration(
                    color: const Color(0xFFDCFCE7),
                    borderRadius: BorderRadius.circular(20),
                  ),
                  child: Text(
                    '${doses.length} dosis registradas',
                    style: const TextStyle(fontSize: 12, fontWeight: FontWeight.bold, color: Color(0xFF15803D)),
                  ),
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.all(18),
            child: doses.isEmpty
                ? const Center(
                    child: Padding(
                      padding: EdgeInsets.symmetric(vertical: 24),
                      child: Text(
                        'Este paciente no tiene dosis registradas aún en el sistema.',
                        style: TextStyle(fontSize: 13, color: AppColors.slate),
                      ),
                    ),
                  )
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      for (var i = 0; i < doses.length; i++) ...[
                        if (i > 0) const SizedBox(height: 10),
                        _buildCarnetDoseItem(doses[i]),
                      ],
                    ],
                  ),
          ),
        ],
      ),
    );
  }

  Widget _buildCarnetDoseItem(Map<String, dynamic> d) {
    final stage = d['stage'] ?? '';
    final date = d['date'] ?? '';
    final vaccine = d['vaccine'] ?? '';
    final dose = d['dose'] ?? '';
    final lot = d['lot'] ?? '';
    final via = d['via'] ?? '';
    final vaccinator = d['vaccinator'] ?? '';
    final institution = d['institution'] ?? widget.institutionName;

    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: const Color(0xFFF8FAFC),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: AppColors.border),
      ),
      child: Row(
        children: [
          Container(
            width: 95,
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
            decoration: BoxDecoration(
              color: AppColors.primarySoft,
              borderRadius: BorderRadius.circular(6),
            ),
            child: Text(
              stage,
              style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.bold, color: AppColors.primary),
              textAlign: TextAlign.center,
            ),
          ),
          const SizedBox(width: 14),
          Expanded(
            flex: 3,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  vaccine,
                  style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.bold, color: AppColors.ink),
                ),
                Text(
                  '$dose · Vía: $via',
                  style: const TextStyle(fontSize: 12, color: AppColors.slate),
                ),
              ],
            ),
          ),
          Expanded(
            flex: 2,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Lote: $lot',
                  style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: AppColors.ink),
                ),
                Text(
                  institution,
                  style: const TextStyle(fontSize: 11.5, color: AppColors.slate),
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
          Expanded(
            flex: 2,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Aplicada: $date',
                  style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: AppColors.ink),
                ),
                Text(
                  vaccinator,
                  style: const TextStyle(fontSize: 11.5, color: AppColors.slate),
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
          const Icon(Icons.verified_rounded, size: 20, color: AppColors.success),
        ],
      ),
    );
  }

  // ===========================================================================
  // Pestaña 3: Exportación del registro diario PAI
  // ===========================================================================
  Widget _buildExportReportsTab() {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(32),
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.border),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.02),
            blurRadius: 10,
            offset: const Offset(0, 3),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: AppColors.primarySoft,
                  borderRadius: BorderRadius.circular(10),
                ),
                child: const Icon(Icons.file_download_outlined, color: AppColors.primary, size: 26),
              ),
              const SizedBox(width: 14),
              const Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'Exportar registro diario PAI',
                      style: TextStyle(fontSize: 19, fontWeight: FontWeight.bold, color: AppColors.ink),
                    ),
                    Text(
                      'Descarga las dosis registradas en el período seleccionado.',
                      style: TextStyle(fontSize: 13, color: AppColors.slate),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 24),

          // Período
          const Text('Rango de Fechas', style: TextStyle(fontSize: 13, fontWeight: FontWeight.bold, color: AppColors.ink)),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: InkWell(
                  onTap: () async {
                    final picked = await showDatePicker(
                      context: context,
                      initialDate: _exportStart,
                      firstDate: DateTime(2020),
                      lastDate: _exportEnd,
                    );
                    if (picked != null && mounted) {
                      setState(() => _exportStart = picked);
                      widget.exportReportController?.setDateRange(_exportStart, _exportEnd, institutionId: widget.institutionId);
                    }
                  },
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                    decoration: BoxDecoration(
                      border: Border.all(color: AppColors.border),
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Row(
                      children: [
                        const Icon(Icons.date_range_rounded, size: 18, color: AppColors.primary),
                        const SizedBox(width: 8),
                        Text('Desde: ${_formatDate(_exportStart)}', style: const TextStyle(fontSize: 13)),
                      ],
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: InkWell(
                  onTap: () async {
                    final picked = await showDatePicker(
                      context: context,
                      initialDate: _exportEnd,
                      firstDate: _exportStart,
                      lastDate: DateTime.now(),
                    );
                    if (picked != null && mounted) {
                      setState(() => _exportEnd = picked);
                      widget.exportReportController?.setDateRange(_exportStart, _exportEnd, institutionId: widget.institutionId);
                    }
                  },
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                    decoration: BoxDecoration(
                      border: Border.all(color: AppColors.border),
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Row(
                      children: [
                        const Icon(Icons.date_range_rounded, size: 18, color: AppColors.primary),
                        const SizedBox(width: 8),
                        Text('Hasta: ${_formatDate(_exportEnd)}', style: const TextStyle(fontSize: 13)),
                      ],
                    ),
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 18),

          const Text('Vacunador (opcional)', style: TextStyle(fontSize: 13, fontWeight: FontWeight.bold, color: AppColors.ink)),
          const SizedBox(height: 8),
          DropdownButtonFormField<String>(
            key: ValueKey(widget.exportReportController?.vaccinatorId),
            initialValue: widget.exportReportController?.vaccinatorId ?? '',
            isExpanded: true,
            decoration: const InputDecoration(border: OutlineInputBorder()),
            items: [
              const DropdownMenuItem(value: '', child: Text('Todos los vacunadores')),
              for (final person in widget.exportReportController?.vaccinators ?? <Map<String, dynamic>>[])
                DropdownMenuItem(
                  value: person['id'] as String,
                  child: Text(person['name'] as String, overflow: TextOverflow.ellipsis),
                ),
            ],
            onChanged: widget.exportReportController == null || widget.exportReportController!.isLoading ? null : (value) {
              widget.exportReportController!.setVaccinator(
                value == null || value.isEmpty ? null : value,
                institutionId: widget.institutionId,
              );
            },
          ),
          if (widget.exportReportController != null &&
              !widget.exportReportController!.isLoading &&
              widget.exportReportController!.error != null)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text('No se pudieron cargar los datos del reporte: ${widget.exportReportController!.error}',
                  style: const TextStyle(color: AppColors.danger, fontSize: 12)),
            )
          else if (widget.exportReportController != null &&
              !widget.exportReportController!.isLoading &&
              widget.exportReportController!.vaccinators.isEmpty)
            const Padding(
              padding: EdgeInsets.only(top: 8),
              child: Text('No hay vacunadores disponibles para esta institución.',
                  style: TextStyle(color: AppColors.slate, fontSize: 12)),
            ),
          const SizedBox(height: 20),
          const Text('Resumen del período', style: TextStyle(fontSize: 16, fontWeight: FontWeight.bold, color: AppColors.ink)),
          const SizedBox(height: 12),
          if (widget.exportReportController == null)
            const Text('El servicio de reportes no está disponible.')
          else if (widget.exportReportController!.isLoading)
            const LinearProgressIndicator()
          else if (widget.exportReportController!.error != null)
            Text('No se pudo cargar el resumen: ${widget.exportReportController!.error}')
          else
            LayoutBuilder(builder: (context, constraints) {
              final summary = widget.exportReportController!.summary;
              final cards = [
                _buildKpiCard(title: 'Pacientes atendidos', value: '${summary.patientsCount}', subtitle: 'En el período seleccionado', icon: Icons.people_alt_rounded, color: Colors.indigo),
                _buildKpiCard(title: 'Dosis aplicadas', value: '${summary.dosesCount}', subtitle: 'En el período seleccionado', icon: Icons.vaccines_rounded, color: AppColors.primary),
                _buildKpiCard(title: 'Tipos de vacuna', value: '${summary.vaccineTypesCount}', subtitle: 'Biológicos registrados', icon: Icons.medication_liquid_rounded, color: AppColors.success),
              ];
              if (constraints.maxWidth < 700) {
                return Column(children: [
                  for (var i = 0; i < cards.length; i++) ...[
                    if (i > 0) const SizedBox(height: 12),
                    cards[i],
                  ],
                ]);
              }
              return Row(children: [
                for (var i = 0; i < cards.length; i++) ...[
                  if (i > 0) const SizedBox(width: 16),
                  Expanded(child: cards[i]),
                ],
              ]);
            }),
          const SizedBox(height: 20),

          // Formato
          const Text('Formato del Archivo', style: TextStyle(fontSize: 13, fontWeight: FontWeight.bold, color: AppColors.ink)),
          const SizedBox(height: 8),
          Row(
            children: [
              _buildFormatOption('xlsx', 'Excel (.xlsx)', Icons.table_chart_rounded),
              const SizedBox(width: 14),
              _buildFormatOption('csv', 'Valores separados por coma (.csv)', Icons.data_object_rounded),
            ],
          ),
          const SizedBox(height: 24),

          // Tarjeta de Vista Previa
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: const Color(0xFFF1F5F9),
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: AppColors.border),
            ),
            child: const Row(
              children: [
                Icon(Icons.info_outline_rounded, color: AppColors.primary, size: 20),
                SizedBox(width: 12),
                Expanded(
                  child: Text(
                    'El registro incluye datos del paciente, atención, vacunas y vacunador disponibles para el período seleccionado.',
                    style: TextStyle(fontSize: 12.5, color: AppColors.ink),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 24),

          // Botón de Descarga
          Align(
            alignment: Alignment.centerRight,
            child: FilledButton.icon(
              onPressed: widget.exportReportController?.isExporting == true ? null : _handleExportExecution,
              icon: const Icon(Icons.download_rounded, size: 20),
              label: const Text('Generar y Descargar Reporte'),
              style: FilledButton.styleFrom(
                padding: const EdgeInsets.symmetric(horizontal: 26, vertical: 15),
                shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildFormatOption(String value, String label, IconData icon) {
    final isSelected = _exportFormat == value;
    return Expanded(
      child: InkWell(
        onTap: () => setState(() => _exportFormat = value),
        borderRadius: BorderRadius.circular(8),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
          decoration: BoxDecoration(
            color: isSelected ? AppColors.primarySoft : Colors.white,
            borderRadius: BorderRadius.circular(8),
            border: Border.all(
              color: isSelected ? AppColors.primary : AppColors.border,
              width: isSelected ? 1.8 : 1,
            ),
          ),
          child: Row(
            children: [
              Icon(icon, size: 18, color: isSelected ? AppColors.primary : AppColors.slate),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  label,
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: isSelected ? FontWeight.bold : FontWeight.w500,
                    color: isSelected ? AppColors.primary : AppColors.ink,
                  ),
                ),
              ),
              if (isSelected)
                const Icon(Icons.check_circle_rounded, size: 16, color: AppColors.primary),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _handleExportExecution() async {
    final controller = widget.exportReportController;
    if (controller != null) {
      final ok = await controller.exportAndShare(format: _exportFormat);
      if (!mounted) return;
      if (ok) {
        AppSnackbar.success(context, 'Reporte PAI generado y exportado exitosamente.');
      } else {
        final err = controller.error ?? 'No se pudo generar o exportar el reporte.';
        AppSnackbar.error(context, err);
      }
    } else {
      AppSnackbar.warning(
        context,
        'El servicio de reportes no está disponible en este momento.',
      );
    }
  }
}
