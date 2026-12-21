import 'package:flutter/material.dart';

import '../../../core/utils/uuid.dart';
import 'inventory_controller.dart';

/// Una evidencia = una operación con UUID estable. Nunca genera movimientos.
class CustodyRecordPage extends StatefulWidget {
  const CustodyRecordPage({
    super.key,
    required this.controller,
    required this.institutionId,
    required this.resource,
    required this.title,
    required this.explanation,
    this.fixed = const {},
  });
  final InventoryController controller;
  final String institutionId, resource, title, explanation;
  final Map<String, dynamic> fixed;
  @override
  State<CustodyRecordPage> createState() => _CustodyRecordPageState();
}

class _CustodyRecordPageState extends State<CustodyRecordPage> {
  final _form = GlobalKey<FormState>();
  final _note = TextEditingController();
  Map<String, dynamic>? _request;
  bool _busy = false, _exit = false;
  String? _error;

  @override
  void dispose() {
    _note.dispose();
    super.dispose();
  }

  Future<void> _leave() async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Revisa antes de registrar otra vez'),
        content: const Text(
          'La operación podría haberse guardado si se interrumpió la respuesta. Al salir se pierde este reintento. Consulta el historial antes de crear otra evidencia.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Continuar aquí'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Salir y consultar'),
          ),
        ],
      ),
    );
    if (mounted && yes == true) {
      setState(() => _exit = true);
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) Navigator.pop(context, false);
      });
    }
  }

  Future<void> _save() async {
    if (_busy || !_form.currentState!.validate()) return;
    _request ??= {
      'id': uuidV4(),
      ...widget.fixed,
      'note': _note.text.trim(),
    };
    setState(() {
      _busy = true;
      _error = null;
    });
    final ok = await widget.controller.post(
      widget.institutionId,
      widget.resource,
      _request!,
    );
    if (!mounted) return;
    setState(() {
      _busy = false;
      _error = ok
          ? null
          : widget.controller.error ?? 'No se pudo confirmar el registro.';
    });
    if (ok) {
      setState(() => _exit = true);
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) Navigator.pop(context, true);
      });
    }
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: !_busy && (_request == null || _exit),
    onPopInvokedWithResult: (didPop, _) {
      if (!didPop && !_busy) _leave();
    },
    child: Scaffold(
      appBar: AppBar(title: Text(widget.title)),
      body: SafeArea(
        child: Form(
          key: _form,
          child: ListView(
            padding: const EdgeInsets.all(24),
            children: [
              Text(widget.explanation),
              const SizedBox(height: 24),
              TextFormField(
                controller: _note,
                enabled: _request == null,
                decoration: const InputDecoration(
                  labelText: 'Evidencia y observaciones',
                ),
                minLines: 3,
                maxLines: 5,
                maxLength: 1000,
                validator: (v) => v == null || v.trim().isEmpty
                    ? 'Describe cómo verificaste este registro.'
                    : null,
              ),
              if (_error != null) ...[
                Text(
                  _error!,
                  style: TextStyle(color: Theme.of(context).colorScheme.error),
                ),
                const Text(
                  'El reintento conserva los mismos datos e identificador.',
                ),
                if ({
                  400,
                  401,
                  403,
                  404,
                  422,
                  503,
                }.contains(widget.controller.lastPostStatus))
                  TextButton(
                    onPressed: _busy
                        ? null
                        : () => setState(() {
                            _request = null;
                            _error = null;
                          }),
                    child: const Text('Corregir registro rechazado'),
                  ),
              ],
              const SizedBox(height: 16),
              FilledButton(
                onPressed: _busy ? null : _save,
                child: Text(
                  _busy
                      ? 'Guardando…'
                      : _request == null
                      ? 'Guardar evidencia'
                      : 'Reintentar mismo registro',
                ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
