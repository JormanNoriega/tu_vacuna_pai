# Diseño funcional: etapa 3 (consumo en la atención)

**Estado:** APROBADO con precisiones (2026-12-20), ver §12, e IMPLEMENTADO (V47), ver §13. Sin commit. · **Base:** [auditoría integral](16-auditoria-integral-flujo.md) §4, §9, §11 y §12; [doc 18](18-diseno-etapa-2-custodia.md) (custodia por vacunador × lote, V46); [doc 13](13-plan-inventario-entregas-consumo.md) §4–§5 (monodosis, multidosis, excepción logística); [doc 03](03-consumo-y-offline.md) (frasco abierto, atomicidad, excepciones).

---

## 1. Problema

Hoy una dosis aplicada **no mueve inventario**:

- `applied_doses.lot_id` es un UUID sin FK que puede apuntar a un lote real o a un lote provisional (H3).
- El lote se elige entre **todos** los lotes de la institución, no entre los que el vacunador tiene en custodia (H5).
- La custodia de la etapa 2 nunca baja por aplicaciones, así que el saldo de custodia y el límite de devolución ignoran lo aplicado (la mitad pendiente de H6).
- El único vínculo entre dosis y entrega es manual (`inventory_clinical_links`, V39).

## 2. Objetivo de la etapa

1. Cada dosis registrada **después de activar la etapa** produce, en la misma transacción, un **resultado de consumo**: consumo normal o incidencia logística. Nunca las dos cosas, nunca ninguna.
2. El consumo normal descuenta la custodia del vacunador mediante un **frasco abierto** (entidad nueva), con movimiento en el libro de custodia.
3. La atención **no pide el lote si no hace falta**: frasco abierto compatible, si no, lote de la custodia por FEFO.
4. La dosis referencia lote real y lote provisional en **columnas separadas con FK** (H3).
5. Una aplicación clínica real **nunca se pierde por logística**: si no hay saldo, queda registrada con una incidencia que el admin concilia.

Fuera de esta etapa: liquidación y conteos con ajuste (etapa 4), vínculo atención → jornada y territorio (etapa 5), cuota offline por dispositivo y frascos multidosis compartidos (etapa 6).

## 3. Conceptos

| Concepto | Qué es | Qué no es |
|---|---|---|
| **Frasco abierto** | Un frasco concreto que salió del saldo cerrado de una custodia. UUID, código corto visible, lote, custodio, dosis nominales (`doses_per_vial` del lote), apertura, estado. | No es un frasco físico identificado de antemano: los cerrados se siguen contando por lote. No certifica aptitud. |
| **Consumo** | El efecto logístico de **una** dosis aplicada. Uno por dosis (clave = id de la dosis). | No es la dosis clínica: la dosis vive en `applied_doses`, el consumo la referencia. |
| **Incidencia logística** | Consumo que no pudo descontarse (sin custodia, sin saldo, lote provisional, custodia incompleta, etc.), con su motivo. | No es un error ni bloquea la atención. No crea saldo negativo. |

Unidades separadas (principio aprobado): la custodia cuenta **frascos cerrados**; el frasco abierto cuenta **dosis nominales usadas y remanentes**. Una dosis aplicada nunca se resta como frasco salvo a través de la apertura.

## 4. Flujo de una dosis

```mermaid
flowchart TD
  D[Dosis registrada<br/>REST o REGISTER_APPLIED_DOSE] --> L{¿Lote real<br/>identificado?}
  L -- provisional / sin lote --> I1[Incidencia: LOT_UNRESOLVED]
  L -- sí --> C{¿Custodia del vacunador<br/>en ese lote?}
  C -- no --> I2[Incidencia: NOT_IN_CUSTODY]
  C -- sí --> O{¿Frasco abierto del lote<br/>con dosis remanentes?}
  O -- sí --> U[Consumo: usa el frasco abierto]
  O -- no --> H{¿held_vials > 0?}
  H -- sí --> A[Abre frasco: CONSUMPTION_OPEN −1<br/>y consume]
  H -- no, custodia incompleta --> I3[Incidencia: CUSTODY_INCOMPLETE]
  H -- no --> I4[Incidencia: NO_BALANCE]
  A --> M{¿Monodosis?}
  M -- sí --> X[Frasco EXHAUSTED en la misma transacción]
  M -- no --> K[Frasco queda OPEN]
```

- **Monodosis** (`doses_per_vial = 1`): abrir y agotar ocurren juntos; para el usuario es invisible.
- **Multidosis**: ver decisión 2 (§10). El modelo lo soporta desde el inicio; la propuesta es no activarlo todavía.
- El **lote vencido** para la fecha de aplicación sigue rechazando la dosis (regla clínica existente, hora de Bogotá). Es la única validación de inventario que bloquea el registro.
- El custodio es el **profesional de la atención** (`attentions.professional_id`), no quien sincroniza.

## 5. Selección del lote en la atención

Orden de propuesta en el móvil (y en el servidor, si la dosis llega sin lote):

1. Frasco abierto del vacunador para esa vacuna (multidosis, cuando se active).
2. Lote de su custodia con saldo, **vencimiento más próximo primero (FEFO)**, excluyendo vencidos a la fecha de aplicación.
3. Si hay empate real (mismo vencimiento, distinto lote) se pide elegir; no se elige a ciegas.
4. «Usar otro lote» sigue disponible (lote de la institución o provisional), con **motivo obligatorio**. Esa dosis se registra y genera una incidencia, no un rechazo.

El móvil guarda localmente una copia de «Mi custodia» (lotes y saldos) para preseleccionar sin conexión. **Es solo una ayuda de selección, no una cuota**: el servidor decide el consumo al recibir la dosis, y si el saldo ya no alcanza produce una incidencia. La cuota exclusiva por dispositivo es la etapa 6.

## 6. Incidencias logísticas y bandeja de conciliación

| Motivo | Cuándo |
|---|---|
| `LOT_UNRESOLVED` | Lote provisional sin resolver, o dosis sin lote. |
| `NOT_IN_CUSTODY` | El lote existe pero el vacunador no tiene custodia de él (H5). |
| `NO_BALANCE` | Tiene custodia, pero sin frascos cerrados ni frasco abierto con remanente. |
| `CUSTODY_INCOMPLETE` | Sin saldo y con entregas históricas sin adoptar: puede que sí lo tenga. |
| `MULTIDOSE_PENDING` | Lote multidosis mientras la multidosis no esté activa (decisión 2). |
| `OTHER_LOT_DECLARED` | El vacunador eligió «otro lote» con motivo. |

Web, nueva pestaña **«Pendientes de conciliación»** (Entregas y custodia): por vacunador, lote y motivo. Acciones del admin (`INVENTORY_WRITE`), cada una con motivo, actor y UUID:

- **Consumir ahora** desde una custodia con saldo (por ejemplo, tras adoptar la historia o resolver el lote provisional): genera la apertura y el movimiento que faltaban. Se recalcula; nunca descuenta dos veces.
- **Documentar sin efecto en existencias**: la incidencia queda cerrada como diferencia reconocida, para la liquidación (etapa 4).

Resolver un lote provisional (V41) **no** consume automáticamente: la incidencia queda lista para «consumir ahora».

## 7. Anulación de una dosis

Anular una dosis **no devuelve el frasco** (doc 03: pudo haberse usado o desperdiciado). La anulación marca su consumo como «por revisar» en la bandeja. El admin decide:

- **Error de registro, el frasco sigue cerrado** → reversión trazable (`CONSUMPTION_REVERSAL_IN`, +1 a la custodia) con motivo. En monodosis el frasco queda `REVERSED`.
- **El frasco se usó o se perdió** → se mantiene el consumo; en multidosis, la dosis vuelve a contar como remanente o como desperdicio según decida.

## 8. Cambios de datos previstos (sin SQL todavía)

- `inventory_open_vials`: institución, custodia, lote, vacunador, `short_code` (único por institución), `nominal_doses`, `used_doses`, `discarded_doses`, estado (`OPEN`, `EXHAUSTED`, `DISCARDED`, `REVERSED`), apertura y cierre (actor, fecha, motivo). Restricción: `used + discarded ≤ nominal`. **Un solo frasco `OPEN` por custodia** (índice parcial), que es la simplificación propuesta en el doc 03.
- `inventory_dose_consumptions`: PK = `dose_id` (FK a `applied_doses`), resultado (`CONSUMED` / `INCIDENT`), motivo, frasco abierto (si consumió), custodia, estado de revisión, resolución. Esta PK es la idempotencia duradera: un reintento de la dosis, aun después de purgar `processed_operations`, no puede consumir dos veces.
- `inventory_custody_movements`: nuevos tipos `CONSUMPTION_OPEN` (−1, fuente: frasco abierto) y `CONSUMPTION_REVERSAL_IN` (+1, fuente: frasco y nota). `assignment_id` pasa a ser opcional **solo** para estos tipos, porque la custodia consolidada no sale de una entrega concreta. Un frasco se abre una sola vez (UNIQUE por `open_vial_id` y tipo).
- `applied_doses`: columnas nuevas `inventory_lot_id` (FK a `inventory_lots`) y `provisional_lot_id` (FK a `clinical_provisional_lots`), con CHECK de que no estén ambas. Se llenan para la historia según a qué tabla apunte hoy `lot_id`; `lot_id` se conserva sin cambios por compatibilidad (H3).
- Fecha de activación por institución (`consumption_enabled_from`): las dosis anteriores **no** generan consumo retroactivo. Quedan como historia, igual que en la etapa 2.
- Todo aditivo; RLS activado y sin acceso para `anon` y `authenticated`, como V44–V46.

Orden de bloqueo: custodia → frasco abierto (el mismo orden que ya usan entrega → custodia en la etapa 2).

## 9. Vistas

| Usuario | Vista | Cambio |
|---|---|---|
| Vacunador (móvil) | Nueva atención | Lote preseleccionado desde su custodia (FEFO); «otro lote» con motivo; aviso si quedará como incidencia. |
| Vacunador (móvil) | Mi custodia | Muestra el consumo en el libro y las dosis con incidencia propias. |
| Admin (web) | Custodia por vacunador | Kardex con `CONSUMPTION_OPEN` y enlace a la dosis; frascos abiertos. |
| Admin (web) | Pendientes de conciliación | Nueva (§6). |
| Admin (web) | Depósito | Sin cambios de fórmula: «Con vacunadores» ya es la suma de saldos de custodia y ahora baja con el consumo. |

## 10. Decisiones para aprobar

1. **La logística nunca rechaza una dosis** (salvo lote vencido, que es regla clínica). Lote fuera de custodia o sin saldo → incidencia. *Alternativa:* rechazar en línea cuando el lote no está en custodia. Recomiendo la incidencia: la mayoría de las dosis llegan por sincronización, cuando la vacuna ya se aplicó.
2. **Multidosis: modelo completo, activación diferida.** En esta etapa solo consumen los lotes monodosis; los multidosis registran `MULTIDOSE_PENDING`. Activarla exige reglas por biológico (tiempo tras apertura, reconstitución) validadas con una fuente, como hicimos con la temperatura en V45. *Alternativa:* activar ya una multidosis básica (abrir, contar dosis, descarte manual) sin límite de tiempo automático. **Advertencia:** varias vacunas del PAI vienen en multidosis, así que con la opción recomendada una parte importante de las dosis quedará pendiente hasta la siguiente iteración. Necesito tu criterio aquí.
3. **Regla de selección: FEFO fijo** en esta etapa, sin configuración por institución. Se puede volver configurable después sin cambiar datos.
4. **Sin consumo retroactivo**: solo desde la fecha de activación de cada institución.
5. **Anulación sin devolución automática** (§7), con reversión explícita del admin.
6. **Columnas separadas para el lote** (`inventory_lot_id` / `provisional_lot_id`) conservando `lot_id` (H3).
7. **El vínculo clínico manual de V39** (`inventory_clinical_links`) queda como evidencia histórica de solo lectura para dosis anteriores a la activación; las nuevas usan el consumo.

## 11. Criterios de aceptación

- Toda dosis posterior a la activación tiene exactamente un registro de consumo (consulta de verificación, como `custody_ledger_check.sql`).
- `held_vials` sigue igual a la suma de su libro, ahora con consumos y reversiones.
- Para todo frasco abierto: `used_doses` = dosis consumidas que lo referencian; `used + discarded ≤ nominal`.
- Dosis simultáneas sobre una custodia con 1 frasco: una consume y la otra queda `NO_BALANCE`; nunca saldo negativo (PostgreSQL real).
- Reintentos de la misma dosis (REST y sincronización) no duplican el consumo; fallos parciales revierten dosis y consumo juntos.
- Una devolución ya no puede superar lo que queda tras consumir (cierra H6).
- Los flujos de las etapas 1 y 2 siguen pasando sus pruebas.

## 12. Decisiones aprobadas y precisiones (2026-12-20)

Las siete decisiones de §10 se aprobaron. La multidosis queda **diferida** (opción recomendada). Precisiones que prevalecen sobre el texto anterior:

1. **Lote vencido: antes y después de aplicar.**
   - *Antes de aplicar:* el móvil no permite elegir un lote vencido para la fecha de aplicación (ni de la custodia, ni de la institución, ni provisional).
   - *Después de aplicar:* si una dosis llega (por sincronización o REST) con un lote vencido, **no se rechaza ni se borra**. Se conserva y genera una incidencia **crítica** `EXPIRED_LOT`, sin consumo automático. Esto reemplaza el rechazo actual de `ClinicalLotService`, también para dosis anteriores a la activación, que reciben esa incidencia y ninguna otra.
2. **Multidosis diferida, sin falsear existencias.**
   - Se construye la entidad de frasco abierto, pero ningún lote multidosis la usa todavía.
   - Una dosis de lote multidosis se registra clínicamente con normalidad y su resolución logística es `MULTIDOSE_PENDING`: **no** descuenta un frasco cerrado, **no** abre ni agota un frasco y **no** se presenta como consumo confirmado.
   - `MULTIDOSE_PENDING` es una categoría propia, distinta de las incidencias por falta de custodia, saldo, lote o vencimiento; la bandeja la muestra aparte.
   - La activación futura debe contemplar, como mínimo: biológico, presentación, fabricante cuando corresponda, fecha y hora de apertura o reconstitución, contexto intramural o extramural, tiempo máximo de uso y condiciones de conservación, con fuente verificable (Circular 026 de 2017, a la que remiten los lineamientos PAI 2025, distingue líquidas y liofilizadas e intramural y extramural). No hay regla universal.
3. **Activación por institución con fecha y hora.** `consumption_enabled_at` es un instante (`timestamptz`), mostrado e interpretado en hora de Colombia. La comparación es con el instante de aplicación de la dosis, no con el de sincronización: una dosis aplicada antes no genera resolución logística aunque llegue después; una aplicada después sí, aunque llegue días más tarde. Una vez fijada y alcanzada, no se modifica.
4. **Criterio de aceptación corregido.** Toda dosis aplicada después de la activación tiene **exactamente una resolución logística**: consumo confirmado (`CONSUMED`), incidencia pendiente de conciliación (`INCIDENT`) o multidosis pendiente (`MULTIDOSE_PENDING`). Nunca más de una ni ninguna. Reemplaza al primer criterio de §11.

Alcance confirmado: consumo monodosis, incidencias logísticas, frasco abierto preparado para multidosis sin activar y bandeja de conciliación. No se adelanta la liquidación (etapa 4) ni el consumo offline (etapa 6).

## 13. Implementación (2026-12-20)

**Migración `V47__inventory_dose_consumption.sql`:**

- `inventory_consumption_settings`: activación por institución (`enabled_at`, instante). Un trigger permite reprogramarla solo mientras esté en el futuro y nunca hacia el pasado.
- `applied_doses.inventory_lot_id` y `provisional_lot_id`, ambas con FK. Se llenaron para la historia según a qué tabla apunta `lot_id`, que no cambia.
  - *Ajuste al §8:* pueden coexistir. La declaración provisional se conserva como origen aunque al registrar ya se conozca el lote real.
- `inventory_open_vials`: número visible (`F-000123`), dosis nominales, usadas y descartadas, estado y custodia (FK compuesta).
  - Un solo frasco `OPEN` por custodia.
  - En esta etapa todos son monodosis y nacen `EXHAUSTED`.
- `inventory_custody_movements`: tipos nuevos `CONSUMPTION_OPEN` (−1) y `CONSUMPTION_REVERSAL_IN` (+1, con nota), con `open_vial_id`.
  - `assignment_id` es opcional solo para estos dos tipos.
  - Un frasco se abre una vez y se revierte a lo sumo una vez.
- `inventory_dose_resolutions`: PK = id de la dosis, que es la idempotencia duradera. Resultado `CONSUMED` / `INCIDENT` / `MULTIDOSE_PENDING`, con un CHECK de forma por resultado. Es inmutable.
- `inventory_dose_resolution_actions`: decisiones del administrador, inmutables. El estado de la bandeja se deriva de ellas.
  - `CONSUME_NOW` y `DOCUMENT` cierran una incidencia.
  - `REVERSE` y `KEEP` deciden sobre una dosis anulada que había consumido.
  - Índices únicos: una sola decisión de cada clase por dosis.
- RLS activado y sin acceso para `anon` y `authenticated`.

*Ajuste al §6:* `OTHER_LOT_DECLARED` no es un motivo aparte. Un lote elegido fuera de la custodia queda como `NOT_IN_CUSTODY` y guarda el motivo del vacunador en `declared_note`. Si el lote elegido sí está en su custodia, consume normalmente.

**Backend:**

- `ClinicalLotService.resolve` devuelve una `LotReference` (lote real, declaración, vencido) y **ya no rechaza** el lote vencido.
- `AttentionService.registerDose` guarda la dosis y llama a `DoseLogisticsPolicy.settle` en la misma transacción, por REST y por `REGISTER_APPLIED_DOSE`.
- `DoseConsumptionService.settle` decide en este orden:
  1. Vencido → `EXPIRED_LOT`, también antes de la activación.
  2. Aplicada antes de la activación → nada.
  3. Sin lote real → `LOT_UNRESOLVED`.
  4. Nunca entregado a ese vacunador → `NOT_IN_CUSTODY`.
  5. Multidosis → `MULTIDOSE_PENDING`.
  6. Con saldo → abre y agota un frasco (`CONSUMED`).
  7. Sin saldo → `CUSTODY_INCOMPLETE` si hay historia sin adoptar; si no, `NO_BALANCE`.
- El custodio es el profesional de la atención. Bloquea la custodia y vuelve a comprobar la resolución tras el bloqueo.
- Endpoints (`ConsumptionController`):
  - GET/PUT `/inventory/consumption/activation`.
  - GET `/inventory/consumption/reconciliation?filter=pending|multidose|resolved|all`.
  - POST `/inventory/consumption/reconciliation/{doseId}/actions`.
  - GET `/inventory/my-consumption-incidents`.
- El kardex de custodia muestra el frasco y la dosis de cada consumo.

**Web:**

- Pestaña «Pendientes de conciliación» en *Entregas y custodia*:
  - Activación (ahora o programada, en hora de Colombia).
  - Aviso de lotes vencidos.
  - Filtros: pendientes, multidosis aparte, resueltas y todas.
  - Decisiones con motivo e id idempotente.
- El kardex muestra el código del frasco.

**Móvil:**

- El selector de lote:
  - Ordena primero la custodia propia, en orden FEFO.
  - Preselecciona el lote que vence primero; si hay empate no elige.
  - Deshabilita los lotes vencidos para la fecha de aplicación.
  - Para un lote fuera de la custodia, avisa que quedará como incidencia y pide el motivo (obligatorio si el vacunador tiene esa vacuna en custodia).
- La copia de «Mi custodia» se guarda localmente al sincronizar los lotes. Es solo una ayuda de selección.
- «Mi custodia» muestra las dosis propias por conciliar.

**Verificación:**

| Condición pedida | Prueba (`ConsumptionPostgresIntegrationTest`, PostgreSQL embebido real con Flyway) |
|---|---|
| Concurrencia | `simultaneousDosesOnALastVialConsumeItOnceAndTheRestBecomeIncidents` (4 dosis, 1 frasco, 5 rondas); `simultaneousDosesWithEnoughBalanceAreAllConsumedWithoutLosingAny` (8 a la vez); `simultaneousDosesAndReturnsNeverTakeTheCustodyBelowZero` (5 rondas); decisiones simultáneas en `adminDecisionsAreIdempotentAndRejectReuseWithOtherData` |
| Idempotencia | `retryingTheSameDoseNeverConsumesTwice` (reintento tras purga y reintentos simultáneos); `adminDecisionsAreIdempotentAndRejectReuseWithOtherData`; reversión repetida en `cancellingADoseDoesNotReturnTheVialUntilTheAdminReversesIt` |
| Reversión transaccional | `aFailureAfterTheConsumptionRollsBackTheDoseAndTheConsumptionTogether`; `aFailingResolutionRollsBackTheDoseTheVialAndTheLedger` (trigger que falla); `aFailingAdminDecisionLeavesNoVialNorMovement` |
| Saldos y libros | Después de cada prueba: `custody_ledger_check.sql` (saldo = libro, ahora con consumo), `ledger_balance_check.sql` (depósito) y `consumption_check.sql` nueva (10 comprobaciones: una resolución por dosis desde la activación, ninguna antes salvo `EXPIRED_LOT`, aperturas y reversiones por frasco, `used_doses` = consumos, ningún frasco multidosis, coherencia con la dosis) |
| Reglas | Activación por instante y reprogramación; `EXPIRED_LOT` sin rechazo; multidosis sin frasco ni descuento; cada motivo de incidencia; límite de devolución tras consumir (H6); anulación y reversión; inmutabilidad |

- **Control:** sin el `FOR UPDATE` de la custodia en el consumo, las 3 pruebas de concurrencia de dosis fallan. Se probó y se restauró.
- Suite `postgres-local` completa: 554 pruebas sin fallas (7 condicionadas omitidas). Incluye las 17 nuevas y `ArchitectureTest`.
- Web: compilación, lint y 22 pruebas. Móvil: análisis sin avisos nuevos y 341 pruebas (5 nuevas de selección de lote y payload).
- Base de pruebas (Supabase): V47 aplicada el 2026-12-20. Las tres consultas de verificación devuelven cero filas. Todavía no hay activación ni resoluciones, así que `consumption_check.sql` aún no tiene datos que contrastar allí.

**Cierre (2026-12-20):**

- `DoseRegistrationPostgresIntegrationTest` (6 pruebas): registro real de la dosis por el controlador REST y por `/sync/push`, con JPA, auditoría e idempotencia reales sobre PostgreSQL embebido. Identidad, permisos y catálogo son dobles. Cubre consumo único con reenvíos, lote vencido, multidosis y reversión completa si falla la parte logística (y el reintento posterior funciona).
- `ConsumptionControllerTest` (5): permisos y contrato HTTP.
- *Corrección:* anular la **atención completa** no cambia el estado de sus dosis, por lo que su consumo no aparecía en la bandeja ni se podía revertir. Ahora se trata igual que anular la dosis (`CANCELLED_REVIEW`).
- Pantallas: `ReconciliationTab.test.tsx` (5) y `clinical_lot_picker_test.dart` (3). Son pruebas de render; falta la revisión visual con una sesión real.
- Suites completas al cierre: backend 565 pruebas sin fallas (7 condicionadas omitidas), web 27, móvil 344 (2 omitidas).

**Fuera de esta etapa:**

- Consumo multidosis y apertura o descarte manual de frascos.
- Liquidación y conteos con ajuste (etapa 4).
- Jornada en la atención (etapa 5).
- Cuota offline por dispositivo (etapa 6).
