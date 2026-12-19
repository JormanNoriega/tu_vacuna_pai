import 'dart:async';

import 'package:flutter/material.dart';

import '../../../../app/theme/app_theme.dart';
import '../../../../core/auth/offline_access.dart';
import '../../../../core/network/network_info.dart';
import '../../../../core/presentation/widgets/app_snackbar.dart';
import '../../../../core/presentation/widgets/sync_pending_sheet.dart';
import '../../../../core/presentation/widgets/offline_sync_banner.dart';
import '../../../../core/synchronization/sync_status_controller.dart';
import '../../../admin/presentation/admin_controller.dart';
import '../../../admin/presentation/pages/admin_page.dart';
import '../../../admin/presentation/pages/create_institution_admin_page.dart';
import '../../../admin/presentation/pages/create_institution_page.dart';
import '../../../admin/presentation/pages/super_admin_users_page.dart';
import '../../../auth/domain/entities/auth_user.dart';
import '../../../auth/domain/entities/session_restore_result.dart';
import '../../../users/presentation/pages/users_page.dart';
import '../../../users/presentation/users_controller.dart';
import '../../../catalogs/presentation/catalog_controller.dart';
import '../../../catalogs/presentation/pages/catalog_page.dart';
import '../../../inventory/presentation/inventory_controller.dart';
import '../../../inventory/presentation/inventory_page.dart';
import '../../../inventory/presentation/custody_page.dart';
import '../../../attentions/presentation/attention_controller.dart';
import '../../../attentions/presentation/history_controller.dart';
import '../../../attentions/presentation/pages/historial_page.dart';
import '../../../attentions/presentation/pages/nueva_atencion_page.dart';
import '../../../patients/presentation/patient_detail_controller.dart';
import '../../../patients/presentation/pages/patient_detail_page.dart';
import '../../../../core/presentation/widgets/shimmer_loading.dart';
import '../../domain/entities/metrics_summary.dart';
import '../../domain/entities/recent_record_item.dart';
import '../metrics_controller.dart';
import '../statistics_controller.dart';
import '../../../reports/presentation/export_report_controller.dart';
import '../../../reports/presentation/pages/export_report_page.dart';
import '../widgets/admin_web_dashboard_view.dart';
import '../widgets/admin_web_sidebar.dart';
import '../widgets/admin_web_statistics_real_view.dart';
import '../../../geography/geography_controller.dart';
import '../../../geography/geography_page.dart';

class DashboardPage extends StatefulWidget {
  const DashboardPage({
    required this.user,
    required this.onSignOut,
    this.adminController,
    this.usersController,
    this.catalogController,
    this.inventoryController,
    this.attentionController,
    this.historyController,
    this.patientDetailController,
    this.sessionStatus = SessionStatus.signedIn,
    this.offlineReason,
    this.networkInfo,
    this.syncStatusController,
    this.metricsController,
    this.statisticsController,
    this.exportReportController,
    this.geographyController,
    super.key,
  });

  final AuthUser user;
  final VoidCallback onSignOut;

  /// Controlador de administracion global. Solo se usa cuando [user] es
  /// SUPER_ADMIN.
  final AdminController? adminController;

  /// Controlador de la gestion de usuarios de institucion. Solo se usa cuando
  /// [user] tiene el permiso USER_MANAGE (ADMIN_INSTITUTION).
  final UsersController? usersController;
  final CatalogController? catalogController;
  final InventoryController? inventoryController;

  /// Controlador del flujo clinico (nueva atencion e historial). Se inyecta
  /// desde [main]; es null en tests y demos.
  final AttentionController? attentionController;

  /// Controlador del historial de atenciones (estado independiente del flujo
  /// de nueva atencion).
  final HistoryController? historyController;

  /// Controlador de la ficha del paciente (ver + editar).
  final PatientDetailController? patientDetailController;

  /// Estado de la sesion restaurada. Define el indicador de conexion, el aviso
  /// de solo lectura y que operaciones de escritura estan permitidas.
  final SessionStatus sessionStatus;

  /// Razon de la ventana offline (noNetwork / backendUnavailable). Solo afecta
  /// el indicador de conexion; la autorizacion vive en [sessionStatus].
  final OfflineReason? offlineReason;

  /// Conectividad del dispositivo para ajustar el indicador de conexion en
  /// tiempo real. Null en tests (sin listener).
  final NetworkInfo? networkInfo;

  /// Proyeccion observable del estado de sincronizacion (outbox + ultimo
  /// resultado del engine). Null en tests y demos.
  final SyncStatusController? syncStatusController;

  /// Metricas del home (pacientes atendidos y dosis aplicadas). Null en tests
  /// y demos.
  final MetricsController? metricsController;
  final StatisticsController? statisticsController;
  final ExportReportController? exportReportController;
  final GeographyController? geographyController;

  @override
  State<DashboardPage> createState() => _DashboardPageState();
}

class _DashboardPageState extends State<DashboardPage> {
  int _selectedIndex = 0;
  bool _isAttentionSubmitting = false;
  String? _inventorySubAction;
  String? _deliverySubAction;
  String? _historySubAction;
  String? _desktopCustomSection;

  /// Razon visual del indicador, ajustable en vivo por la conectividad del
  /// dispositivo (no re-autoriza ni re-valida).
  OfflineReason? _liveReason;
  StreamSubscription<bool>? _connectivitySub;

  @override
  void initState() {
    super.initState();
    _liveReason = widget.offlineReason;
    unawaited(widget.syncStatusController?.refresh());
    widget.syncStatusController?.addListener(_onSyncConnectionChanged);
    final networkInfo = widget.networkInfo;
    if (networkInfo != null) {
      _connectivitySub = networkInfo.connectivityChanges.listen(
        _onConnectivityChanged,
      );
    }
  }

  @override
  void didUpdateWidget(DashboardPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.syncStatusController != widget.syncStatusController) {
      oldWidget.syncStatusController?.removeListener(_onSyncConnectionChanged);
      widget.syncStatusController?.addListener(_onSyncConnectionChanged);
    }
    if (oldWidget.offlineReason != widget.offlineReason) {
      _liveReason = widget.offlineReason;
    }
  }

  @override
  void dispose() {
    widget.syncStatusController?.removeListener(_onSyncConnectionChanged);
    _connectivitySub?.cancel();
    super.dispose();
  }

  void _onSyncConnectionChanged() {
    if (!mounted) return;
    final state = widget.syncStatusController?.connection;
    final reason = switch (state) {
      SyncConnectionState.online => null,
      SyncConnectionState.offline => OfflineReason.noNetwork,
      _ => OfflineReason.backendUnavailable,
    };
    if (_liveReason != reason) setState(() => _liveReason = reason);
  }

  Widget _withConnectionStatus(Widget child) {
    final controller = widget.syncStatusController;
    if (controller == null) return child;
    return Column(
      children: [
        OfflineSyncBanner(controller: controller),
        Expanded(child: child),
      ],
    );
  }

  /// Solo etiqueta visual: con conectividad del dispositivo el motivo de la
  /// ventana es "backend no disponible"; sin red, "sin conexion a Internet".
  void _onConnectivityChanged(bool connected) {
    if (!mounted) return;
    setState(() {
      _liveReason = connected
          ? OfflineReason.backendUnavailable
          : OfflineReason.noNetwork;
    });
  }

  List<_DashboardDestination> get _destinations =>
      [
            const _DashboardDestination(
              icon: Icons.space_dashboard_outlined,
              selectedIcon: Icons.space_dashboard_rounded,
              label: 'Inicio',
            ),
            const _DashboardDestination(
              icon: Icons.person_add_alt_1_outlined,
              selectedIcon: Icons.person_add_alt_1_rounded,
              label: 'Nueva atencion',
              requiredPermission: 'ATTENTION_CREATE',
              isNewAttention: true,
            ),
            const _DashboardDestination(
              icon: Icons.history_rounded,
              selectedIcon: Icons.history_rounded,
              label: 'Historial',
              requiredPermission: 'ATTENTION_READ',
              isHistory: true,
            ),
            const _DashboardDestination(
              icon: Icons.inventory_2_outlined,
              selectedIcon: Icons.inventory_2_rounded,
              label: 'Inventario',
              requiredPermissions: [
                'CATALOG_GLOBAL_READ',
                'CATALOG_CONFIG_READ',
              ],
            ),
            _DashboardDestination(
              icon: _showsDeliveries
                  ? Icons.local_shipping_outlined
                  : Icons.medication_liquid_outlined,
              selectedIcon: _showsDeliveries
                  ? Icons.local_shipping
                  : Icons.medication_liquid,
              label: _showsDeliveries ? 'Entregas y jornadas' : 'Recibidos',
              requiredPermissions: const ['INVENTORY_READ', 'ATTENTION_CREATE'],
              isDeliveryTab: true,
            ),
            const _DashboardDestination(
              icon: Icons.admin_panel_settings_outlined,
              selectedIcon: Icons.admin_panel_settings_rounded,
              label: 'Administracion',
              requiredPermission: 'USER_MANAGE',
              isUsersManagement: true,
            ),
          ]
          .where(
            (destination) =>
                destination.requiredPermission == null &&
                    (destination.requiredPermissions.isEmpty ||
                        destination.requiredPermissions.any(
                          widget.user.hasPermission,
                        )) ||
                (destination.requiredPermission != null &&
                    widget.user.hasPermission(destination.requiredPermission!)),
          )
          .toList();

  List<_DashboardDestination> get _superAdminDestinations => const [
    _DashboardDestination(
      icon: Icons.space_dashboard_outlined,
      selectedIcon: Icons.space_dashboard_rounded,
      label: 'Inicio',
    ),
    _DashboardDestination(
      icon: Icons.account_balance_outlined,
      selectedIcon: Icons.account_balance_rounded,
      label: 'Instituciones',
    ),
    _DashboardDestination(
      icon: Icons.admin_panel_settings_outlined,
      selectedIcon: Icons.admin_panel_settings_rounded,
      label: 'Usuarios',
    ),
    _DashboardDestination(
      icon: Icons.inventory_2_outlined,
      selectedIcon: Icons.inventory_2_rounded,
      label: 'Inventario',
    ),
  ];

  bool get _isSuperAdmin => widget.user.hasRole('SUPER_ADMIN');
  bool get _canSeeGeography =>
      !_isSuperAdmin &&
      !widget.user.hasRole('VACCINATOR') &&
      widget.user.hasRole('ADMIN_INSTITUTION') &&
      widget.user.hasPermission('ATTENTION_READ') &&
      widget.geographyController != null;

  bool get _showsDeliveries =>
      widget.user.hasRole('ADMIN_INSTITUTION') ||
      (widget.user.hasPermission('INVENTORY_READ') && !_canPerformAttentions);

  bool get _isSuperAdminView => _isSuperAdmin && widget.adminController != null;

  /// Indica si el usuario realiza atenciones clinicas (vacunador / enfermera).
  /// Excluye a Super Admin y administradores hospitalarios que solo gestionan.
  bool get _canPerformAttentions =>
      !_isSuperAdmin &&
      (widget.user.hasRole('VACCINATOR') ||
          widget.user.hasPermission('ATTENTION_CREATE'));

  OfflineAccess get _offline => OfflineAccess(
    status: widget.sessionStatus,
    permissions: widget.user.permissions,
  );

  Widget _buildContent() {
    if (_isSuperAdminView) {
      return switch (_selectedIndex) {
        0 => _SuperAdminHome(
          userName: widget.user.name,
          controller: widget.adminController!,
          offline: _offline,
          onOpenCatalog: _openCatalog,
          onSelectTab: _selectTab,
        ),
        1 => AdminPage(controller: widget.adminController!, offline: _offline),
        2 => SuperAdminUsersPage(
          controller: widget.adminController!,
          offline: _offline,
        ),
        3 => _catalogContent(),
        _ => const SizedBox.shrink(),
      };
    }

    if (_destinations[_selectedIndex].isNewAttention &&
        widget.attentionController != null) {
      return NuevaAtencionPage(
        hasReceivedLot: (vaccineId) async {
          final inventory = widget.inventoryController;
          if (inventory == null) throw StateError('Inventario no disponible');
          return inventory.hasReceivedLot(
            widget.user.institution.id,
            vaccineId,
          );
        },
        user: widget.user,
        controller: widget.attentionController!,
        offline: _offline,
        onSubmittingChanged: (submitting) {
          if (mounted) setState(() => _isAttentionSubmitting = submitting);
        },
        onFinished: () {
          if (mounted) setState(() => _isAttentionSubmitting = false);
          _selectTab(0);
          _reloadMetrics();
        },
      );
    }

    if (_destinations[_selectedIndex].isHistory &&
        widget.historyController != null &&
        widget.patientDetailController != null) {
      return HistorialPage(
        controller: widget.historyController!,
        patientDetailController: widget.patientDetailController!,
        offline: _offline,
        institutionId: widget.user.institution.id,
        institutionName: widget.user.institution.name,
        userId: widget.user.id,
        isAdmin:
            widget.user.hasRole('ADMIN_INSTITUTION') ||
            widget.user.hasPermission('USER_MANAGE'),
        exportReportController: widget.exportReportController,
        initialSubAction: _historySubAction,
        onSubActionHandled: () => _historySubAction = null,
      );
    }

    if (_destinations[_selectedIndex].isUsersManagement &&
        widget.usersController != null) {
      return UsersPage(
        controller: widget.usersController!,
        institutionId: widget.user.institution.id,
        institutionName: widget.user.institution.name,
        offline: _offline,
      );
    }

    if (_destinations[_selectedIndex].isDeliveryTab) {
      final controller = widget.inventoryController;
      if (controller == null) {
        return Center(
          child: Text(
            _showsDeliveries
                ? 'Entregas no disponibles.'
                : 'Recibidos no disponibles.',
          ),
        );
      }
      return InventoryPage(
        controller: controller,
        institutionId: widget.user.institution.id,
        institutionName: widget.user.institution.name,
        admin: widget.user.hasPermission('INVENTORY_READ'),
        canWrite: widget.user.hasPermission('INVENTORY_WRITE'),
        online:
            widget.sessionStatus == SessionStatus.signedIn &&
            _liveReason != OfflineReason.noNetwork,
        embedded: true,
        initialSubAction: _deliverySubAction,
        onSubActionHandled: () => _deliverySubAction = null,
      );
    }
    if (_destinations[_selectedIndex].isCatalog &&
        widget.catalogController != null) {
      return _catalogContent();
    }

    return _DashboardContent(
      userName: widget.user.name,
      userId: widget.user.id,
      permissions: widget.user.permissions,
      canManageDeliveries:
          widget.user.hasRole('ADMIN_INSTITUTION') &&
          !widget.user.hasRole('VACCINATOR') &&
          widget.user.hasPermission('INVENTORY_READ') &&
          widget.inventoryController != null,
      canPerformAttentions: _canPerformAttentions,
      onAction: _openQuickAction,
      onOpenPatientDetail: _openPatientDetail,
      metricsController: widget.metricsController,
      syncStatusController: widget.syncStatusController,
      institutionId: widget.user.institution.id,
      offline: widget.sessionStatus != SessionStatus.signedIn,
    );
  }

  /// Abre la ficha tecnica del paciente a partir de su ID.
  void _openPatientDetail(String patientId) {
    final controller = widget.patientDetailController;
    if (controller == null) {
      AppSnackbar.info(context, 'Ficha del paciente no disponible.');
      return;
    }
    if (patientId.isEmpty) return;
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => PatientDetailPage(
          controller: controller,
          offline: _offline,
          patientId: patientId,
        ),
      ),
    );
  }

  /// Resuelve las acciones de "Acciones frecuentes" llevando al destino
  /// correspondiente del dashboard (o avisando si aun no existe).
  void _openQuickAction(String label) {
    final isDesktop =
        MediaQuery.sizeOf(context).width >= 960 &&
        (_isSuperAdminView ||
            widget.user.hasRole('ADMIN_INSTITUTION') ||
            widget.user.hasPermission('USER_MANAGE'));

    if (label.startsWith('Estadisticas')) {
      if (isDesktop) {
        _selectDesktopSection('estadisticas');
        return;
      }
    }

    if (label == 'Configuracion Vacunas' ||
        label == 'Ajustes Inventario' ||
        label == 'Inventario' ||
        label == 'Ver inventario') {
      if (isDesktop) {
        final subAction = label == 'Configuracion Vacunas'
            ? 'configuracion'
            : (label == 'Ajustes Inventario' ? 'ajustes' : 'catalogo');
        _selectDesktopSection('inventario', subAction: subAction);
        return;
      }
      _openCatalog();
      return;
    }

    if (label == 'Entregas' ||
        label == 'Jornadas' ||
        label == 'Custodia y cierre' ||
        label == 'Conciliacion') {
      if (isDesktop) {
        final subAction = switch (label) {
          'Jornadas' => 'jornadas',
          'Custodia y cierre' => 'custodia',
          'Conciliacion' => 'conciliacion',
          _ => 'entregas',
        };
        _selectDesktopSection('entregas', subAction: subAction);
        return;
      }
      // Revalidar también al ejecutar: ocultar una tarjeta no autoriza una ruta.
      if (!widget.user.hasRole('ADMIN_INSTITUTION') ||
          widget.user.hasRole('VACCINATOR') ||
          !widget.user.hasPermission('INVENTORY_READ') ||
          widget.inventoryController == null) {
        return;
      }
      if (label == 'Custodia y cierre' || label == 'Conciliacion') {
        Navigator.of(context).push(
          MaterialPageRoute<void>(
            builder: (_) => CustodyPage(
              controller: widget.inventoryController!,
              institutionId: widget.user.institution.id,
              admin: true,
              canWrite: widget.user.hasPermission('INVENTORY_WRITE'),
              online:
                  widget.sessionStatus == SessionStatus.signedIn &&
                  _liveReason != OfflineReason.noNetwork,
            ),
          ),
        );
        return;
      }
      Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => InventoryPage(
            controller: widget.inventoryController!,
            institutionId: widget.user.institution.id,
            admin: true,
            canWrite: widget.user.hasPermission('INVENTORY_WRITE'),
            online:
                widget.sessionStatus == SessionStatus.signedIn &&
                _liveReason != OfflineReason.noNetwork,
            initialTab: label == 'Jornadas' ? 1 : 0,
          ),
        ),
      );
      return;
    }
    final index = _destinations.indexWhere(
      (destination) => switch (label) {
        'Nueva atencion' || 'Nueva Atención' => destination.isNewAttention,
        'Buscar paciente' || 'Historial' => destination.isHistory,
        'Ver inventario' || 'Inventario' => destination.isCatalog,
        'Administracion' => destination.isUsersManagement,
        _ => false,
      },
    );
    if (index >= 0) {
      setState(() => _selectedIndex = index);
      return;
    }
    if (label == 'Buscar paciente' || label == 'Historial') {
      if (isDesktop) {
        _selectDesktopSection('historial', subAction: 'busqueda');
        return;
      }
    }
    if (label == 'Exportar datos' || label == 'Exportar') {
      if (isDesktop) {
        _selectDesktopSection('historial', subAction: 'exportar');
        return;
      }
      final controller = widget.exportReportController;
      if (controller == null) {
        AppSnackbar.info(context, 'Modulo de exportacion no disponible.');
        return;
      }
      Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) =>
              ExportReportPage(user: widget.user, controller: controller),
        ),
      );
    }
  }

  String get _currentDesktopSection {
    if (_desktopCustomSection != null) return _desktopCustomSection!;
    if (_selectedIndex == 0) return 'inicio';
    if (_isSuperAdminView) {
      return switch (_selectedIndex) {
        1 => 'instituciones',
        2 => 'administracion',
        3 => 'inventario',
        _ => 'inicio',
      };
    }
    if (_selectedIndex < 0 || _selectedIndex >= _destinations.length) {
      return 'inicio';
    }
    final current = _destinations[_selectedIndex];
    if (current.isHistory) return 'historial';
    if (current.isCatalog) return 'inventario';
    if (current.isDeliveryTab) return 'entregas';
    if (current.isUsersManagement) return 'administracion';
    return 'inicio';
  }

  void _selectDesktopSection(String section, {String? subAction}) {
    if (section == 'estadisticas' ||
        (section == 'geografia' && _canSeeGeography)) {
      setState(() {
        _desktopCustomSection = section;
      });
      return;
    }
    if (_desktopCustomSection != null) {
      setState(() {
        _desktopCustomSection = null;
      });
    }
    if (section == 'inicio') {
      _selectTab(0);
      return;
    }
    if (section == 'inventario') {
      setState(() {
        _inventorySubAction = subAction ?? 'catalogo';
      });
    }
    if (section == 'entregas') {
      setState(() {
        _deliverySubAction = subAction ?? 'entregas';
      });
    }
    if (section == 'historial') {
      setState(() {
        _historySubAction = subAction ?? 'general';
      });
    }
    if (_isSuperAdminView) {
      final index = switch (section) {
        'instituciones' => 1,
        'administracion' || 'usuarios' => 2,
        'inventario' => 3,
        _ => 0,
      };
      _selectTab(index);
      return;
    }
    final index = _destinations.indexWhere(
      (d) => switch (section) {
        'historial' => d.isHistory,
        'inventario' => d.isCatalog,
        'entregas' => d.isDeliveryTab,
        'administracion' => d.isUsersManagement,
        _ => false,
      },
    );
    if (index >= 0) {
      _selectTab(index);
    }
  }

  Widget _catalogContent() {
    final catalogController = widget.catalogController;
    if (catalogController == null) {
      return const Center(child: Text('Inventario no disponible.'));
    }
    return CatalogPage(
      user: widget.user,
      controller: catalogController,
      offline: _offline,
      inventoryController: widget.inventoryController,
      embedded: true,
      initialSubAction: _inventorySubAction,
      onSubActionHandled: () => _inventorySubAction = null,
    );
  }

  void _selectTab(int index) {
    if (_desktopCustomSection != null) {
      setState(() => _desktopCustomSection = null);
    }
    if (_selectedIndex == index) return;
    setState(() => _selectedIndex = index);
    if (index == 0) {
      widget.syncStatusController?.refresh();
    }
  }

  void _reloadMetrics() {
    widget.syncStatusController?.refresh();
    if (_canPerformAttentions || widget.user.hasRole('ADMIN_INSTITUTION')) {
      widget.metricsController?.load(
        institutionId: widget.user.institution.id,
        offline: widget.sessionStatus != SessionStatus.signedIn,
        vaccinatorId: _canPerformAttentions ? widget.user.id : null,
      );
    }
    if (widget.user.hasRole('ADMIN_INSTITUTION') ||
        widget.user.hasRole('SUPER_ADMIN')) {
      widget.usersController?.loadUsers(
        institutionId: widget.user.institution.id,
      );
    }
  }

  void _openCatalog() {
    final catalogController = widget.catalogController;
    if (catalogController == null) return;
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => CatalogPage(
          user: widget.user,
          controller: catalogController,
          offline: _offline,
          inventoryController: widget.inventoryController,
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final isDesktopAdmin =
            constraints.maxWidth >= 960 &&
            (_isSuperAdminView ||
                widget.user.hasRole('ADMIN_INSTITUTION') ||
                widget.user.hasPermission('USER_MANAGE'));

        if (isDesktopAdmin) {
          return _buildDesktopAdminLayout();
        }

        return _buildMobileLayout();
      },
    );
  }

  Widget _buildDesktopAdminLayout() {
    final desktopBody = _desktopCustomSection == 'geografia' && _canSeeGeography
        ? GeographyPage(
            controller: widget.geographyController!,
            online:
                widget.sessionStatus == SessionStatus.signedIn &&
                _liveReason != OfflineReason.noNetwork,
          )
        : _desktopCustomSection == 'estadisticas'
        ? AdminWebStatisticsRealView(
            institutionName: widget.user.institution.name,
            offline: widget.sessionStatus != SessionStatus.signedIn ||
                _liveReason == OfflineReason.noNetwork,
            onRefresh: () async => _reloadMetrics(),
            controller: widget.statisticsController,
          )
        : (_selectedIndex == 0
              ? AdminWebDashboardView(
                  userName: widget.user.name,
                  institutionName: widget.user.institution.name,
                  institutionId: widget.user.institution.id,
                  onRefresh: () async => _reloadMetrics(),
                  metricsController: widget.metricsController,
                  syncStatusController: widget.syncStatusController,
                  usersController: widget.usersController,
                  historyController: widget.historyController,
                  exportReportController: widget.exportReportController,
                  geographyController: _canSeeGeography
                      ? widget.geographyController
                      : null,
                  geographyOnline:
                      widget.sessionStatus == SessionStatus.signedIn &&
                      _liveReason != OfflineReason.noNetwork,
                  onOpenGeography: () => _selectDesktopSection('geografia'),
                )
              : _buildContent());

    final bodyWithBanner = switch (widget.sessionStatus) {
      SessionStatus.offlineLocked => Column(
        children: [
          const _OfflineLockedBanner(),
          Expanded(child: desktopBody),
        ],
      ),
      SessionStatus.offlineAuthorized ||
      SessionStatus.signedIn ||
      SessionStatus.signedOut => desktopBody,
    };

    return Scaffold(
      backgroundColor: AppColors.background,
      body: Row(
        children: [
          AdminWebSidebar(
            selectedSection: _currentDesktopSection,
            onSelectSection: _selectDesktopSection,
            onAction: _openQuickAction,
            onSignOut: widget.onSignOut,
            userName: widget.user.name,
            institutionName: widget.user.institution.name,
            roleName: _isSuperAdmin ? 'SUPER ADMIN' : 'ADMINISTRADOR',
            isSuperAdmin: _isSuperAdminView,
            showGeography: _canSeeGeography,
          ),
          Expanded(child: _withConnectionStatus(bodyWithBanner)),
        ],
      ),
    );
  }

  Widget _buildMobileLayout() {
    final content = _buildContent();
    final body = switch (widget.sessionStatus) {
      SessionStatus.offlineLocked => Column(
        children: [
          const _OfflineLockedBanner(),
          Expanded(child: content),
        ],
      ),
      SessionStatus.offlineAuthorized ||
      SessionStatus.signedIn ||
      SessionStatus.signedOut => content,
    };

    final destinations = _isSuperAdminView
        ? _superAdminDestinations
        : _destinations;
    final selectedIndex = _selectedIndex.clamp(0, destinations.length - 1);
    final current = destinations[selectedIndex];

    return Scaffold(
      appBar: AppBar(
        backgroundColor: AppColors.surface,
        surfaceTintColor: Colors.transparent,
        elevation: 2,
        shadowColor: Colors.black.withValues(alpha: .1),
        centerTitle: false,
        iconTheme: const IconThemeData(color: AppColors.ink),
        title: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(current.selectedIcon, color: AppColors.primary, size: 24),
            const SizedBox(width: 10),
            Flexible(
              child: Text(
                current.label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(
                  color: AppColors.ink,
                  fontWeight: FontWeight.bold,
                  fontSize: 20,
                ),
              ),
            ),
          ],
        ),
        actions: [
          if (_canSeeGeography)
            IconButton(
              tooltip: 'Visor geográfico',
              icon: const Icon(Icons.map_outlined),
              onPressed: () => Navigator.of(context).push(
                MaterialPageRoute<void>(
                  builder: (_) => Scaffold(
                    appBar: AppBar(title: const Text('Visor geográfico')),
                    body: GeographyPage(
                      controller: widget.geographyController!,
                      online:
                          widget.sessionStatus == SessionStatus.signedIn &&
                          _liveReason != OfflineReason.noNetwork,
                    ),
                  ),
                ),
              ),
            ),
          if (widget.syncStatusController == null &&
              widget.sessionStatus == SessionStatus.offlineAuthorized)
            _ConnectionStatusButton(
              reason: _liveReason ?? OfflineReason.noNetwork,
            ),
          if (widget.syncStatusController != null && _canPerformAttentions)
            _SyncStatusBadge(
              controller: widget.syncStatusController!,
              isOffline: widget.sessionStatus != SessionStatus.signedIn,
            ),
          IconButton(
            tooltip: 'Cerrar sesion',
            onPressed: widget.onSignOut,
            icon: const Icon(Icons.logout_rounded),
          ),
          const SizedBox(width: 8),
        ],
      ),
      body: _withConnectionStatus(body),
      bottomNavigationBar: _LegacyNavBar(
        destinations: destinations,
        selectedIndex: selectedIndex,
        enabled: !_isAttentionSubmitting,
        onSelected: _selectTab,
      ),
    );
  }
}

/// Insignia de sincronizacion en la barra superior: pendientes del outbox y
/// accion de forzar un ciclo. Se actualiza con [SyncStatusController].
class _SyncStatusBadge extends StatelessWidget {
  const _SyncStatusBadge({required this.controller, this.isOffline = false});

  final SyncStatusController controller;

  /// Sesion en la ventana offline: los fallos de red se explican como pendientes
  /// guardados, no como errores.
  final bool isOffline;

  String _tooltip(int pending, bool syncing) {
    if (syncing) return 'Sincronizando...';
    if (pending > 0) {
      return '$pending registro(s) pendiente(s). Toca para ver y sincronizar.';
    }
    return 'No hay cambios pendientes de envío.';
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: controller,
      builder: (context, _) {
        final pending = controller.pendingCount;
        final syncing = controller.syncing;
        final active = syncing || pending > 0;
        if (!isOffline && !active) return const SizedBox.shrink();
        return IconButton(
          key: const Key('sync-pending-button'),
          tooltip: _tooltip(pending, syncing),
          onPressed: () =>
              showSyncPendingSheet(context, controller, isOffline: isOffline),
          icon: Badge(
            isLabelVisible: pending > 0,
            label: Text('$pending'),
            child: syncing
                ? const SizedBox.square(
                    dimension: 22,
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      semanticsLabel: 'Sincronizando cambios',
                    ),
                  )
                : Icon(
                    active
                        ? Icons.cloud_upload_rounded
                        : Icons.cloud_done_rounded,
                    color: active ? AppColors.primary : AppColors.slate,
                  ),
          ),
        );
      },
    );
  }
}

/// Barra de navegacion inferior con el diseno de la app legacy: icono + etiqueta
/// por destino, item seleccionado en color primario, presente en todos los
/// tamanos de pantalla.
class _LegacyNavBar extends StatelessWidget {
  const _LegacyNavBar({
    required this.destinations,
    required this.selectedIndex,
    required this.onSelected,
    this.enabled = true,
  });

  final List<_DashboardDestination> destinations;
  final int selectedIndex;
  final ValueChanged<int> onSelected;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    final isTablet = MediaQuery.sizeOf(context).width >= 768;
    return Material(
      key: const Key('dashboard-nav-bar'),
      color: AppColors.surface,
      surfaceTintColor: Colors.transparent,
      elevation: 2,
      shadowColor: Colors.black.withValues(alpha: .1),
      child: Container(
        decoration: BoxDecoration(
          border: Border(
            top: BorderSide(
              color: AppColors.border.withValues(alpha: .5),
              width: 0.5,
            ),
          ),
        ),
        child: SafeArea(
          child: SizedBox(
            height: isTablet ? 70 : 60,
            child: Row(
              mainAxisAlignment: MainAxisAlignment.spaceAround,
              children: [
                for (var i = 0; i < destinations.length; i++)
                  Expanded(
                    child: InkWell(
                      onTap: enabled ? () => onSelected(i) : null,
                      splashColor: Colors.transparent,
                      highlightColor: Colors.transparent,
                      child: Opacity(
                        opacity: enabled ? 1.0 : 0.4,
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            Icon(
                              i == selectedIndex
                                  ? destinations[i].selectedIcon
                                  : destinations[i].icon,
                              size: isTablet ? 30 : 26,
                              color: i == selectedIndex
                                  ? AppColors.primary
                                  : Colors.grey,
                            ),
                            const SizedBox(height: 4),
                            Text(
                              destinations[i].label,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                fontSize: isTablet ? 11 : 10,
                                fontWeight: i == selectedIndex
                                    ? FontWeight.w600
                                    : FontWeight.normal,
                                color: i == selectedIndex
                                    ? AppColors.primary
                                    : Colors.grey,
                              ),
                            ),
                          ],
                        ),
                      ),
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

class _SuperAdminHome extends StatefulWidget {
  const _SuperAdminHome({
    required this.userName,
    required this.controller,
    required this.offline,
    required this.onOpenCatalog,
    required this.onSelectTab,
  });

  final String userName;
  final AdminController controller;
  final OfflineAccess offline;
  final VoidCallback onOpenCatalog;
  final ValueChanged<int> onSelectTab;

  @override
  State<_SuperAdminHome> createState() => _SuperAdminHomeState();
}

class _SuperAdminHomeState extends State<_SuperAdminHome> {
  @override
  void initState() {
    super.initState();
    if (widget.controller.institutions.isEmpty) {
      widget.controller.loadInstitutions();
    }
    if (widget.controller.admins.isEmpty) {
      widget.controller.loadAdmins();
    }
  }

  Future<void> _openCreateInstitution() async {
    final created = await Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => CreateInstitutionPage(
          controller: widget.controller,
          offline: widget.offline,
        ),
      ),
    );
    if (created != null && mounted) {
      AppSnackbar.success(context, 'Institucion "${created.name}" creada.');
    }
  }

  Future<void> _openCreateAdmin() async {
    final created = await Navigator.of(context).push<bool>(
      MaterialPageRoute(
        builder: (_) => CreateInstitutionAdminPage(
          controller: widget.controller,
          offline: widget.offline,
        ),
      ),
    );
    if (created == true && mounted) {
      AppSnackbar.success(context, 'Usuario admin creado correctamente.');
    }
  }

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final horizontalPadding = constraints.maxWidth >= 700 ? 32.0 : 16.0;
        final twoColumns = constraints.maxWidth >= 640;
        return RefreshIndicator(
          color: AppColors.primary,
          onRefresh: () async {
            await widget.controller.loadInstitutions();
            await widget.controller.loadAdmins();
          },
          child: SingleChildScrollView(
            physics: const AlwaysScrollableScrollPhysics(),
            padding: EdgeInsets.fromLTRB(
              horizontalPadding,
              20,
              horizontalPadding,
              32,
            ),
            child: Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 1120),
                child: AnimatedBuilder(
                  animation: widget.controller,
                  builder: (context, _) {
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        _SuperHero(userName: widget.userName),
                        const SizedBox(height: 24),
                        _SuperStats(
                          institutions: widget.controller.institutions.length,
                          admins: widget.controller.admins.length,
                          activeInstitutions: widget.controller.institutions
                              .where((institution) => institution.isActive)
                              .length,
                          twoColumns: twoColumns,
                          isLoading:
                              widget.controller.isLoading ||
                              widget.controller.adminsLoading,
                        ),
                        const SizedBox(height: 32),
                        Text(
                          'Acciones rapidas',
                          style: Theme.of(context).textTheme.titleLarge,
                        ),
                        const SizedBox(height: 16),
                        _SuperActions(
                          onCreateInstitution: _openCreateInstitution,
                          onCreateAdmin: _openCreateAdmin,
                          onOpenCatalog: widget.onOpenCatalog,
                          onOpenUsers: () => widget.onSelectTab(2),
                        ),
                      ],
                    );
                  },
                ),
              ),
            ),
          ),
        );
      },
    );
  }
}

class _SuperHero extends StatelessWidget {
  const _SuperHero({required this.userName});

  final String userName;

  @override
  Widget build(BuildContext context) {
    final initials = userName.isEmpty
        ? '?'
        : userName
              .split(' ')
              .where((part) => part.isNotEmpty)
              .take(2)
              .map((part) => part[0].toUpperCase())
              .join();

    return Container(
      padding: const EdgeInsets.all(24),
      decoration: BoxDecoration(
        gradient: const LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [AppColors.primary, Color(0xFF3E7BFA)],
        ),
        borderRadius: BorderRadius.circular(20),
        boxShadow: [
          BoxShadow(
            color: AppColors.primary.withValues(alpha: .3),
            blurRadius: 18,
            offset: const Offset(0, 8),
          ),
        ],
      ),
      child: Row(
        children: [
          CircleAvatar(
            radius: 28,
            backgroundColor: Colors.white.withValues(alpha: .2),
            foregroundColor: Colors.white,
            child: Text(
              initials,
              style: const TextStyle(fontWeight: FontWeight.w700),
            ),
          ),
          const SizedBox(width: 16),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Hola, ${userName.split(' ').first}',
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 22,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 4),
                const Text(
                  'Panel de control global del sistema',
                  style: TextStyle(color: Colors.white70, fontSize: 13),
                ),
              ],
            ),
          ),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            decoration: BoxDecoration(
              color: Colors.white.withValues(alpha: .18),
              borderRadius: BorderRadius.circular(20),
              border: Border.all(color: Colors.white.withValues(alpha: .3)),
            ),
            child: const Text(
              'SUPER ADMIN',
              style: TextStyle(
                color: Colors.white,
                fontSize: 11,
                fontWeight: FontWeight.w700,
                letterSpacing: .6,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _SuperStats extends StatelessWidget {
  const _SuperStats({
    required this.institutions,
    required this.admins,
    required this.activeInstitutions,
    required this.twoColumns,
    this.isLoading = false,
  });

  final int institutions;
  final int admins;
  final int activeInstitutions;
  final bool twoColumns;
  final bool isLoading;

  @override
  Widget build(BuildContext context) {
    final stats = [
      (
        icon: Icons.account_balance_outlined,
        value: '$institutions',
        label: 'Instituciones',
        color: AppColors.primary,
      ),
      (
        icon: Icons.admin_panel_settings_outlined,
        value: '$admins',
        label: 'Administradores',
        color: AppColors.success,
      ),
      (
        icon: Icons.check_circle_outline,
        value: '$activeInstitutions',
        label: 'Activas',
        color: AppColors.warning,
      ),
    ];

    final children = [
      for (final stat in stats)
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Row(
              children: [
                Container(
                  width: 44,
                  height: 44,
                  decoration: BoxDecoration(
                    color: stat.color.withValues(alpha: .1),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Icon(stat.icon, color: stat.color),
                ),
                const SizedBox(width: 14),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      isLoading
                          ? ShimmerEffect(
                              child: Container(
                                width: 44,
                                height: 22,
                                decoration: BoxDecoration(
                                  color: Colors.white,
                                  borderRadius: BorderRadius.circular(4),
                                ),
                              ),
                            )
                          : Text(
                              stat.value,
                              style: Theme.of(context).textTheme.titleLarge,
                            ),
                      const SizedBox(height: 2),
                      Text(
                        stat.label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: AppColors.slate,
                          fontSize: 12,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
    ];

    final grid = !twoColumns
        ? Column(
            children: [
              for (var i = 0; i < children.length; i++) ...[
                if (i > 0) const SizedBox(height: 12),
                children[i],
              ],
            ],
          )
        : Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              for (var i = 0; i < children.length; i++) ...[
                if (i > 0) const SizedBox(width: 12),
                Expanded(child: children[i]),
              ],
            ],
          );

    if (isLoading) {
      return ShimmerLoading(
        key: const ValueKey('super_stats_skeleton'),
        child: grid,
      );
    }
    return grid;
  }
}

class _SuperActions extends StatelessWidget {
  const _SuperActions({
    required this.onCreateInstitution,
    required this.onCreateAdmin,
    required this.onOpenCatalog,
    required this.onOpenUsers,
  });

  final VoidCallback onCreateInstitution;
  final VoidCallback onCreateAdmin;
  final VoidCallback onOpenCatalog;
  final VoidCallback onOpenUsers;

  @override
  Widget build(BuildContext context) {
    final actions = [
      (
        icon: Icons.account_balance_rounded,
        label: 'Crear institucion',
        description: 'Registra una institucion de salud',
        primary: true,
        onTap: onCreateInstitution,
      ),
      (
        icon: Icons.admin_panel_settings_rounded,
        label: 'Crear admin',
        description: 'Admin de institucion',
        primary: false,
        onTap: onCreateAdmin,
      ),
      (
        icon: Icons.inventory_2_outlined,
        label: 'Ver inventario',
        description: 'Catalogo global de vacunas',
        primary: false,
        onTap: onOpenCatalog,
      ),
      (
        icon: Icons.people_alt_outlined,
        label: 'Gestionar usuarios',
        description: 'Administradores por institucion',
        primary: false,
        onTap: onOpenUsers,
      ),
    ];

    final children = [
      for (final action in actions)
        Card(
          color: action.primary ? AppColors.primary : AppColors.surface,
          child: InkWell(
            borderRadius: BorderRadius.circular(16),
            onTap: action.onTap,
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Icon(
                    action.icon,
                    color: action.primary ? Colors.white : AppColors.primary,
                    size: 28,
                  ),
                  const SizedBox(height: 16),
                  Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        action.label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          color: action.primary ? Colors.white : AppColors.ink,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 4),
                      Text(
                        action.description,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          color: action.primary
                              ? Colors.white70
                              : AppColors.slate,
                          fontSize: 12,
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ),
    ];

    // Grid responsivo con igual altura en todas las tarjetas: 4 columnas en
    // superficies amplias y 2 en movil/tablet, con proporcion adaptativa para
    // evitar desbordes del texto inferior.
    return LayoutBuilder(
      builder: (context, constraints) {
        final width = constraints.maxWidth;
        final columns = width >= 960 ? 4 : 2;
        final childAspectRatio = width >= 768
            ? 1.2
            : (width >= 600 ? 1.0 : 0.95);
        return GridView.count(
          crossAxisCount: columns,
          crossAxisSpacing: 12,
          mainAxisSpacing: 12,
          childAspectRatio: childAspectRatio,
          shrinkWrap: true,
          physics: const NeverScrollableScrollPhysics(),
          children: children,
        );
      },
    );
  }
}

class _DashboardDestination {
  const _DashboardDestination({
    required this.icon,
    required this.selectedIcon,
    required this.label,
    this.requiredPermission,
    this.requiredPermissions = const [],
    this.isUsersManagement = false,
    this.isNewAttention = false,
    this.isHistory = false,
    this.isDeliveryTab = false,
  });

  final IconData icon;
  final IconData selectedIcon;
  final String label;
  final String? requiredPermission;
  final List<String> requiredPermissions;

  /// True cuando el destino corresponde a la gestion de usuarios de la
  /// institucion (ADMIN_INSTITUTION).
  final bool isUsersManagement;

  /// True cuando el destino es el flujo de una nueva atencion (VACCINATOR).
  final bool isNewAttention;

  /// True cuando el destino es el historial de atenciones del paciente.
  final bool isHistory;
  final bool isDeliveryTab;

  bool get isCatalog => label == 'Inventario';
}

class _DashboardContent extends StatefulWidget {
  const _DashboardContent({
    required this.userName,
    required this.userId,
    required this.permissions,
    required this.onAction,
    required this.onOpenPatientDetail,
    required this.institutionId,
    required this.offline,
    this.canPerformAttentions = true,
    this.canManageDeliveries = false,
    this.metricsController,
    this.syncStatusController,
  });

  final String userName;
  final String userId;
  final List<String> permissions;
  final bool canPerformAttentions;
  final bool canManageDeliveries;
  final ValueChanged<String> onAction;
  final ValueChanged<String> onOpenPatientDetail;
  final String institutionId;
  final bool offline;
  final MetricsController? metricsController;

  final SyncStatusController? syncStatusController;

  @override
  State<_DashboardContent> createState() => _DashboardContentState();
}

class _DashboardContentState extends State<_DashboardContent> {
  @override
  void initState() {
    super.initState();
    widget.metricsController?.addListener(_onControllerUpdated);
    widget.syncStatusController?.addListener(_onControllerUpdated);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) unawaited(widget.syncStatusController?.refresh());
    });
    final hasData =
        widget.metricsController != null &&
        (widget.metricsController!.summary != MetricsSummary.empty ||
            widget.metricsController!.recentRecords.isNotEmpty);
    if (!hasData) {
      widget.metricsController?.load(
        institutionId: widget.institutionId,
        offline: widget.offline,
        vaccinatorId: widget.canPerformAttentions ? widget.userId : null,
      );
    }
  }

  void _onControllerUpdated() {
    if (mounted) setState(() {});
  }

  @override
  void dispose() {
    widget.metricsController?.removeListener(_onControllerUpdated);
    widget.syncStatusController?.removeListener(_onControllerUpdated);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final controllers = [
      if (widget.metricsController != null) widget.metricsController!,
      if (widget.syncStatusController != null) widget.syncStatusController!,
    ];
    final listenable = Listenable.merge(controllers);

    return LayoutBuilder(
      builder: (context, constraints) {
        final horizontalPadding = constraints.maxWidth >= 700 ? 32.0 : 16.0;
        final twoColumns = constraints.maxWidth >= 640;
        final columns = constraints.maxWidth >= 900 ? 3 : 1;
        return RefreshIndicator(
          color: AppColors.primary,
          onRefresh: () async {
            widget.syncStatusController?.refresh();
            await widget.metricsController?.load(
              institutionId: widget.institutionId,
              offline: widget.offline,
              vaccinatorId: widget.canPerformAttentions ? widget.userId : null,
            );
          },
          child: SingleChildScrollView(
            physics: const AlwaysScrollableScrollPhysics(),
            padding: EdgeInsets.fromLTRB(
              horizontalPadding,
              28,
              horizontalPadding,
              32,
            ),
            child: Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 1120),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text(
                      'Buenos dias',
                      style: Theme.of(context).textTheme.bodyLarge
                          ?.copyWith(color: AppColors.slate),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      widget.userName,
                      style: Theme.of(context).textTheme.headlineSmall,
                    ),
                    const SizedBox(height: 28),
                    const _SyncBanner(),
                    const SizedBox(height: 24),
                    AnimatedBuilder(
                      animation: listenable,
                      builder: (context, _) {
                        final isMetricsLoading =
                            widget.metricsController?.isLoading ?? false;

                        return _StatsGrid(
                          twoColumns: twoColumns,
                          patientsAttended:
                              widget.metricsController?.summary.patientsAttended
                                  .toString() ??
                              '0',
                          dosesApplied:
                              widget.metricsController?.summary.dosesApplied
                                  .toString() ??
                              '0',
                          pendingSync:
                              widget.syncStatusController?.pendingCount
                                  .toString() ??
                              '0',
                          showPendingSync: widget.canPerformAttentions,
                          isLoading: isMetricsLoading,
                        );
                      },
                    ),
                    const SizedBox(height: 32),
                    Text(
                      'Centro de Acción',
                      style: Theme.of(context).textTheme.titleLarge
                          ?.copyWith(fontWeight: FontWeight.bold),
                    ),
                    const SizedBox(height: 16),
                    _ActionsGrid(
                      columns: columns == 1 ? 2 : 4,
                      permissions: widget.permissions,
                      canManageDeliveries: widget.canManageDeliveries,
                      onAction: widget.onAction,
                    ),
                    if (widget.canPerformAttentions) ...[
                      const SizedBox(height: 32),
                      AnimatedBuilder(
                        animation: listenable,
                        builder: (context, _) {
                          final isMetricsLoading =
                              widget.metricsController?.isLoading ?? false;

                          return _RecentRecordsSection(
                            records:
                                widget.metricsController?.recentRecords ??
                                const [],
                            onViewAll: () => widget.onAction('Historial'),
                            onOpenPatientDetail: widget.onOpenPatientDetail,
                            isLoading: isMetricsLoading,
                          );
                        },
                      ),
                    ],
                  ],
                ),
              ),
            ),
          ),
        );
      },
    );
  }
}

class _SyncBanner extends StatelessWidget {
  const _SyncBanner();

  @override
  Widget build(BuildContext context) {
    return Card(
      color: AppColors.primary,
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Row(
          children: [
            Container(
              width: 44,
              height: 44,
              decoration: BoxDecoration(
                color: Colors.white.withValues(alpha: .16),
                borderRadius: BorderRadius.circular(12),
              ),
              child: const Icon(Icons.cloud_done_rounded, color: Colors.white),
            ),
            const SizedBox(width: 16),
            const Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Datos protegidos',
                    style: TextStyle(
                      color: Colors.white,
                      fontWeight: FontWeight.w700,
                      fontSize: 16,
                    ),
                  ),
                  SizedBox(height: 4),
                  Text(
                    'Tu informacion se guarda cifrada en este dispositivo '
                    'y disponible sin conexion.',
                    style: TextStyle(color: Colors.white70, fontSize: 13),
                  ),
                ],
              ),
            ),
            const Icon(Icons.chevron_right_rounded, color: Colors.white),
          ],
        ),
      ),
    );
  }
}

/// Estado compacto de conexion. El detalle se abre al tocarlo y se cierra al
/// tocar fuera, volver atras o tras seis segundos, sin ocupar espacio en la pagina.
class _ConnectionStatusButton extends StatelessWidget {
  const _ConnectionStatusButton({required this.reason});

  final OfflineReason reason;

  @override
  Widget build(BuildContext context) {
    final noNetwork = reason == OfflineReason.noNetwork;
    final title = noNetwork
        ? 'Sin conexión a Internet'
        : 'Servidor no disponible';
    final subtitle = noNetwork
        ? 'Puedes seguir trabajando. Tus cambios se guardan en este dispositivo '
              'y se sincronizarán cuando vuelva la conexión.'
        : 'Puedes seguir trabajando. Tus cambios se guardan en este dispositivo '
              'y se sincronizarán cuando el servidor vuelva a estar disponible.';

    return IconButton(
      key: const Key('connection-status-button'),
      tooltip: title,
      icon: Icon(
        noNetwork ? Icons.wifi_off_rounded : Icons.dns_rounded,
        color: AppColors.warning,
      ),
      onPressed: () => _showNotice(context, title, subtitle),
    );
  }

  Future<void> _showNotice(
    BuildContext context,
    String title,
    String subtitle,
  ) async {
    final navigator = Navigator.of(context);
    final route = DialogRoute<void>(
      context: context,
      barrierColor: Colors.transparent,
      builder: (context) => Dialog(
        alignment: Alignment.topCenter,
        insetPadding: const EdgeInsets.fromLTRB(16, kToolbarHeight + 8, 16, 24),
        backgroundColor: AppColors.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: const BorderSide(color: AppColors.border),
        ),
        child: SizedBox(
          key: const Key('connection-status-notice'),
          width: 300,
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: const TextStyle(
                    color: AppColors.ink,
                    fontWeight: FontWeight.w700,
                    fontSize: 14,
                  ),
                ),
                const SizedBox(height: 8),
                Text(
                  subtitle,
                  style: const TextStyle(color: AppColors.slate, fontSize: 13),
                ),
              ],
            ),
          ),
        ),
      ),
    );
    final timer = Timer(const Duration(seconds: 6), () {
      // Cerrar exclusivamente este aviso, nunca una pantalla abierta despues.
      if (route.isCurrent) {
        navigator.pop();
      } else if (route.isActive) {
        navigator.removeRoute(route);
      }
    });
    try {
      await navigator.push(route);
    } finally {
      timer.cancel();
    }
  }
}

class _OfflineLockedBanner extends StatelessWidget {
  const _OfflineLockedBanner();

  @override
  Widget build(BuildContext context) {
    return Card(
      margin: const EdgeInsets.all(16),
      color: AppColors.warning.withValues(alpha: .12),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Row(
          children: [
            const Icon(Icons.cloud_off_rounded, color: AppColors.warning),
            const SizedBox(width: 12),
            const Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Modo solo lectura',
                    style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14),
                  ),
                  SizedBox(height: 4),
                  Text(
                    'La ventana offline vencio. Conectate a internet e inicia '
                    'sesion de nuevo para seguir registrando.',
                    style: TextStyle(color: AppColors.slate, fontSize: 13),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _StatsGrid extends StatelessWidget {
  const _StatsGrid({
    required this.patientsAttended,
    required this.dosesApplied,
    required this.pendingSync,
    required this.twoColumns,
    this.showPendingSync = true,
    this.isLoading = false,
  });

  final String patientsAttended;
  final String dosesApplied;
  final String pendingSync;
  final bool twoColumns;
  final bool showPendingSync;
  final bool isLoading;

  @override
  Widget build(BuildContext context) {
    // Contadores reales acotados a la institucion del actor (misma regla de
    // alcance que el backend). "Pendientes de sync" sale del outbox local.
    final stats = [
      (
        icon: Icons.people_alt_outlined,
        value: patientsAttended,
        label: showPendingSync
            ? 'Mis pacientes atendidos'
            : 'Pacientes atendidos',
        color: AppColors.primary,
      ),
      (
        icon: Icons.vaccines_outlined,
        value: dosesApplied,
        label: showPendingSync ? 'Mis dosis aplicadas' : 'Dosis aplicadas',
        color: AppColors.success,
      ),
      if (showPendingSync)
        (
          icon: Icons.pending_actions_rounded,
          value: pendingSync,
          label: 'Pendientes de sync',
          color: AppColors.warning,
        ),
    ];

    final children = [
      for (final stat in stats)
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Row(
              children: [
                Container(
                  width: 44,
                  height: 44,
                  decoration: BoxDecoration(
                    color: stat.color.withValues(alpha: .1),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Icon(stat.icon, color: stat.color),
                ),
                const SizedBox(width: 14),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      isLoading
                          ? ShimmerEffect(
                              child: Container(
                                width: 44,
                                height: 22,
                                decoration: BoxDecoration(
                                  color: Colors.white,
                                  borderRadius: BorderRadius.circular(4),
                                ),
                              ),
                            )
                          : Text(
                              stat.value,
                              style: Theme.of(context).textTheme.titleLarge,
                            ),
                      const SizedBox(height: 2),
                      Text(
                        stat.label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: AppColors.slate,
                          fontSize: 12,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
    ];

    final grid = !twoColumns
        ? Column(
            children: [
              for (var i = 0; i < children.length; i++) ...[
                if (i > 0) const SizedBox(height: 12),
                children[i],
              ],
            ],
          )
        : Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              for (var i = 0; i < children.length; i++) ...[
                if (i > 0) const SizedBox(width: 12),
                Expanded(child: children[i]),
              ],
            ],
          );

    if (isLoading) {
      return ShimmerLoading(key: const ValueKey('stats_skeleton'), child: grid);
    }
    return grid;
  }
}

class _ActionsGrid extends StatelessWidget {
  const _ActionsGrid({
    required this.columns,
    required this.permissions,
    required this.onAction,
    this.canManageDeliveries = false,
  });

  final int columns;
  final List<String> permissions;
  final ValueChanged<String> onAction;
  final bool canManageDeliveries;

  @override
  Widget build(BuildContext context) {
    // El administrador de hospital (USER_MANAGE) no realiza atenciones ni
    // requiere el acceso directo a Nueva Atencion ni Historial en el centro
    // de accion (el historial ya se accede desde "Ver todos" en Ultimos Registros).
    // Como los vacunadores no gestionan exportaciones, solo el admin ve "Exportar".
    final isHospitalAdmin = permissions.contains('USER_MANAGE');

    final actions = [
      if (!isHospitalAdmin) ...[
        (
          icon: Icons.person_add_alt_1_rounded,
          label: 'Nueva Atención',
          description: 'Registrar paciente',
          isPrimary: true,
          iconBgColor: Colors.white.withValues(alpha: 0.22),
          iconColor: Colors.white,
          actionKey: 'Nueva Atención',
        ),
        (
          icon: Icons.history_rounded,
          label: 'Historial',
          description: 'Ver registros',
          isPrimary: false,
          iconBgColor: const Color(0xFFE0F2FE),
          iconColor: const Color(0xFF0284C7),
          actionKey: 'Historial',
        ),
      ],
      (
        icon: Icons.all_inbox_rounded,
        label: 'Inventario',
        description: 'Gestión de vacunas',
        isPrimary: false,
        iconBgColor: const Color(0xFFDCFCE7),
        iconColor: const Color(0xFF16A34A),
        actionKey: 'Inventario',
      ),
      if (isHospitalAdmin)
        (
          icon: Icons.download_rounded,
          label: 'Exportar',
          description: 'Descargar datos',
          isPrimary: false,
          iconBgColor: const Color(0xFFFEF3C7),
          iconColor: const Color(0xFFD97706),
          actionKey: 'Exportar',
        ),
      if (canManageDeliveries) ...[
        (
          icon: Icons.fact_check_outlined,
          label: 'Custodia y cierre',
          description: 'Conteos y conciliación',
          isPrimary: false,
          iconBgColor: AppColors.primarySoft,
          iconColor: AppColors.primary,
          actionKey: 'Custodia y cierre',
        ),
        (
          icon: Icons.local_shipping_outlined,
          label: 'Entregas',
          description: 'Entregar y seguir recepciones',
          isPrimary: false,
          iconBgColor: AppColors.primarySoft,
          iconColor: AppColors.primary,
          actionKey: 'Entregas',
        ),
        (
          icon: Icons.event_outlined,
          label: 'Jornadas',
          description: 'Lugar, equipo y vacunas',
          isPrimary: false,
          iconBgColor: AppColors.primarySoft,
          iconColor: AppColors.primary,
          actionKey: 'Jornadas',
        ),
      ],
    ];

    final effectiveColumns = columns == 2 ? 2 : actions.length.clamp(1, 4);

    return GridView.count(
      crossAxisCount: effectiveColumns,
      crossAxisSpacing: 14,
      mainAxisSpacing: 14,
      childAspectRatio: effectiveColumns == 2 ? 1.05 : 1.15,
      shrinkWrap: true,
      physics: const NeverScrollableScrollPhysics(),
      children: [
        for (final action in actions)
          Material(
            color: Colors.transparent,
            child: InkWell(
              borderRadius: BorderRadius.circular(22),
              onTap: () => onAction(action.actionKey),
              child: Container(
                decoration: BoxDecoration(
                  color: action.isPrimary
                      ? const Color(0xFF2563EB)
                      : Colors.white,
                  borderRadius: BorderRadius.circular(22),
                  border: action.isPrimary
                      ? null
                      : Border.all(color: const Color(0xFFF1F5F9), width: 1.5),
                  boxShadow: [
                    BoxShadow(
                      color: action.isPrimary
                          ? const Color(0xFF2563EB).withValues(alpha: 0.28)
                          : Colors.black.withValues(alpha: 0.04),
                      blurRadius: action.isPrimary ? 12 : 10,
                      offset: const Offset(0, 4),
                    ),
                  ],
                ),
                padding: const EdgeInsets.symmetric(
                  horizontal: 12,
                  vertical: 16,
                ),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: [
                    Container(
                      width: 48,
                      height: 48,
                      decoration: BoxDecoration(
                        color: action.iconBgColor,
                        borderRadius: BorderRadius.circular(16),
                      ),
                      child: Icon(
                        action.icon,
                        color: action.iconColor,
                        size: 26,
                      ),
                    ),
                    const SizedBox(height: 12),
                    Text(
                      action.label,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        color: action.isPrimary
                            ? Colors.white
                            : const Color(0xFF0F172A),
                        fontWeight: FontWeight.w700,
                        fontSize: 15,
                      ),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      action.description,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        color: action.isPrimary
                            ? Colors.white.withValues(alpha: 0.85)
                            : const Color(0xFF64748B),
                        fontSize: 12,
                        fontWeight: FontWeight.w500,
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
      ],
    );
  }
}

class _RecentRecordsSection extends StatelessWidget {
  const _RecentRecordsSection({
    required this.records,
    required this.onViewAll,
    required this.onOpenPatientDetail,
    this.isLoading = false,
  });

  final List<RecentRecordItem> records;
  final VoidCallback onViewAll;
  final ValueChanged<String> onOpenPatientDetail;
  final bool isLoading;

  Widget _skeletonRecords() {
    return ShimmerLoading(
      key: const ValueKey('recent_records_skeleton'),
      child: ShimmerEffect(
        child: Column(
          children: [
            for (var i = 0; i < 3; i++) ...[
              if (i > 0) const SizedBox(height: 10),
              _skeletonRecordCard(),
            ],
          ],
        ),
      ),
    );
  }

  Widget _skeletonRecordCard() {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      decoration: BoxDecoration(
        color: Colors.white,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFFF1F5F9), width: 1.5),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.03),
            blurRadius: 8,
            offset: const Offset(0, 2),
          ),
        ],
      ),
      child: Row(
        children: [
          Container(
            width: 44,
            height: 44,
            decoration: const BoxDecoration(
              color: Colors.white,
              shape: BoxShape.circle,
            ),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Container(
                  width: 140,
                  height: 15,
                  decoration: BoxDecoration(
                    color: Colors.white,
                    borderRadius: BorderRadius.circular(4),
                  ),
                ),
                const SizedBox(height: 6),
                Container(
                  width: 90,
                  height: 13,
                  decoration: BoxDecoration(
                    color: Colors.white,
                    borderRadius: BorderRadius.circular(4),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(width: 8),
          Container(
            width: 44,
            height: 12,
            decoration: BoxDecoration(
              color: Colors.white,
              borderRadius: BorderRadius.circular(4),
            ),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          mainAxisAlignment: MainAxisAlignment.spaceBetween,
          children: [
            const Text(
              'Últimos Registros',
              style: TextStyle(
                fontSize: 18,
                fontWeight: FontWeight.w700,
                color: Color(0xFF0F172A),
              ),
            ),
            TextButton(
              onPressed: onViewAll,
              style: TextButton.styleFrom(
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                minimumSize: Size.zero,
                tapTargetSize: MaterialTapTargetSize.shrinkWrap,
              ),
              child: const Text(
                'Ver todos',
                style: TextStyle(
                  fontSize: 14,
                  fontWeight: FontWeight.w600,
                  color: Color(0xFF2563EB),
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 12),
        AnimatedSwitcher(
          duration: const Duration(milliseconds: 300),
          switchInCurve: Curves.easeIn,
          switchOutCurve: Curves.easeOut,
          child: isLoading
              ? _skeletonRecords()
              : records.isEmpty
              ? Container(
                  key: const ValueKey('records_empty'),
                  padding: const EdgeInsets.symmetric(
                    vertical: 24,
                    horizontal: 16,
                  ),
                  decoration: BoxDecoration(
                    color: Colors.white,
                    borderRadius: BorderRadius.circular(16),
                    border: Border.all(
                      color: const Color(0xFFF1F5F9),
                      width: 1.5,
                    ),
                  ),
                  child: const Center(
                    child: Text(
                      'No hay registros recientes',
                      style: TextStyle(
                        color: AppColors.slate,
                        fontSize: 13,
                        fontWeight: FontWeight.w500,
                      ),
                    ),
                  ),
                )
              : Column(
                  key: const ValueKey('records_list'),
                  children: [
                    for (var i = 0; i < records.length; i++) ...[
                      if (i > 0) const SizedBox(height: 10),
                      _RecentRecordCard(
                        record: records[i],
                        onTap: () => onOpenPatientDetail(records[i].patientId),
                      ),
                    ],
                  ],
                ),
        ),
      ],
    );
  }
}

class _RecentRecordCard extends StatelessWidget {
  const _RecentRecordCard({required this.record, this.onTap});

  final RecentRecordItem record;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: Colors.transparent,
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(16),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
          decoration: BoxDecoration(
            color: Colors.white,
            borderRadius: BorderRadius.circular(16),
            border: Border.all(color: const Color(0xFFF1F5F9), width: 1.5),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: 0.03),
                blurRadius: 8,
                offset: const Offset(0, 2),
              ),
            ],
          ),
          child: Row(
            children: [
              Container(
                width: 44,
                height: 44,
                decoration: const BoxDecoration(
                  color: Color(0xFFEFF6FF),
                  shape: BoxShape.circle,
                ),
                child: const Icon(
                  Icons.person_rounded,
                  color: Color(0xFF2563EB),
                  size: 22,
                ),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      record.patientName,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w700,
                        color: Color(0xFF0F172A),
                      ),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      record.vaccineName,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        fontSize: 13,
                        fontWeight: FontWeight.w500,
                        color: Color(0xFF64748B),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 8),
              Text(
                record.timeAgo,
                style: const TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w500,
                  color: Color(0xFF94A3B8),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
