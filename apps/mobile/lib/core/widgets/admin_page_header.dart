import 'package:flutter/material.dart';

import '../../app/theme/app_theme.dart';

/// Cabecera administrativa: contexto, tarea y acciones con espacio adaptable.
class AdminPageHeader extends StatelessWidget {
  const AdminPageHeader({
    super.key,
    required this.institution,
    required this.title,
    required this.description,
    this.actions = const [],
  });

  final String institution;
  final String title;
  final String description;
  final List<Widget> actions;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) {
      final heading = Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            institution,
            style: const TextStyle(
              color: AppColors.success,
              fontWeight: FontWeight.w600,
            ),
          ),
          const SizedBox(height: 8),
          Text(title, style: Theme.of(context).textTheme.headlineSmall),
          const SizedBox(height: 8),
          Text(
            description,
            style: Theme.of(context).textTheme.bodyMedium
                ?.copyWith(color: AppColors.slate),
          ),
        ],
      );
      final controls = Wrap(
        spacing: 12,
        runSpacing: 12,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: actions,
      );
      if (constraints.maxWidth < 1100 || actions.isEmpty) {
        return Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            heading,
            if (actions.isNotEmpty) ...[const SizedBox(height: 20), controls],
          ],
        );
      }
      return Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(child: heading),
          const SizedBox(width: 32),
          ConstrainedBox(
            constraints: BoxConstraints(maxWidth: constraints.maxWidth * .46),
            child: controls,
          ),
        ],
      );
    },
  );
}
