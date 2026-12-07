import 'package:flutter/material.dart';

import '../../synchronization/sync_status_controller.dart';
import 'sync_pending_sheet.dart';

/// Estado operativo persistente; no modifica permisos ni interrumpe formularios.
class OfflineSyncBanner extends StatelessWidget {
  const OfflineSyncBanner({super.key, required this.controller});

  final SyncStatusController controller;

  @override
  Widget build(BuildContext context) => AnimatedBuilder(
    animation: controller,
    builder: (context, _) {
      final state = controller.connection;
      final offline = state == SyncConnectionState.offline;
      final pending = controller.pendingCount;
      final title = offline
          ? 'Sin conexión · modo offline'
          : controller.syncing
          ? 'Sincronizando cambios…'
          : switch (state) {
              SyncConnectionState.checking => 'Comprobando conexión…',
              SyncConnectionState.online => 'Conectado al servidor',
              SyncConnectionState.unavailable => 'Sincronización no disponible',
              SyncConnectionState.sessionRequired =>
                'Sesión pendiente de validar',
              SyncConnectionState.offline => 'Sin conexión · modo offline',
            };
      final detail = pending > 0
          ? '$pending cambio(s) guardado(s) en este dispositivo, pendientes de confirmar.'
          : 'No hay cambios pendientes de envío.';
      final help = switch (state) {
        SyncConnectionState.offline =>
          'La sincronización se reintentará al recuperar la conexión.',
        SyncConnectionState.unavailable => 'Tus cambios pendientes se conservan. Reintentaremos automáticamente.',
        SyncConnectionState.sessionRequired => 'Vuelve a validar tu sesión para sincronizar. Tus pendientes se conservan.',
        _ => '',
      };
      final colors = Theme.of(context).colorScheme;
      return Material(
        color: colors.surfaceContainerLow,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
          child: Row(
            children: [
              Icon(
                offline
                    ? Icons.cloud_off_outlined
                    : controller.syncing
                    ? Icons.sync
                    : state == SyncConnectionState.online
                    ? Icons.cloud_done_outlined
                    : Icons.cloud_queue,
                color: colors.onSurface,
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Semantics(
                      liveRegion: true,
                      child: Text(
                        title,
                        style: Theme.of(context).textTheme.titleSmall,
                      ),
                    ),
                    Text(
                      '$detail${help.isEmpty ? '' : ' $help'}',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  ],
                ),
              ),
              IconButton(
                tooltip: 'Ver estado y cambios pendientes',
                onPressed: () => showSyncPendingSheet(
                  context,
                  controller,
                  isOffline: offline,
                ),
                icon: const Icon(Icons.info_outline),
              ),
            ],
          ),
        ),
      );
    },
  );
}
