# Diseño funcional: etapa 0 (saneamiento) y etapa 1 (depósito institucional)

**Estado:** etapa 0 y etapa 1 (web) implementadas el 2026-12-20. Ver [implementación](#implementación-de-la-etapa-1-2026-12-20). · **Base:** [auditoría integral](16-auditoria-integral-flujo.md), §8 y §13.

---

## Etapa 0: saneamiento

Objetivo: que lo existente sea confiable y coherente con su documentación. Ningún flujo de usuario cambia, salvo los permisos del superadmin.

| # | Cambio | Detalle | Verificación |
|---|---|---|---|
| 0.1 (H2) | Vencimiento de la dosis en hora de Bogotá | `ClinicalLotService.validateExpiry`: usar `America/Bogota`, igual que `InventoryService.OPERATIONAL_ZONE`. | Prueba: dosis a las 20:00 del día de vencimiento → aceptada. Dosis el día siguiente → rechazada. |
| 0.2 (H1) | Apagar los indicadores experimentales | `reservations-enabled` e `installation-keys-enabled` en `false` en `application.yml`. `custody-workflow-enabled` sigue en `true` porque la web y el móvil lo usan. **Corregir la documentación** (docs 09 y 15) para que describa el valor real. | `InventoryApiFeatureFlagsTest`. Confirmar que ningún entorno desplegado los activa por variable de entorno. |
| 0.3 (H11) | Prueba de migraciones robusta | `allMigrationsApplyAndValidateWithoutPendingChanges`: comparar con la última versión presente en `db/migration`, no con un número fijo. | La suite `postgres-local` en verde. |
| 0.4 (H10) | Superadmin limitado a lo global | Nueva migración que **quita** al rol `SUPER_ADMIN`: `PATIENT_*`, `ATTENTION_*`, `INVENTORY_*`, `MERGE_RESOLVE`. **Conserva**: `INSTITUTION_WRITE`, `USER_READ`, `USER_MANAGE`, `CATALOG_*`, `CATALOG_GLOBAL_*`, `CATALOG_CONFIG_*` (necesario para sembrar y clonar el catálogo de una institución). | Pruebas: el superadmin recibe 403 en inventario y atenciones, y sigue creando instituciones, administradores y catálogo. Revisar el inicio del superadmin en el **móvil** (la web no consulta métricas para él). Revisar si alguna cuenta superadmin tiene además otro rol. |
| 0.5 | Ejecutar las pruebas condicionadas contra PostgreSQL de pruebas | `InventoryPostgresConcurrencyTest`, `InventoryPostgresMigrationTest`, `DisposablePostgresInventoryTest`, `InstallationKeyPostgresRaceTest`. | Informe con los resultados. Si algo falla, se corrige antes de la etapa 1. |
| 0.6 (H9) | Consulta de verificación de saldo | Consulta de solo lectura: `available_vials` frente a la suma del libro (`ENTRY + RETURN + DEPOT_CORRECTION − DISPATCH`) por lote. Inicialmente como prueba o script, sin interfaz. | Ejecutarla contra la base de pruebas e informar las divergencias. |

**Supervisión global (futuro):** si más adelante el superadmin necesita *ver* inventarios, se crea un permiso de lectura nuevo (`INVENTORY_SUPERVISE`), auditado, sin escritura. No forma parte de la etapa 0.

---

## Etapa 1: depósito institucional completo

### Principios
- El saldo del depósito cambia **solo** mediante movimientos del libro, con UUID idempotente, lote bloqueado (`FOR UPDATE`), motivo obligatorio y actor registrado.
- Nunca hay saldos negativos ni se edita o borra un movimiento. Una corrección es un movimiento nuevo.
- Un solo depósito por institución (decisión 2).

### 1.1 Ingreso documentado (recepción institucional)

Hoy cada entrada es suelta (`ENTRY` + nota libre). La propuesta es un **documento de ingreso** que agrupa varias líneas.

| Campo | Obligatorio | Nota |
|---|---|---|
| Procedencia | Sí | `SECRETARIA_SALUD`, `MINISTERIO`, `COMPRA`, `TRASLADO`, `DONACION`, `OTRO` |
| Entidad que entrega | Sí | Texto (p. ej. «Secretaría Departamental del Cesar») |
| Número de remisión o acta | No | |
| Fecha y hora de recepción | Sí | Hora de Bogotá |
| Temperatura de llegada (°C) | No | Si está fuera de rango (2–8 °C, configurable), se pide la decisión: aceptar todo o ingresar a cuarentena |
| Responsable que recibe | Automático | El actor |
| Observaciones | No | |
| Líneas | Sí (≥1) | Lote existente o nuevo (fabricante, número, vencimiento, dosis por frasco) + frascos |

- Cada línea genera un movimiento `ENTRY` que referencia el ingreso (`intake_id`). **Todo el documento es una sola transacción**: se confirma completo o no se confirma.
- Se rechaza un lote ya vencido. Si vence en menos del umbral de alerta, se advierte.
- **H4:** solo se admiten vacunas activas y habilitadas en la institución.
- Las entradas sueltas que ya existen siguen válidas: el endpoint actual se conserva y su `intake_id` queda nulo.

### 1.2 Bajas del depósito

Nuevo movimiento **`WRITE_OFF`**, que resta del saldo disponible. Motivos:
`EXPIRED` (vencido), `BROKEN` (rotura), `COLD_CHAIN` (ruptura de cadena de frío), `LOST` (pérdida o faltante), `OTHER`.

- `EXPIRED` solo se permite si el lote está vencido (fecha de Bogotá).
- Requiere nota y, si se quiere, la referencia de un acta de baja.

### 1.3 Cuarentena con destino (H7)

Hoy la cuarentena es un estado final de los eventos de custodia y no tiene saldo. La propuesta: el lote tiene **dos saldos**, `available_vials` y `quarantined_vials`.

| Movimiento | Efecto |
|---|---|
| `QUARANTINE_IN` | disponible → cuarentena (p. ej. sospecha de cadena de frío en el depósito) |
| Devolución confirmada como cuarentena | → cuarentena (hoy no afecta ningún saldo) |
| Ingreso con temperatura fuera de rango | → cuarentena directamente |
| `QUARANTINE_RELEASE` | cuarentena → disponible. Exige evidencia (concepto técnico o soporte) y nota. |
| `WRITE_OFF` desde cuarentena | cuarentena → baja |

- No se despacha desde cuarentena.
- **Historial:** las devoluciones ya confirmadas como `RETURN_QUARANTINED` **no** se suman automáticamente. El admin las incorpora explícitamente con una operación de regularización que referencia el evento original. No se hace un backfill por suposición.

### 1.4 Conteo físico y ajuste

1. El admin inicia un **conteo** (todos los lotes o un filtro). El sistema congela el saldo esperado de cada lote en ese momento.
2. Registra el conteo físico por lote: frascos disponibles y en cuarentena.
3. El sistema muestra las diferencias. Las líneas sin diferencia se cierran sin generar movimiento.
4. Para cada diferencia, el admin elige un motivo y confirma. Se genera `ADJUSTMENT_IN` o `ADJUSTMENT_OUT` vinculado al conteo.
5. Si hubo movimientos entre el inicio y el cierre del conteo, se avisa y se pide recontar los lotes afectados.

### 1.5 Alertas de vencimiento

- Umbrales configurables en el servidor (por defecto 90, 60 y 30 días).
- Las alertas incluyen los lotes con saldo en **depósito, cuarentena o custodia** de vacunadores (estos últimos se informan aparte).
- Se muestran en una tarjeta del inicio del admin, en un filtro del inventario y en una sugerencia de baja para los lotes vencidos con saldo.
- No se envían notificaciones push ni correos en esta etapa.

### 1.6 Vista del depósito

Por vacuna y lote: disponible, en cuarentena, en tránsito, en custodia (informativo, por entrega, hasta la etapa 2) y vencimiento. Kardex por lote: libro de movimientos con saldo corrido.

### Cambios de datos previstos (resumen, sin SQL todavía)

- Tabla de ingresos y columna `intake_id` en `inventory_movements`.
- Nuevos tipos de movimiento: `WRITE_OFF`, `QUARANTINE_IN`, `QUARANTINE_RELEASE`, `ADJUSTMENT_IN`, `ADJUSTMENT_OUT`, con su motivo.
- Columna `quarantined_vials` en el lote.
- Tablas de conteo (cabecera y líneas).
- Todo aditivo y sin backfill.

### Permisos

| Acción | Permiso |
|---|---|
| Ingreso, baja, cuarentena, conteo y ajuste | `INVENTORY_WRITE` (admin institucional) |
| Liberar de cuarentena y ajustes | `INVENTORY_WRITE` + evidencia. *¿Exigir un segundo aprobador? → decisión pendiente* |
| Consultas, kardex y alertas | `INVENTORY_READ` |

### Clientes

Se propone construir la etapa 1 **primero en la web**, porque es trabajo de escritorio del admin, y después en el móvil. El móvil conserva sus funciones actuales mientras tanto.

### Criterios de aceptación

- Ningún saldo negativo, ni con operaciones concurrentes (prueba en PostgreSQL real, no solo H2).
- Un reintento con el mismo UUID no duplica nada; reutilizar un UUID con otros datos se rechaza.
- Tras cada operación, la consulta de verificación (0.6) no muestra divergencias.
- Aislamiento: ninguna operación cruza instituciones; el superadmin recibe 403.

---

## Decisiones adoptadas (2026-12-20)

1. **Sin segundo aprobador.** Liberar de cuarentena exige soporte (`evidence`) y observación; cada ajuste exige motivo y explicación por lote; cada movimiento guarda quién (`recorded_by`) y cuándo (`recorded_at`). Solo lo hace el rol con `INVENTORY_WRITE`. Un aprobador se puede agregar después sin cambiar los movimientos.
2. **Temperatura: 2–8 °C es la regla del depósito PAI ordinario, no una regla universal.** Sustento: MinSalud indica 2–8 °C para los consultorios de vacunación, y la regulación exige respetar el rango declarado por el fabricante, incluidos biológicos que requieren congelación o ultracongelación. Por eso:
   - Cada biológico del catálogo global tiene una **condición de conservación** (`V45`, `vaccine_storage_conditions`): sin registro es *PAI ordinario* y usa `app.inventory.intake.temperature-min/max` (2,0–8,0 °C); un biológico **especial** lleva su propio rango (−100 a 60 °C) y la **fuente** que lo respalda (ficha técnica, lineamiento o circular).
   - Un biológico especial con el rango **sin definir no admite ingresos**: el sistema no asume que le sirve el rango general.
   - Un ingreso no mezcla biológicos con condiciones distintas (se registran por separado) y guarda el rango aplicado (`applied_min_celsius`, `applied_max_celsius`).
   - Solo el catálogo global (`CATALOG_GLOBAL_WRITE`, superadmin) define la condición; los administradores la consultan. Cada cambio queda en `vaccine_storage_condition_changes` (quién y cuándo).
3. **Web primero**, con la condición de cierre de que las reglas estén en el servidor: la validación de vacuna activa y habilitada (H4) se aplica también en los endpoints que usa el móvil (`/lots`, `/lots-with-entry`, `/entries`).
4. Ninguna configuración del repositorio activa reservas ni claves de instalación por variable de entorno.

## Implementación de la etapa 1 (2026-12-20)

| Pieza | Dónde |
|---|---|
| Migración | `V44__inventory_institutional_depot.sql`: `inventory_intakes`, `inventory_counts`, `inventory_count_lines`; en el lote `quarantined_vials`; en el movimiento `balance`, `reason`, `evidence`, `intake_id`, `count_id`, `custody_event_id` y los tipos nuevos con sus CHECK. RLS activado y permisos revocados a `anon`/`authenticated` en las tablas nuevas. |
| Efecto de cada movimiento | `DepotLedger` (una sola definición; la consulta `ledger_balance_check.sql` la replica). |
| Servicio | `DepotService`; reutiliza `InventoryService.validateOrInsertLot` para los lotes nuevos del ingreso. |
| API | `DepotController`, bajo `/api/v1/institutions/{id}/inventory/depot`: `lots`, `lots/{lotId}/kardex`, `expiry-alerts`, `expiry-settings`, `intakes`, `write-offs`, `quarantines`, `quarantine-releases`, `quarantined-returns`, `counts` (+ `lines/{lotId}`, `close`, `cancel`). Documentada en `docs/api/openapi.yaml`. |
| Web | Inventario: pestañas «Lotes y existencias» (saldos, filtros, kardex, baja, cuarentena, liberación), «Ingresos» (documento con varias líneas) y «Conteos físicos». Las devoluciones en cuarentena por incorporar aparecen en «Ajustes y regularizaciones». El inicio muestra los vencimientos con los umbrales del servidor. |

Comportamientos a conocer:

- Un **ingreso** se confirma completo o no se confirma. Se rechaza un lote vencido; si vence dentro del umbral mayor (90 días) se devuelve una advertencia. Un lote nuevo con la misma vacuna, laboratorio y número que uno existente se rechaza con un mensaje para elegir el existente. Cada lote va en una sola línea del ingreso.
- **Temperatura fuera de rango**: sin decisión se rechaza; `ACCEPTED` exige observación; `QUARANTINED` ingresa todas las líneas al saldo en cuarentena.
- **Baja** `EXPIRED` solo si el lote ya venció (fecha de Bogotá). **Liberar** un lote vencido no se permite: solo darlo de baja.
- **Devoluciones en cuarentena**: confirmar una devolución como cuarentena sigue sin mover saldos; el admin la incorpora al saldo en cuarentena por su cantidad completa y una sola vez (también las históricas).
- **Conteo**: uno abierto por institución; incluye los lotes con saldo o aún vigentes. Al registrar lo contado se fija el saldo esperado; si el lote se mueve después, el cierre se rechaza y pide recontarlo. Los ajustes usan un UUID derivado del conteo, el lote y el saldo, así que un cierre repetido no duplica.
- **«Con vacunadores»** (`inCustodyVials`) es informativo: recibido menos devoluciones y novedades. El consumo clínico aún no descuenta frascos (etapa 3).
- El **kardex** calcula el saldo corrido en orden de registro (`recorded_at`), no de fecha declarada.

Pruebas:

- `DepotPostgresIntegrationTest` (PostgreSQL embebido, 10 pruebas): atomicidad del ingreso, reintentos idempotentes y UUID reutilizado con otros datos, vacuna deshabilitada, lote duplicado, vencimiento próximo, temperatura fuera de rango, ningún despacho desde cuarentena, cuarentena/liberación/baja sin saldos negativos, incorporación única de devoluciones, conteo con recuento obligatorio y ajustes, despachos y bajas concurrentes sin sobregiro, alertas y aislamiento entre instituciones. Después de cada prueba, la consulta de verificación del libro debe devolver cero filas.
- Suite normal: 481 pruebas, 0 fallas. `postgres-local`: 23/23. Web: `tsc`, `eslint` y 22 pruebas de Vitest.
- Base de pruebas: V44 aplicada; verificación del libro con los saldos nuevos: 0 divergencias.

Cierre de la etapa 1 (2026-12-20, segunda parte):

- H4 aplicado en `InventoryService` (`createLot`, `createLotWithEntry`, `recordEntry`) mediante `requireVaccineEnabled`, que también usa el depósito.
- `V45__vaccine_storage_conditions.sql`, `VaccineStorageConditionService` y su controlador (`/api/v1/catalogs/vaccines/storage-conditions`, `/{vaccineId}/storage-condition`). Web: columna «Conservación» en el catálogo global y rango por biológico en el formulario de ingreso.
- `DepotControllerTest` (MockMvc, 7 pruebas): el superadmin y quien solo lee no escriben, contrato del ingreso, validación previa al servicio, 400 por reglas y 409 por conflictos, y que solo el catálogo global define la conservación.
- `DepotPostgresIntegrationTest`: 12 pruebas (se agregaron biológicos especiales e H4 en los endpoints antiguos). Suite normal 488/488 (7 condicionadas omitidas); `postgres-local` 25/25. V45 aplicada en la base de pruebas; verificación del libro: 0 divergencias.

Fuera del alcance de la etapa 1 (se hará con las etapas siguientes): pantallas del móvil para ingresos, bajas, cuarentena y conteos.
