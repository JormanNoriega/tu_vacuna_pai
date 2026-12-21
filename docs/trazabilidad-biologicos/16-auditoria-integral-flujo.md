# Auditoría integral: aprovisionamiento, inventario, custodia, consumo y jornadas

**Fecha:** 2026-12-20 · **Rama:** `mapa` · **Alcance:** lectura de código, migraciones, documentación y ejecución de pruebas. No se modificó código ni migraciones. No se recorrió la aplicación con sesiones reales ni se consultaron datos de Supabase.

## Convenciones de evidencia

| Marca | Significado |
|---|---|
| **IMPL** | El código existe y el recorrido se leyó de punta a punta (controlador → servicio → SQL). |
| **PROB-H2** | Cubierto por pruebas que pasaron el 2026-12-20 en H2 (`mvnw test`, 486 pruebas de inventario, catálogo y sincronización; 0 fallos). |
| **PROB-PG** | Cubierto por `PostgresOfflineIntegrationTest` (PostgreSQL embebido, perfil `postgres-local`): 12 pruebas, 11 OK y 1 fallo por desactualización (espera 41 migraciones y hay 42). |
| **NO-EJEC** | Hay prueba, pero está condicionada a variables de entorno y no se ejecutó (`@EnabledIfEnvironmentVariable`): `InventoryPostgresConcurrencyTest`, `InventoryPostgresMigrationTest`, `DisposablePostgresInventoryTest`, `InstallationKeyPostgresRaceTest`, `InventoryMobileE2eTest`, `InventorySupabaseMobileE2eTest`, `InventoryReadViewsLocalE2eTest`. |
| **DOC** | Solo está descrito en documentación; no existe en el código operativo. |

> Conclusión transversal: la concurrencia de inventario (bloqueos `FOR UPDATE`, reintentos) **solo está probada en H2**. Las pruebas de concurrencia en PostgreSQL existen, pero no se ejecutan por defecto. El último log previo (`services/api/ses_…-postgres-tests.log`, 2026-12-07) muestra 8 pruebas con 1 error por `uq_inventory_lot_identity`.

---

## 1. Superadministrador y "snapshot"

### Cómo funciona realmente

| Hecho | Evidencia | Estado |
|---|---|---|
| El superadmin **no carga stock**. Crear una institución solo siembra el **catálogo clínico** (vacunas y opciones de dosis). | `InstitutionService.java:62` → `InstitutionVaccineService.seed()` | IMPL, PROB-H2 (`InstitutionVaccineServiceCloneTest`) |
| El sembrado es *copy-once*: inserta `institution_vaccines` habilitadas y copia `vaccine_option_templates` → `institution_vaccine_options`. | `InstitutionVaccineService.doClone()` | IMPL, PROB-H2 |
| Re-clonar no toca vacunas con relación existente (habilitadas o no) ni opciones locales. | `insertEnabledIfAbsent`; comentario de `clone()` | IMPL, PROB-H2 |
| El stock inicial lo registra el **admin institucional** con entradas explícitas, nunca desde el catálogo ni desde lotes clínicos. | `V20__inventory_foundation.sql:1-2`; `InventoryService.recordEntry/createLotWithEntry` | IMPL |
| Hay un **segundo "snapshot"**: el móvil descarga y guarda localmente la lista de lotes de la institución para elegir lote sin conexión. | `ClinicalLotService.list()` ("Snapshot institucional…"); `clinical_lot_repository.dart:35-94` | IMPL |

### Actualización del catálogo global

- **Vacuna nueva:** no se habilita sola en instituciones existentes; aparece en `GET /vaccines/available` y el admin la habilita (`InstitutionVaccineService.available/enable`).
- **Cambio o alta de plantillas de dosis:** no se propagan, porque las copias locales son independientes. Existen `suggested-options` e `import-suggested-options` para traerlas a mano.
- **Vacuna desactivada globalmente:** el catálogo efectivo la filtra (`EffectiveCatalogService.java:80`), pero sus lotes y stock siguen existiendo.

### Aislamiento

- El alcance se resuelve con `DataScope.resolveInstitutionId`. Un actor restringido solo opera en su institución. El superadmin (`INSTITUTION_WRITE`) tiene alcance global y **todos los permisos**, incluidos `INVENTORY_WRITE` y `ATTENTION_CREATE` (`V1__create_identity.sql:135-144`): puede escribir inventario de cualquier institución.
- Las tablas de inventario usan claves compuestas `(institution_id, …)`, que impiden en la base cruzar lote, entrega, evento o jornada entre instituciones (`V20`, `V21`, `V22`, `V33`–`V39`).
- No se encontró riesgo de que el snapshot sobrescriba datos operativos: el sembrado solo inserta si no existe nada.

**Respuesta a la pregunta de origen:** el stock **no** proviene del superadmin. Si se quiere que una entidad central (la secretaría o el superadmin) distribuya existencias a las instituciones, hay que construir un módulo nuevo de **traslado entre instituciones**; hoy no existe.

---

## 2. Inventario institucional

| Función | Evidencia | Estado |
|---|---|---|
| Lote = vacuna + fabricante + número + vencimiento + `doses_per_vial`. Unicidad por (institución, vacuna, fabricante, número). | `V20:3-17` | IMPL |
| Presentación: **no existe como entidad**; se representa con `doses_per_vial` del lote. | `V20` | Falta |
| Crear lote, crear lote con entrada atómica y entrada adicional, todo idempotente por UUID. | `InventoryService.createLot/createLotWithEntry/recordEntry`; `V36` | IMPL, PROB-H2 |
| Libro de movimientos: `ENTRY`, `DISPATCH`, `RETURN`, `DEPOT_CORRECTION`. | `V35:19-24` | IMPL |
| Saldo: `inventory_lots.available_vials`, columna calculada por el servicio sin verificación contra el libro. | `InventoryService`, `CustodyEventService.confirmReturn` | IMPL |
| Depósitos o ubicaciones: **uno implícito por institución**. | — | Falta |
| Bajas en depósito (vencimiento, rotura, pérdida), conteo físico y ajuste de depósito. | No hay tipo de movimiento | **Falta** |
| Documento de ingreso (remisión con varios lotes, origen, soporte). | — | Falta |
| Carga masiva. | `12-flujo-operativo-inventario.md` | DOC |

---

## 3. Entregas y custodia

| Función | Evidencia | Estado |
|---|---|---|
| Despacho: bloquea el lote, rechaza si está vencido (hora de Bogotá), descuenta y crea la entrega `IN_TRANSIT` y el movimiento `DISPATCH`. | `InventoryService.dispatch` | IMPL, PROB-H2 |
| Despacho dentro de una jornada: exige jornada activa y agrega al vacunador como participante. | `CampaignService.lockActive/addParticipantIfAbsent` | IMPL |
| Recepción completa (endpoint anterior) y recepción parcial o complementaria. | `receive`, `receivePartial`; `V33` | IMPL, PROB-H2 |
| Diferencia de traslado: `LOST` o `DISPATCH_CORRECTION`, y luego `CLOSED_WITH_DIFFERENCE`. | `resolveDifference`; `V34` | IMPL, PROB-H2 |
| Regularización al depósito tras verificación física. | `regularizeDepot`; `V35` | IMPL, PROB-H2 |
| El vacunador declara devolución, pérdida o cuarentena; el admin confirma la devolución como disponible o en cuarentena. | `CustodyEventService.report/confirmReturn`; `V22` | IMPL, PROB-H2 |
| Finalización de transferencia, conteo de custodia (cerrados, abiertos, agotados, descartados y dosis descartadas), vínculo clínico manual y revisión administrativa. | `CustodyWorkflowService`; `V39` | IMPL, PROB-H2 (`CustodyWorkflowServiceTest`) |
| Conciliación y revisión histórica por entrega (solo lectura). | `reviewConciliation`, `reviewHistoricalCustody` | IMPL |
| Custodia consolidada por vacunador y lote (no por entrega). | Prototipos en `src/test` (`Candidate*`) | **DOC / solo pruebas** |
| Reservas por instalación (cuota offline experimental). | `V23`–`V32`, `InstallationReservationService` | IMPL, sin cliente que las use |

**Hallazgo estructural:** la custodia, los conteos y la liquidación funcionan **por entrega**. Un vacunador con 5 entregas del mismo lote tiene 5 conteos separados, y no existe una vista "mi saldo por lote".

---

## 4. Consumo en las atenciones

| Hecho | Evidencia |
|---|---|
| La dosis guarda `lot_id` (UUID **sin FK**) y `lot_number` como texto. | `V9__create_attentions.sql:52-59` |
| `ClinicalLotService.resolve` acepta **cualquier lote de la institución** de la misma vacuna y número, no solo los que están en custodia del vacunador. | `ClinicalLotService.java:63-78` |
| Si el lote no existe, se declara un **lote provisional** (`V40`) y la dosis guarda `coalesce(resolved_lot_id, id)`. Por eso `lot_id` puede apuntar a `inventory_lots` **o** a `clinical_provisional_lots`. | `ClinicalLotService.java:110-112` |
| Aplicar una dosis **no descuenta** existencias ni custodia. El vínculo con la entrega es manual (`inventory_clinical_links`). | `V39:35-47`; `CustodyWorkflowService` |
| La sincronización offline admite `CREATE_PATIENT`, `CREATE_ATTENTION`, `UPDATE_ATTENTION` y `REGISTER_APPLIED_DOSE`, con idempotencia por `processed_operations` y una cadena de filtros. No hay comandos de inventario. | `synchronization/service/chain/*`, `command/*` |
| El móvil consulta `my-uncommitted-received-lots` solo para saber **si** hay lotes recibidos (devuelve un booleano); no restringe la selección. | `inventory_controller.dart:19-25` |

PROB-PG: los flujos de lote provisional (declaración primero o inventario primero, reintentos concurrentes, resolución manual con permisos y rollback) pasan en PostgreSQL embebido.

### Qué falta para el consumo automático, idempotente y offline

1. **Entidad de frasco abierto** (UUID, lote, custodio, apertura, dosis nominales, estado), con la dosis referenciándolo.
2. **Saldo de custodia por vacunador y lote** (hoy solo existe por entrega).
3. **Regla de selección automática**: primero el frasco abierto compatible y, si no hay, el lote de la custodia con vencimiento más próximo (FEFO). Requiere un catálogo de reglas por presentación.
4. **Comando de sincronización** para el consumo (por ejemplo `OPEN_VIAL` o `CONSUME_DOSE`), o que el consumo se derive en el servidor dentro de `REGISTER_APPLIED_DOSE`, con el UUID de la dosis como clave de idempotencia.
5. **Política de conflicto offline**: el saldo local es una cuota exclusiva del dispositivo; si se agota, la dosis se registra igual y queda con una incidencia logística, nunca un saldo negativo silencioso.
6. Una FK real (o una columna separada) para `lot_id` frente a lote provisional.

---

## 5. Jornadas

| Función | Evidencia | Estado |
|---|---|---|
| Crear (nombre, **lugar en texto libre**, fechas), listar y finalizar. | `CampaignService`; `V21` | IMPL, PROB-H2 |
| Participantes: agregar (validando vacunador activo de la institución). | `addParticipant`, `requireVaccinator` | IMPL |
| Retirar participante. | — | Falta |
| Entregas vinculadas (`inventory_assignments.campaign_id`). | `V21:31-34` | IMPL |
| Finalizar no valida entregas abiertas, devoluciones ni conteos. | `CampaignService.finish` | IMPL (por diseño, doc 14) |
| Vínculo atención → jornada. | — | **Falta** |
| Progreso (aplicado frente a entregado). | — | Falta |

**Estructuras reutilizables para territorio:** `geo_departments` y `geo_municipalities` (DANE, `V10`, `GeoCatalogController`); `attentions.latitude/longitude` (`V19`); el visor geográfico con celdas (`geography/*`); la dirección del paciente con municipio y área (`PatientResponse.AddressDto`). **No existe un catálogo de veredas ni geometrías** (polígonos de municipios o zonas).

---

## 6. Web frente a móvil

Uso de endpoints de inventario por cliente (búsqueda en `apps/mobile/lib` y `apps/admin_web/src/features`):

| Operación | Móvil | Web | Nota |
|---|:-:|:-:|---|
| Crear lote o entrada | ✅ | ✅ | |
| Despachar entrega | ✅ | ✅ | |
| Recibir (parcial o completa) | ✅ | — | Solo el vacunador, en móvil |
| Declarar devolución o novedad | ✅ | — | Vacunador |
| Confirmar devolución | ✅ | ✅ | |
| Resolver diferencia y regularizar | ✅ | ✅ | |
| Finalizar transferencia y revisión de custodia | ✅ | ✅ | |
| Conteo de custodia | ✅ | — | Vacunador |
| Vínculo clínico | ✅ (propio) | ✅ (admin) | |
| Jornadas (crear, equipo, finalizar) | ✅ | ✅ | |
| Revisión histórica de custodia | ✅ | — | **Falta en web** |
| Resolver lote clínico provisional | — | ✅ | **Falta en móvil** |
| Reservas y claves de instalación | — | — | Endpoints activos **sin cliente** |

Todas las operaciones de inventario del móvil requieren conexión (doc 14).

---

## 7. Matriz de responsabilidades actual

| Acción | SUPER_ADMIN | ADMIN_INSTITUTION | VACCINATOR | Permiso exigido |
|---|:-:|:-:|:-:|---|
| Crear institución y sembrar catálogo | ✅ | — | — | `INSTITUTION_WRITE` |
| Habilitar vacunas y opciones locales | ✅ | ✅ | — | `CATALOG_CONFIG_WRITE` |
| Lotes, entradas, despachos, jornadas | ✅* | ✅ | — | `INVENTORY_WRITE` |
| Recibir, declarar novedades, contar custodia | ✅* | — | ✅ | `ATTENTION_CREATE` + ser destinatario |
| Confirmar devoluciones, resolver, revisar | ✅* | ✅ | — | `INVENTORY_WRITE` |
| Registrar dosis con lote | ✅* | — | ✅ | `ATTENTION_CREATE` |

\* Por tener todos los permisos con alcance global (`V1:135-144`). No hay evidencia de que sea intencional para inventario.

---

## 8. Hallazgos de integridad y aislamiento

| # | Sev. | Hallazgo | Evidencia | Impacto |
|---|---|---|---|---|
| H1 | **Alta** | Los indicadores `reservations-enabled`, `installation-keys-enabled` y `custody-workflow-enabled` valen `true` en la configuración base, mientras que los docs 09 y 15 dicen que están "desactivados por defecto". | `application.yml:62-65` frente a `09-…md`, `15-…md` | Endpoints experimentales sin cliente ni procedimiento de liberación quedan expuestos en cualquier despliegue con la configuración base. Una reserva **reduce lo que se puede devolver** (`CustodyEventService.report`). |
| H2 | **Alta** | El vencimiento de la dosis se valida con la fecha **UTC**, mientras que el despacho usa la hora de Bogotá. | `ClinicalLotService.java:120` frente a `InventoryService.java:29` | Una dosis aplicada el último día de vigencia después de las 19:00 (hora de Colombia) se rechaza como vencida. |
| H3 | Media | `applied_doses.lot_id` es polimórfico (lote real o declaración provisional) y no tiene FK. Tras una resolución posterior, la dosis conserva el id provisional. | `V9:52-58`; `ClinicalLotService.java:110-112` | Las consultas de consumo deben resolver dos tablas; hay riesgo de conteos erróneos. |
| H4 | Media | Crear un lote no verifica que la vacuna esté activa ni habilitada en la institución. | `InventoryService.validateOrInsertLot` | Puede haber stock de una vacuna que la institución no puede aplicar. |
| H5 | Media | Las dosis se pueden registrar con **cualquier** lote de la institución, no solo de la custodia del vacunador. | `ClinicalLotService.resolve` | Rompe la trazabilidad de entrega → aplicación. |
| H6 | Media | El límite de devolución ignora las dosis aplicadas: se puede devolver todo lo recibido aunque se haya aplicado parte. | `CustodyEventService.report` | Riesgo de stock inflado al confirmar como `AVAILABLE`. |
| H7 | Media | La cuarentena es un estado final: no hay liberación ni destrucción. | `V22` (CHECK de estados) | Los frascos en cuarentena quedan sin destino trazable. |
| H8 | Media | El depósito no tiene bajas ni ajustes por conteo físico. | `V35` (tipos de movimiento) | Los vencidos y las roturas en depósito no se pueden registrar. |
| H9 | Baja | `available_vials` no se verifica contra el libro de movimientos. | `V20` | Una divergencia no se detectaría. Conviene una consulta de verificación. |
| H10 | Baja | El superadmin hereda permisos operativos de inventario y clínica en todas las instituciones. | `V1:135-144`; `DataScope` | Riesgo de operar en una institución ajena por error. |
| H11 | Baja | Prueba desactualizada: `allMigrationsApplyAndValidateWithoutPendingChanges` espera 41 migraciones y hay 42. | `PostgresOfflineIntegrationTest.java:122` | La suite de PostgreSQL embebido queda en rojo. |

### Estado tras la etapa 0 (2026-12-20)

| # | Resultado |
|---|---|
| H1 | Corregido: `reservations-enabled` e `installation-keys-enabled` valen `false` en `application.yml`; `InventoryApiFeatureFlagsTest` lo verifica. Doc 15 actualizado. |
| H2 | Corregido: `ClinicalLotService` usa `America/Bogota`; `ClinicalLotServiceExpiryTest`. |
| H9 | Consulta en `src/test/resources/inventory/ledger_balance_check.sql`. Ejecutada contra la base de pruebas: 0 divergencias (3 lotes, 10 movimientos). |
| H10 | Corregido: `V43__restrict_super_admin_to_global_administration.sql`. Verificado en PostgreSQL embebido y en la base de pruebas. |
| H11 | Corregido: la prueba compara con la última migración. Suite `postgres-local`: 13/13. |
| H12 (nuevo) | `InventoryPostgresConcurrencyTest` no borraba `inventory_lot_creation_operations` (V36). Todos sus escenarios pasaron en PostgreSQL real, pero la limpieza falló y **dejó sus datos de prueba** en la base (lote y jornada «PRUEBA AUTOMATICA», 5 instalaciones). Limpieza corregida y datos residuales borrados (con autorización). Reejecutada contra la base de pruebas: pasa y no deja residuos. |
| Aviso | Con el servidor local en marcha (spring-boot-devtools), crear una migración la aplica de inmediato a la base de `.env.local` al reiniciarse solo. Así se aplicó V43. |

Pruebas contra la base de pruebas: `InventoryPostgresConcurrencyTest` (primera ejecución: escenarios OK, error en la limpieza; segunda: OK), `InstallationKeyPostgresRaceTest` OK, `InventoryPostgresMigrationTest` OK. Sin ejecutar: `DisposablePostgresInventoryTest` (requiere una base desechable) y las E2E del móvil.


### Estado tras la etapa 1 (2026-12-20)

Diseño e implementación en el [doc 17](17-diseno-etapas-0-1.md#implementación-de-la-etapa-1-2026-12-20).

| # | Resultado |
|---|---|
| H4 | Corregido en todas las vías de ingreso: el ingreso documentado y los endpoints que usa el móvil (`/lots`, `/lots-with-entry`, `/entries`) solo admiten vacunas activas y habilitadas en la institución. |
| H7 | Corregido: el lote tiene saldo en cuarentena (`quarantined_vials`) con entrada, liberación con soporte y baja. Las devoluciones `RETURN_QUARANTINED` se incorporan de forma explícita, una sola vez. |
| H8 | Corregido: bajas (`WRITE_OFF`), conteo físico y ajustes (`ADJUSTMENT_IN/OUT`). |

### Estado tras la etapa 2 (2026-12-20)

Diseño e implementación en el [doc 18](18-diseno-etapa-2-custodia.md#13-implementación-2026-12-20).

| # | Resultado |
|---|---|
| H6 | Parcial: el límite de devolución y novedades se aplica también al saldo de la custodia (libro por vacunador y lote), que nunca queda negativo, aun con operaciones simultáneas. Falta descontar las dosis aplicadas, que corresponde a la etapa 3 (consumo). |
| — | «Con vacunadores» del depósito dejó de ser una cifra informativa calculada por entrega: es la suma de los saldos de custodia, y una entrega anterior sin adoptar marca la custodia como incompleta. |

### Estado tras la etapa 3 (2026-12-20)

Diseño e implementación en el [doc 19](19-diseno-etapa-3-consumo.md#13-implementación-2026-12-20).

| # | Resultado |
|---|---|
| H3 | Corregido: `applied_doses.inventory_lot_id` y `provisional_lot_id` con FK; `lot_id` se conserva. |
| H5 | Corregido sin rechazar dosis: un lote fuera de la custodia genera la incidencia `NOT_IN_CUSTODY` (con el motivo del vacunador) y el móvil prioriza la custodia propia. |
| H6 | Corregido: el consumo descuenta la custodia, así que una devolución ya no puede superar lo que queda tras aplicar. |
| — | Lote vencido: el móvil impide elegirlo; si llega una dosis aplicada con lote vencido, se conserva con la incidencia crítica `EXPIRED_LOT`. |

### Estado tras la etapa 4 (2026-12-20)

Diseño e implementación en el [doc 20](20-diseno-etapa-4-liquidacion.md#15-implementación-2026-12-20).

| # | Resultado |
|---|---|
| — | Liquidación por vacunador: conteo físico con corte exacto, diferencias con motivo, ajustes en el libro y acta. Los multidosis quedan como evidencia, sin diferencia, hasta definir sus reglas. |
| — | La cuarentena en campo ya tiene destino: el depósito la recibe físicamente. |

### Estado tras la etapa 5 (2026-12-21)

La atención puede indicar su jornada y su lugar, también sin conexión, y nunca se rechaza por ellos. La jornada tiene lugares con municipio oficial, progreso, avisos y estado de cuentas. El mapa muestra los lugares, no las atenciones. Detalle en el [doc 21](21-diseno-etapa-5-jornadas-territorio.md) §16.

---

## 9. Riesgos de sincronización offline

1. No existe cuota offline operativa: las reservas (`V23`) no tienen cliente, liberación ni recuperación (doc 09).
2. El snapshot de lotes del móvil incluye todos los lotes de la institución; sin conexión, el vacunador puede elegir un lote que no tiene.
3. Las dosis sincronizadas tarde no generan consumo. Cuando lo hagan, el consumo deberá ser idempotente por UUID de dosis y tolerar el orden de llegada (dosis antes que la recepción de la entrega).
4. No hay estrategia para frascos multidosis compartidos entre dispositivos. La decisión de diseño (un frasco, un dispositivo) está en el doc 13 y no está implementada.

---

## 10. Diagramas

### Flujo actual

```mermaid
flowchart LR
  SA[Superadmin] -->|crea institución + siembra catálogo| CAT[(Catálogo institucional)]
  ADM[Admin institucional] -->|lote + ENTRY| DEP[(Lote: available_vials)]
  ADM -->|DISPATCH| TR[Entrega IN_TRANSIT]
  DEP -.descuenta.-> TR
  TR -->|recepción parcial o completa| CU[Custodia por entrega]
  CU -->|devolución| RP[RETURN_PENDING]
  RP -->|admin: AVAILABLE| DEP
  RP -->|admin: QUARANTINE| Q[Cuarentena: estado final]
  CU -->|pérdida / cuarentena| INC[Incidencia]
  CU -->|conteo declarativo| CNT[Conteo V39]
  VAC[Vacunador] -->|dosis con lot_id de cualquier lote| DOSE[(applied_doses)]
  DOSE -.vínculo manual.-> CU
  JOR[Jornada] -.campaign_id.-> TR
```

### Entidades

```mermaid
erDiagram
  institutions ||--o{ institution_vaccines : habilita
  vaccines ||--o{ institution_vaccines : ""
  institutions ||--o{ inventory_lots : tiene
  vaccines ||--o{ inventory_lots : ""
  inventory_lots ||--o{ inventory_movements : libro
  inventory_lots ||--o{ inventory_assignments : entrega
  inventory_campaigns ||--o{ inventory_assignments : "campaign_id (opc.)"
  inventory_campaigns ||--o{ inventory_campaign_participants : equipo
  inventory_assignments ||--o{ inventory_receipts : recepciones
  inventory_assignments ||--o{ inventory_custody_events : novedades
  inventory_assignments ||--o{ inventory_difference_resolutions : diferencias
  inventory_difference_resolutions ||--o{ inventory_depot_regularizations : regulariza
  inventory_assignments ||--o| inventory_transfer_finalizations : finaliza
  inventory_assignments ||--o{ inventory_custody_counts : conteos
  inventory_custody_counts ||--o{ inventory_custody_reviews : revisa
  inventory_assignments ||--o{ inventory_clinical_links : vincula
  applied_doses ||--o| inventory_clinical_links : ""
  applied_doses }o..o| inventory_lots : "lot_id sin FK"
  applied_doses }o..o| clinical_provisional_lots : "lot_id sin FK"
  attentions ||--o{ applied_doses : ""
```

---

## 11. Arquitectura funcional objetivo

```mermaid
flowchart LR
  ING[Ingreso institucional<br/>documento con varios lotes] --> DEP[(Depósito<br/>libro + saldo)]
  DEP -->|baja / ajuste / cuarentena con destino| DEP
  JOR[Jornada<br/>territorio + zonas] --> ENT
  DEP --> ENT[Acta de entrega<br/>varios lotes] --> CUS[(Custodia<br/>vacunador × lote)]
  CUS --> FA[Frasco abierto]
  ATN[Atención<br/>+ jornada + coordenadas] -->|consumo automático<br/>idempotente| FA
  CUS --> LIQ[Liquidación<br/>frascos ≠ dosis]
  FA --> LIQ
  LIQ -->|devolución confirmada| DEP
  LIQ --> CIE[Cierre de jornada / período]
```

Los principios de la revisión del usuario se incorporan así:

- **La atención no pide el lote si no hace falta.** Se usa primero el frasco abierto compatible del vacunador; si no hay, el lote de su custodia según una regla configurable (FEFO por defecto). Si hay varios candidatos sin regla aplicable, se pide elegir. Las correcciones se hacen con un motivo y quedan auditadas.
- **Las unidades van separadas en la liquidación**: frascos recibidos, cerrados devueltos, abiertos, agotados y descartados; dosis aplicadas y descartadas; diferencias pendientes. Una dosis aplicada nunca cuenta como un frasco consumido.
- **El diseño es offline desde el inicio**: la custodia es la cuota del dispositivo, el consumo es idempotente por UUID de dosis, y si no hay saldo se genera una incidencia logística en vez de un saldo negativo.
- **El modelo de consumo contempla multidosis** (frasco abierto, dosis por frasco, estado del frasco) aunque la primera versión solo active monodosis.

---

## 12. Plan por etapas y dependencias

| Etapa | Contenido | Depende de |
|---|---|---|
| **0. Saneamiento** | Corregir H1 (indicadores en `false`, o documentar la decisión), H2 (zona horaria), H11 (prueba). Ejecutar las pruebas PostgreSQL condicionadas contra la base de pruebas. Decidir H10. | — |
| **1. Depósito completo** | Bajas y ajustes por conteo físico, destino de la cuarentena (H7, H8), validar la vacuna habilitada al crear el lote (H4), documento de ingreso con varios lotes, alertas de vencimiento. Si aplica, traslado entre instituciones. | 0 |
| **2. Custodia consolidada** | Promover el modelo `IndividualCustody` (vacunador × lote) desde los prototipos, con una transición histórica auditable (doc 13, §Transición). Acta de entrega con varios lotes. | 0 |
| **3. Consumo** | Entidad de frasco abierto, regla de selección, consumo en `REGISTER_APPLIED_DOSE` idempotente, restricción del lote a la custodia (H5), límite de devolución con consumo (H6), FK o columna separada para lote provisional (H3). Solo monodosis activa; el modelo ya contempla multidosis. | 2 |
| **4. Liquidación** | Pantalla por vacunador y jornada o período con las unidades separadas, revisión y cierre, acta imprimible. Reutiliza conteos y eventos de `V22` y `V39`. | 3 |
| **5. Jornadas con territorio** | `campaign_id` en la atención (puede adelantarse a la etapa 1: solo captura el dato), territorio y zonas por vacunador en el mapa, progreso, cierre de la jornada = liquidación de sus participantes. | 1 (captura), 4 (cierre) |
| **6. Offline del consumo** | Cuota por dispositivo (reutilizando o reemplazando las reservas de `V23`), multidosis, conflictos. | 3 |

## 13. Decisiones provisionales (adoptadas el 2026-12-20)

| # | Tema | Decisión |
|---|---|---|
| 1 | Distribución entre instituciones | **No por ahora.** El ingreso registra la procedencia (Secretaría de Salud, Ministerio, compra, traslado, otro) sin construir módulos de aprovisionamiento separados. |
| 2 | Depósitos | **Uno por institución**, como soporta el modelo actual. |
| 3 | Liquidación | **Por jornada y por período.** No obliga a liquidar a diario: distingue jornadas extraordinarias, vacunación intramural continua y vacunadores que conservan existencias en custodia. |
| 4 | Multidosis | **Reglas por biológico y presentación.** No hay regla general. |
| 5 | Territorio | **Catálogo geográfico (municipio y vereda) primero; polígonos después**, cuando haya geometrías confiables. |
| 6 | Superadmin | **Solo administra instituciones, sus administradores y el catálogo global.** Cada admin institucional gestiona su propia institución. El superadmin no opera inventario, pacientes ni atenciones (ver H10). |

Siguen vigentes: no construir jornadas con mapa antes de cerrar las etapas 0 y 1, y no escribir código de inventario sin aprobar el diseño funcional. Diseño de las etapas 0 y 1: [17-diseno-etapas-0-1.md](17-diseno-etapas-0-1.md).
