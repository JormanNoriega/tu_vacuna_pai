# Diseño funcional: etapa 2 (custodia consolidada por vacunador y lote)

**Estado:** APROBADO (2026-12-20) e IMPLEMENTADO (V46). Ver §12 y §13. · **Base:** [auditoría integral](16-auditoria-integral-flujo.md) §3, §11 y §12; [doc 13](13-plan-inventario-entregas-consumo.md) §2–§3 (custodia individual y transición histórica); [doc 15](15-custodia-y-cierre-integrado.md) (flujo de custodia y cierre ya implementado, V39).

---

## 1. Problema

Hoy la custodia **no existe como saldo**: existe como historial de entregas. Para saber cuántos frascos del lote L tiene la vacunadora Ana hay que sumar, entrega por entrega, lo recibido menos las devoluciones y novedades. Consecuencias (doc 16):

- La web muestra «Con vacunadores» como cifra informativa, no como saldo.
- No hay sobre qué descontar el consumo de la etapa 3 (una dosis aplicada no sabe de qué saldo sale).
- El límite de devolución se calcula por entrega, no por lo que la persona realmente tiene (H6).
- Una entrega de varios lotes son varios registros sueltos sin un acta común.

## 2. Objetivo de la etapa

1. Un **saldo de custodia por vacunador × lote** con su propio libro de movimientos, en el mismo estilo que el depósito de la etapa 1: solo cambia con movimientos, con UUID idempotente, bloqueo y sin saldos negativos.
2. La recepción y las novedades de una entrega mueven ese saldo **en la misma transacción** que ya registran.
3. Una **transición histórica auditable**: las entregas anteriores no se convierten en saldo por suposición.
4. Un **acta de entrega** con varios lotes para un vacunador.

Fuera de esta etapa: el consumo en la atención (etapa 3), la liquidación (etapa 4), las jornadas con territorio (etapa 5), el offline del consumo (etapa 6), las custodias de equipo o punto de vacunación y los traspasos entre vacunadores.

## 3. Conceptos

| Concepto | Qué es | Qué no es |
|---|---|---|
| **Custodia** | Identidad *institución × vacunador × lote*. Una por combinación, creada al recibir por primera vez. | No es una entrega. Varias entregas alimentan la misma custodia. |
| **Saldo de custodia** | Frascos **cerrados** registrados bajo responsabilidad del vacunador: `held_vials`. | No es un conteo físico ni prueba de aptitud. Hasta la etapa 3 no descuenta dosis aplicadas. |
| **Libro de custodia** | Movimientos que explican el saldo, cada uno con su fuente (recepción, entrega histórica, devolución, novedad). | No reemplaza las tablas actuales de recepciones y novedades: las referencia. |
| **Acta de entrega** | Documento que agrupa los despachos de varios lotes a un vacunador en un mismo acto. | No cambia la unidad de seguimiento: cada lote sigue siendo una entrega (`inventory_assignments`) con su recepción, diferencias y finalización. |

La entrega sigue siendo un **documento de transferencia** (doc 13, §3): puede finalizar mientras el vacunador conserva frascos. La custodia es lo que queda en sus manos después.

## 4. Movimientos de custodia

| Movimiento | Cuándo ocurre | Efecto en `held_vials` | Fuente obligatoria |
|---|---|---|---|
| `RECEIPT_IN` | Recepción parcial, complementaria o completa de una entrega (endpoints actuales). | + frascos recibidos | La recepción (`inventory_receipts.id`); o la entrega si la recepción completa no tiene fila (endpoint anterior). |
| `RETURN_OUT` | El vacunador declara una devolución (`RETURN_PENDING`). | − frascos declarados | El evento de custodia. |
| `INCIDENT_OUT` | El vacunador reporta pérdida o cuarentena en campo (`INCIDENT_LOST`, `INCIDENT_QUARANTINED`). | − frascos reportados | El evento de custodia. |
| `HISTORICAL_OPENING` | Adopción de una entrega anterior a esta etapa (ver §5). | + residuo aprobado | La entrega histórica y la decisión de adopción. |
| `CUSTODY_ADJUSTMENT_IN/OUT` | Diferencia reconocida tras un conteo de custodia (V39) revisado por el admin. | ± diferencia | El conteo y la revisión. |
| *(etapa 3)* `CONSUMPTION` | Apertura o uso de un frasco por una atención. | − | La dosis aplicada. |

Reglas:

- **Nunca saldo negativo.** Si una devolución o novedad supera el saldo, se rechaza (hoy el límite se calcula por entrega; pasa a calcularse por custodia, lo que corrige la mitad de H6. La otra mitad, descontar lo aplicado, es de la etapa 3).
- Una devolución **sale de la custodia al declararla**, no al confirmarla: desde ese momento el frasco está «en camino al depósito» y lo sigue el evento `RETURN_PENDING`. La confirmación en depósito (`RETURN_AVAILABLE` o `RETURN_QUARANTINED`) no vuelve a tocar la custodia.
- Las tablas de V22, V33, V34 y V39 **no cambian**. Los movimientos de custodia las referencian.
- La conciliación y la revisión de custodia de V39 siguen funcionando. Su «diferencia aritmética» pasa a poder compararse con un saldo real.

## 5. Transición histórica

Las entregas recibidas antes de esta etapa no tienen movimientos de custodia. **No se hace un backfill automático.** Propuesta:

1. **Revisión por vacunador.** El admin abre «Adoptar custodia histórica» de un vacunador. El sistema muestra cada entrega histórica recibida con: recibido registrado, novedades registradas, residuo aritmético (recibido − novedades) y los motivos de revisión que ya calcula `HistoricalCustodyTransition` (doc 13, §Transición).
2. **Entregas limpias** (sin motivos de revisión): el admin puede adoptar el residuo tal cual o indicar una cantidad menor (p. ej., tras preguntar al vacunador). Si indica menos, debe explicar la diferencia; la diferencia **no** se registra como pérdida ni consumo, solo queda documentada como «no adoptada».
3. **Entregas con motivos de revisión** (sumas que no cuadran, fuentes mezcladas, estados desconocidos): no se adoptan hasta resolver la causa con las herramientas existentes (conciliación, resolución de diferencias). No se calcula una cifra para ellas.
4. Cada adopción genera un `HISTORICAL_OPENING` con: entrega, cantidad, residuo calculado al momento, actor, fecha y observación. Una entrega se adopta **una sola vez**; un reintento con el mismo UUID devuelve la adopción original.
5. Mientras un vacunador tenga entregas históricas sin adoptar, su custodia se muestra como **incompleta** (no se oculta lo pendiente).
6. Las entregas en tránsito al iniciar la etapa no necesitan adopción: su recepción futura genera `RECEIPT_IN` normalmente.

## 6. Acta de entrega con varios lotes

- El admin elige vacunador, jornada opcional, y varias líneas *lote × frascos* (FEFO sugerido: primero el que vence antes). Todo se registra en **una transacción**: o salen todos los lotes del depósito o ninguno.
- Cada línea crea su entrega (`inventory_assignments`) y su `DISPATCH`, con la misma lógica actual (lote vencido rechazado, sin sobregiro, sin despachar desde cuarentena). El acta agrupa y numera.
- El vacunador recibe **por línea**, como hoy (permite diferencias por lote). Opcionalmente, «recibir todo conforme» confirma todas las líneas sin diferencia en una operación.
- El acta es imprimible desde la web (firma de quien entrega y quien recibe). El PDF no es parte de esta etapa si complica el alcance; basta una vista de impresión.

## 7. Vistas

| Usuario | Vista | Contenido |
|---|---|---|
| Admin (web) | **Custodias** (nueva pestaña de Entregas o de Inventario) | Por vacunador: lotes, frascos en custodia, vencimiento, devoluciones en camino, entregas históricas sin adoptar. Kardex por custodia. |
| Admin (web) | **Depósito** | «Con vacunadores» pasa de cifra informativa a la suma de saldos de custodia (con la marca de incompleta si hay historia sin adoptar). |
| Admin (web) | **Nueva entrega** | Acta con varios lotes. |
| Vacunador (móvil) | **Mi custodia** | Lotes y frascos a su cargo, vencimientos, devoluciones en camino. Solo lectura más las acciones que ya tiene (recibir, devolver, reportar novedad). |

## 8. Cambios de datos previstos (sin SQL todavía)

- `inventory_custodies` (institución, vacunador, lote, `held_vials`, creada por / cuándo), única por la combinación.
- `inventory_custody_movements` (custodia, tipo, frascos, fuente: recepción / entrega / evento / adopción / conteo; actor, fecha, nota; UUID). Restricciones por tipo como en V44.
- `inventory_custody_adoptions` (entrega histórica, cantidad adoptada, residuo calculado, motivo de la diferencia, actor, fecha). Única por entrega.
- `inventory_delivery_acts` (cabecera) y `delivery_act_id` en `inventory_assignments`.
- Todo aditivo; las recepciones y eventos existentes no se reescriben.

## 9. Permisos

| Acción | Permiso |
|---|---|
| Ver custodias de todos, kardex, adopciones | `INVENTORY_READ` |
| Adoptar historia, ajustar tras conteo, crear acta | `INVENTORY_WRITE` |
| Ver su propia custodia | `ATTENTION_CREATE` y ser el custodio |
| Recibir, devolver, reportar | Como hoy (`ATTENTION_CREATE`, destinatario) |

El superadmin no participa (V43).

## 10. Criterios de aceptación

- Ningún saldo de custodia negativo, también con recepciones y devoluciones simultáneas (prueba en PostgreSQL real).
- Para toda custodia: `held_vials` = suma de su libro (consulta de verificación, como en la etapa 1).
- Para toda entrega con movimientos de custodia: recibido = suma de sus `RECEIPT_IN` (o su `HISTORICAL_OPENING` + lo no adoptado).
- Reintentos con el mismo UUID no duplican; con otros datos se rechazan.
- Ninguna entrega histórica se adopta dos veces ni se convierte en saldo sin una decisión registrada.
- Los flujos actuales de recepción, conciliación, finalización y revisión (V33–V39) siguen pasando sus pruebas.

## 11. Decisiones para aprobar

1. **Adopción histórica explícita por vacunador** (§5), sin backfill automático, aun para entregas limpias. *Alternativa:* adoptar automáticamente las limpias y dejar al admin solo las que tienen motivos de revisión. Recomiendo la explícita: es más lenta, pero nadie queda con saldo que no reconoció.
2. **La devolución descuenta la custodia al declararse** (§4), no al confirmarse en depósito. *Alternativa:* descontar al confirmar (el frasco seguiría «en custodia» mientras viaja). Recomiendo al declarar: el vacunador ya no lo tiene.
3. **Sin traspasos entre vacunadores** en esta etapa: para pasar frascos de Ana a Luis, Ana devuelve y se le entrega a Luis. Se pueden agregar después.
4. **Ajuste de custodia tras conteo** (`CUSTODY_ADJUSTMENT_*`): ¿se incluye en esta etapa, o el conteo de V39 sigue siendo solo evidencia hasta la liquidación (etapa 4)? Recomiendo dejarlo para la etapa 4, donde se diseña la liquidación completa.
5. **Móvil en esta etapa:** solo la vista de lectura «Mi custodia». Las acciones del vacunador ya existen. Recomiendo incluirla, porque el vacunador trabaja en el móvil.
6. **Acta imprimible:** vista de impresión en la web (sin PDF generado en el servidor).

## 12. Decisiones aprobadas y precisiones (2026-12-20)

Las seis decisiones de §11 se aprobaron tal como se recomendaron, con dos precisiones:

1. **Devoluciones en tránsito.** Al declararla, la devolución sale de inmediato de la custodia (`RETURN_OUT`) y queda pendiente de recepción (`RETURN_PENDING`). No vuelve al saldo del depósito hasta que el administrador la confirma (`RETURN_AVAILABLE`). Si termina en cuarentena (`RETURN_QUARANTINED`), queda fuera del disponible y entra al saldo de cuarentena solo al incorporarla (etapa 1). La confirmación no vuelve a tocar la custodia, así que ningún frasco cuenta a la vez como custodia y como existencia.
2. **Custodia histórica incompleta.** Una entrega no adoptada no se interpreta como saldo cero. La interfaz distingue entre «saldo conocido» y «custodia incompleta»: la web muestra «Incompleta · N sin adoptar», el depósito muestra «+ ?» y el móvil indica que el saldo está incompleto. La adopción es irreversible con operaciones ordinarias, porque un trigger rechaza UPDATE y DELETE. Su corrección es un movimiento trazable (`ADOPTION_CORRECTION_IN/OUT`) con motivo, y el neto queda entre 0 y el residuo registrado al adoptar.

El superadministrador no participa: los endpoints exigen `INVENTORY_*` o `ATTENTION_CREATE`, permisos que V43 le retiró.

## 13. Implementación (2026-12-20)

**Migración `V46__inventory_custody_ledger.sql`:**

- `inventory_assignments.custody_mode`:
  - `HISTORICAL` para toda entrega que ya tenía recepciones o novedades; `LEDGER` para el resto y para las nuevas.
  - Un trigger impide cambiarlo.
- `inventory_custodies` (institución × vacunador × lote, `held_vials ≥ 0`):
  - La migración creó las identidades para la historia, con saldo 0 y sin backfill.
- `inventory_custody_adoptions`:
  - Una por entrega e inmutable.
  - Guarda lo recibido y lo declarado al adoptar, y lo adoptado (≤ residuo).
  - Si se adopta menos que el residuo, la nota es obligatoria.
- `inventory_custody_movements`:
  - Inmutable, con claves compuestas que atan cada movimiento a su custodia y a su entrega (mismo vacunador y lote).
  - Fuente única por movimiento: `receipt_id` y `custody_event_id` son UNIQUE; hay una sola recepción completa del endpoint anterior por entrega y una sola apertura por adopción.
- `inventory_delivery_acts` y `inventory_assignments.delivery_act_id`: un lote por acta.
- RLS activado y acceso revocado a `anon` y `authenticated`.

**Backend:**

- `CustodyLedgerService`:
  - Registra la recepción, la recepción completa anterior y las novedades en la misma transacción que la operación de origen.
  - Orden de bloqueo: entrega → custodia.
  - Ofrece la adopción y su corrección, «Mi custodia», el kardex, las entregas pendientes de adopción y las adopciones.
- Las operaciones pasan por flujos transaccionales:
  - `InventoryReceiptWorkflow.receive` / `receiveComplete`: recepción + custodia + finalización automática de V39.
  - `CustodyEventWorkflow.report`: novedad + custodia.
  - Los controladores anteriores (`/assignments/{id}/receive`, `/receipts`, `/custody-events`) ya los usan.
- `DeliveryActService`: el acta despacha sus líneas en orden fijo de lote, todo o nada, y es idempotente por id.
- `CustodyController`:
  - `/inventory/custodies`, `/custodies/{id}/movements`, `/custodies/{id}/adoptions` y `/custodies/historical-pending?vaccinatorId=`.
  - POST `/custodies/adoptions` y `/custodies/adoptions/{id}/corrections`.
  - `/my-custody` y `/my-custody/{id}/movements`.
  - `/delivery-acts` (GET y POST) y `/delivery-acts/{id}`.
- Depósito: «Con vacunadores» (`inCustodyVials`) es ahora la suma de los saldos de custodia. Se agregan `returnsInTransitVials` y `unadoptedAssignments`.

**Web:**

- *Entregas y custodia*:
  - Pestaña «Custodia por vacunador»: saldo, devoluciones en camino, por recibir y estado conocido o incompleto, con su libro, la adopción por vacunador y la corrección de adopciones.
  - Pestaña «Actas de entrega»: varias líneas, lotes ordenados por vencimiento y vista de impresión en `/actas/{id}/imprimir` con firmas.
- La tabla de lotes marca la custodia incompleta.

**Móvil:** «Mi custodia por lote» (solo lectura y en línea): saldo por lote, devoluciones en camino, aviso de saldo incompleto y libro de cada custodia.

**Verificación:**

| Condición pedida | Prueba (PostgreSQL embebido real, migraciones Flyway) |
|---|---|
| 1. Dos o más recepciones simultáneas sobre la misma custodia | `simultaneousReceiptsOnTheSameCustodyAddUpWithoutLosingAny` (3 recepciones a la vez, 5 rondas) |
| 2. Devoluciones simultáneas que juntas superan el saldo | `simultaneousReturnsOnOneDeliveryCannotExceedWhatWasReceived` y `simultaneousReturnsOnDifferentDeliveriesCannotExceedTheCustodyBalance` (aquí decide el bloqueo de la custodia) |
| 3. Reintentos con el mismo UUID y rechazo con datos distintos | `retriesWithTheSameIdDoNotDuplicateAndReuseWithOtherDataIsRejected`, `adoptionCorrectionAndDeliveryActRetriesAreStable` |
| 4. Fallos parciales | `receiptAndCustodyMovementCommitOrRollBackTogether` (un trigger simula el fallo del libro: no queda recepción, ni estado, ni finalización, ni novedad), `deliveryActIsAllOrNothing` |
| 5. Adopción duplicada y concurrente | `anAssignmentIsAdoptedOnlyOnceEvenUnderConcurrency` (3 a la vez), `adoptionsAndLedgerCannotBeEditedOrDeleted`, `historyWithInconsistentRecordsIsNotAdoptable` |
| 6. Saldo = libro | `custody_ledger_check.sql`, tras cada prueba |
| 7. Libro = entregas, recepciones y novedades de origen | `custody_ledger_check.sql`, tras cada prueba (13 comprobaciones) |

- Total: 17 pruebas de custodia y 6 de controlador (`CustodyControllerTest`).
- **Control de las pruebas:** sin el `FOR UPDATE` de la custodia, las pruebas 1 y 2 fallan. Se probó y se restauró.
- Suite normal: 494 sin fallas (7 condicionadas omitidas). `postgres-local`: 536 sin fallas.
- Web: compilación, lint y 22 pruebas. Móvil: 336 pruebas (4 nuevas de «Mi custodia»).
- Base de pruebas (Supabase):
  - V46 aplicada.
  - Verificación del depósito y de la custodia: 0 problemas.
  - 3 entregas quedaron `HISTORICAL`, pendientes de adopción.
  - `InventoryPostgresConcurrencyTest` pasa y no deja residuos.
- Las pruebas de custodia no se ejecutan contra Supabase porque el libro es inmutable y no se podría limpiar lo que dejan.

**Fuera de esta etapa:** consumo de dosis, frascos abiertos, ajustes de custodia por conteo y liquidación (etapas 3 y 4), traspasos entre vacunadores y acciones nuevas en el móvil.

