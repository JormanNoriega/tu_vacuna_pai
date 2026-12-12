# Desarrollo local y atención sin conexión

1. Copia `services/api/.env.example` a `services/api/.env.local` y configura
   las credenciales necesarias. El archivo real no debe versionarse.
2. Copia `apps/mobile/.env.example` a `apps/mobile/.env`. Usa la dirección del
   servidor accesible desde el dispositivo: `localhost` funciona en el mismo
   equipo, pero un emulador o teléfono puede necesitar otra dirección.
3. Desde la raíz, ejecuta `.\scripts\dev-api.ps1` y, en otra terminal,
   `.\scripts\dev-mobile.ps1`.

**Atención:** arrancar Spring puede aplicar migraciones Flyway a la base indicada
en la configuración. Verifica que sea una base de desarrollo antes de iniciar;
utilizar la API en localhost no convierte automáticamente la base en local.

El dispositivo conserva las operaciones pendientes y está vinculado a la
cuenta que creó sus datos clínicos. Cerrar sesión no elimina ese vínculo: vuelve
a entrar con la misma cuenta para sincronizar. No borres los datos de la
aplicación mientras haya operaciones sin resolver.

Un lote declarado provisionalmente no modifica existencias ni crea movimientos.
Una coincidencia exacta y única con un lote de inventario puede conciliarse en
el servidor. En **Seguimiento pendiente**, el personal con permiso de lectura de
inventario puede consultar las declaraciones sincronizadas que siguen sin
conciliar; las declaraciones aún locales no aparecen en esa lista. La pantalla
es de consulta y no permite resolver manualmente coincidencias ambiguas.

## Validación del backend y conciliación manual

Desde `services/api`, con el JDK configurado en `JAVA_HOME`:

```powershell
.\mvnw.cmd -Ppostgres-local test
```

El perfil levanta PostgreSQL efímero en `127.0.0.1`, aplica y valida V1–V41
y apaga la instancia al terminar. No carga la configuración de Spring ni
credenciales externas; no requiere Docker. Simula únicamente el contrato mínimo
de Auth necesario para las migraciones, no una instalación completa de Supabase.

La cobertura PostgreSQL verifica concurrencia de declaraciones y lotes,
reintentos de conciliación, permisos y alcance institucional, rollback,
inmutabilidad de decisiones, identidad de actor en replays y protección de
dosis existentes frente a IDs reutilizados. También comprueba que una dosis
persistida puede anularse conservando su evidencia original.

El backend ofrece:

```text
PUT /api/v1/institutions/{institutionId}/inventory/clinical-lots/{declarationId}/resolution
{"operationId":"UUID","lotId":"UUID","reason":"Motivo de la decisión"}
```

Requiere `INVENTORY_WRITE` y alcance institucional. Exige la misma vacuna y
número de lote normalizado; permite conciliar discrepancias de fabricante o
vencimiento con motivo explícito. Conserva la declaración original y registra
actor, fecha y decisión inmutable, sin modificar dosis, saldos ni movimientos.
La interfaz de resolución manual todavía está pendiente.

### Verificación del 7 de diciembre de 2026

- Backend: suite completa con perfil PostgreSQL, sin fallos (480 casos, 7 omitidos).
- Flutter: 329 pruebas aprobadas y 2 omitidas. Análisis: solo el aviso previo
  `use_null_aware_elements` en `custody_workflow_page.dart`.
- V40 y V41 aplicadas mediante MCP al proyecto `jfxkrznzhfvecaaixkjv`, coincidente
  con los entornos locales. Se registraron sus checksums en
  `app.flyway_schema_history`: `1753728289` y `-376231149`.
- Verificados RLS, ausencia de acceso para `anon`/`authenticated` y trigger de
  inmutabilidad. Los chequeos de seguridad, rendimiento y salud no añadieron
  advertencias. Persisten las previas de
  [contraseñas filtradas](https://supabase.com/docs/guides/auth/password-security#password-strength-and-leaked-password-protection)
  y [funciones SECURITY DEFINER accesibles](https://supabase.com/docs/guides/database/database-linter?lint=0029_authenticated_security_definer_function_executable)
  (`is_app_super_admin`, `is_permission_granted`).
- La aplicación de esquema no despliega el binario Spring ni la app Flutter.
  Queda pendiente la comprobación clínica integral en navegador/dispositivo.

## Estado y recuperación automática de conexión

El dashboard muestra el estado de conexión y los cambios guardados localmente
pendientes de confirmación. Tener wifi o datos no se interpreta como una
sincronización exitosa: el estado «Conectado al servidor» requiere un ciclo
completado. Los rechazos siguen en la bandeja de pendientes para su revisión.

Se intenta sincronizar al iniciar la app, al recuperar la red, al volver a primer
plano y cada 30 segundos con red disponible. Los reintentos de transporte
conservan su espera progresiva. Sin red no se envían solicitudes ni se consumen
reintentos; la autorización offline y su ventana de vigencia siguen aplicándose.
Estos disparadores funcionan mientras el proceso puede ejecutarse: no son un
servicio de sincronización con la app cerrada o suspendida por el sistema.

Si la sesión cambia durante una solicitud, se descarta la respuesta tardía y
se conserva el cursor de pull. Las operaciones pueden reintentarse con sus IDs
originales. Reutilizar un ID de dosis local con datos distintos produce un error
y conserva la evidencia y el comando originales.

Comprobación manual pendiente en dispositivo:

1. Abrir una atención y activar modo avión: debe aparecer «modo offline».
2. Guardar datos clínicos y comprobar que aparecen como pendientes.
3. Recuperar la red: debe comenzar un intento automático sin reiniciar la app.
4. Interrumpir y recuperar la API manteniendo el wifi: debe recuperarse mediante
   la comprobación periódica, conservando los pendientes durante la interrupción.
5. Salir y volver a la app; comprobar el estado y que la atención en curso se
   conserva. Revisar en servidor que los reintentos no duplicaron las dosis.
