import 'package:flutter/material.dart';

import '../../../../app/theme/app_theme.dart';

/// Solo muestra cantidades consultadas; no infiere metas, turnos ni cobertura.
class AdminParametersCard extends StatelessWidget {
  const AdminParametersCard({
    super.key,
    required this.institutionName,
    this.appliedDoses,
    this.todayDoses,
    this.activeVaccinators,
    this.isLoadingTodayDoses = false,
    this.isLoadingVaccinators = false,
  });

  final String institutionName;
  final int? appliedDoses;
  final int? todayDoses;
  final int? activeVaccinators;
  final bool isLoadingTodayDoses;
  final bool isLoadingVaccinators;

  @override
  Widget build(BuildContext context) => Card(
    child: Padding(
      padding: const EdgeInsets.all(24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            'Actividad institucional',
            style: Theme.of(context).textTheme.titleLarge,
          ),
          const SizedBox(height: 8),
          Text(institutionName, style: const TextStyle(color: AppColors.slate)),
          const SizedBox(height: 24),
          _row('Dosis del resumen', appliedDoses),
          const Divider(height: 32),
          _row('Dosis de hoy', todayDoses, loading: isLoadingTodayDoses),
          const Divider(height: 32),
          _row(
            'Usuarios activos',
            activeVaccinators,
            loading: isLoadingVaccinators,
          ),
          const SizedBox(height: 20),
          const Text(
            '— indica que no hay una consulta disponible. El estado activo de un usuario no indica que esté en turno.',
            style: TextStyle(color: AppColors.slate, fontSize: 13),
          ),
        ],
      ),
    ),
  );

  Widget _row(String label, int? value, {bool loading = false}) => Row(
    children: [
      Expanded(child: Text(label)),
      const SizedBox(width: 16),
      if (loading)
        const SizedBox(
          width: 20,
          height: 20,
          child: CircularProgressIndicator(strokeWidth: 2),
        )
      else
        Text(
          value?.toString() ?? '—',
          style: const TextStyle(
            fontSize: 24,
            fontWeight: FontWeight.w700,
            color: AppColors.primary,
          ),
        ),
    ],
  );
}
