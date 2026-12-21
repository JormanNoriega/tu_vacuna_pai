# Diseño funcional: etapa 4 (liquidación de la custodia)

**Estado:** APROBADO e IMPLEMENTADO (2026-12-20), con las nueve decisiones tal como se recomendaron (§15). · **Base:** [auditoría integral](16-auditoria-integral-flujo.md) §11–§13; [doc 18](18-diseno-etapa-2-custodia.md) (custodia, V46); [doc 19](19-diseno-etapa-3-consumo.md) (consumo, V47); [doc 15](15-custodia-y-cierre-integrado.md) (conteos por entrega, V39).

---

## 1. Problema

El libro de custodia dice cuántos frascos cerrados **debería** tener cada vacunador. Nada lo compara con lo que **tiene**:

- No hay conteo por vacunador y lote. El de V39 es **por entrega**: quien recibió 5 entregas del mismo lote tendría que contar 5 veces frascos que físicamente están juntos.
- Una diferencia no se puede reconocer: el libro de custodia no tiene ajustes (aplazados a esta etapa en el doc 18, §11).
- No existe un corte con responsable, fecha y acta que diga «hasta aquí las cuentas están revisadas».

## 2. Objetivo de la etapa

1. **Conteo físico por vacunador y lote**, comparado con el libro en un corte exacto.
2. **Diferencias explicadas y ajustadas** con motivo, actor y movimiento trazable.
3. **Cierre inmutable** con acta imprimible, que muestra frascos y dosis por separado.
4. Permitir que el vacunador **conserve existencias**: liquidar no obliga a devolver.

Fuera de esta etapa: vínculo atención → jornada y progreso de la jornada (etapa 5), cuota offline (etapa 6), reglas multidosis y traspasos entre vacunadores.

## 3. Conceptos

| Concepto | Qué es | Qué no es |
|---|---|---|
| **Liquidación** | Revisión de **toda** la custodia de un vacunador hasta un corte. | No es una devolución ni un cierre sanitario. |
| **Corte** | El instante en que el servidor recibe el conteo. Fija el saldo esperado de cada lote. | No es una fecha elegida a mano ni hacia atrás. |
| **Período** | Lo ocurrido desde el corte anterior cerrado hasta este. Encadenado, sin huecos ni solapes. | No es un rango libre. Un informe entre dos fechas es una consulta, no una liquidación. |
| **Diferencia** | Conteo menos esperado, en frascos cerrados. | No es una pérdida hasta que alguien la explica. |
| **Ajuste** | Movimiento de custodia que lleva el libro a lo contado, con motivo. | No toca el depósito. |

## 4. Flujo

```mermaid
flowchart LR
  P[Preparar<br/>devolver, reportar, sincronizar] --> C[Conteo<br/>fija el corte]
  C --> R[Revisión del admin<br/>incidencias y diferencias]
  R -->|cuadra o todo explicado| X[Cerrada<br/>ajustes + acta]
  R -->|conteo equivocado| N[Anulada con motivo]
  N --> C
  X -->|saldo final = saldo inicial| S[Siguiente período]
```

1. **Preparar.** El vacunador recibe lo que tenga en camino, declara las devoluciones y novedades que falten, y sincroniza.
2. **Contar.** Cuenta los frascos cerrados de cada lote de su custodia. Al enviar el conteo, el servidor fija el corte. Solo puede haber una liquidación abierta por vacunador.
3. **Revisar.** El admin decide las incidencias pendientes y explica cada diferencia.
4. **Cerrar.** En una transacción se registran los ajustes, se congela el resumen y queda el acta. El vacunador **puede seguir trabajando** entre el conteo y el cierre (§6).

**Requisitos para contar:** consumo activado y vigente en la institución (sin él, cada dosis aplicada parecería un faltante) y custodia **completa**, es decir, sin entregas históricas por adoptar (sin ellas el saldo esperado no se conoce). El móvil exige además tener conexión y ninguna operación por sincronizar.

**Requisitos para cerrar:** ninguna incidencia del período sin decidir y toda diferencia explicada por completo.

## 5. Qué muestra la liquidación

**Frascos cerrados, por lote** (cuadra siempre):

> saldo inicial + recibidos + adoptados y correcciones − devueltos − novedades − consumidos + reversiones = **esperado**
> **contado** − esperado = **diferencia**

**Dosis, por vacuna y lote** (sección aparte, no se suma con los frascos): aplicadas con consumo confirmado, documentadas sin efecto en existencias, multidosis pendientes y anuladas. Las dosis sin lote identificado se listan aparte.

**Avisos que no bloquean:** devoluciones declaradas sin confirmar, entregas por recibir y frascos vencidos que siguen en custodia.

Ejemplo monodosis: saldo inicial 4, recibidos 20, devueltos 3 y consumidos 15 → esperado 6. Cuenta 5 → diferencia −1. El admin la explica como rotura; el ajuste deja el libro en 5, que es el saldo inicial del siguiente período.

## 6. Corte exacto y dosis que llegan tarde

Este es el punto delicado del diseño. Riesgo: el vacunador aplicó 2 dosis sin sincronizar, faltan 2 frascos, el admin los ajusta como faltante y después llegan las 2 dosis y descuentan **otra vez**. El libro quedaría 2 por debajo de lo real.

| Cuándo llega el movimiento | Tratamiento |
|---|---|
| Dosis aplicada **antes** del corte, recibida con la liquidación **abierta** | Consume normalmente y se suma al esperado de esta liquidación. Explica la diferencia sin ajuste. |
| Dosis aplicada **antes** del corte, recibida con la liquidación **cerrada** | No descuenta: genera la incidencia nueva `AFTER_LIQUIDATION`. El admin la documenta como **ya incluida en el ajuste**, y queda enlazada a él, o la consume si no lo estaba. |
| Cualquier movimiento **posterior** al corte | Es del siguiente período. No altera el conteo ni obliga a repetirlo. |
| Reversión de una dosis anulada tras el cierre | Movimiento del período en curso, marcado como corrección de un corte anterior. El acta cerrada no cambia. |

Se mantiene la regla de la etapa 3: cada dosis tiene exactamente una resolución logística y ninguna dosis se rechaza por logística.

El ajuste sigue siendo correcto aunque haya movimientos entre el conteo y el cierre, porque se aplica la **diferencia**, no el valor contado. Si el ajuste dejara un saldo negativo, el cierre se rechaza y se pide contar de nuevo.

## 7. Diferencias y motivos

Una diferencia puede repartirse entre varios motivos; la suma debe dar exactamente la diferencia. Cada parte lleva una nota.

| Motivo | Sentido |
|---|---|
| Rotura o daño | faltante |
| Pérdida o robo | faltante |
| Descarte por cadena de frío | faltante |
| Error de registro (recepción, devolución o dosis) | faltante o sobrante |
| **Sin explicar** | faltante o sobrante |

- **«Sin explicar» nunca se presenta como pérdida.** Ajusta el libro a lo contado y queda en una lista de seguimiento hasta que se registre una explicación, que se agrega sin modificar el acta.
- Un frasco **vencido o dudoso que existe físicamente** se cuenta y se devuelve; no se ajusta como faltante.

## 8. Lotes multidosis

La multidosis sigue diferida: sus dosis no descuentan frascos. Por eso el libro de un lote multidosis **siempre** estará por encima de lo real en cuanto se abra un frasco, y llamar a eso «faltante» sería falso.

Propuesta: en estos lotes el conteo registra frascos cerrados, abiertos, agotados y descartados, y dosis descartadas, como **evidencia**. Se muestra junto a las dosis pendientes, con el estado «No conciliable: multidosis pendiente», sin diferencia ni ajuste. No impide cerrar. El saldo sin conciliar pasa al siguiente período con esa marca.

## 9. Jornadas

La liquidación puede asociarse a una jornada, y la jornada muestra qué participantes han liquidado. Pero **el corte abarca toda la custodia del vacunador, no solo lo entregado para la jornada**: los frascos del mismo lote son indistinguibles, y la atención todavía no registra a qué jornada pertenece. Repartir consumo entre jornada y vacunación intramural sería inventar el dato.

Quien necesite aislar una jornada liquida antes de empezar y al terminar: el período entre ambos cortes es la jornada. Finalizar una jornada con participantes sin liquidar **avisa, no bloquea**; volverlo obligatorio se decide en la etapa 5.

## 10. Vistas y permisos

| Usuario | Vista | Permiso |
|---|---|---|
| Vacunador (móvil) | «Mi custodia» → **Contar mi custodia**; estado y resultado de sus liquidaciones | `ATTENTION_CREATE`, solo la propia |
| Admin (web) | Pestaña **Liquidaciones** en *Entregas y custodia*: abiertas, vacunadores sin liquidar y hace cuánto, historial y diferencias sin explicar | `INVENTORY_READ` |
| Admin (web) | Registrar un conteo presencial (con nota), explicar, cerrar o anular | `INVENTORY_WRITE` |
| Admin (web) | **Acta** imprimible: ambas unidades, ajustes, avisos y firmas | `INVENTORY_READ` |

Sin segundo aprobador, como se decidió en la etapa 1. Si quien cierra es el mismo vacunador liquidado, el acta lo indica.

## 11. Cambios de datos previstos (detalle final en §15)

- `inventory_liquidations`: vacunador, liquidación anterior, jornada opcional, corte, estado (`COUNTED`, `CLOSED`, `CANCELLED`), quién contó y quién cerró. Índice parcial: una sola `COUNTED` por vacunador.
- `inventory_liquidation_lines`: una por custodia, con saldo inicial, esperado, contado y, en multidosis, la evidencia del §8. Los totales se congelan al cerrar.
- `inventory_liquidation_adjustments`: línea, motivo, frascos con signo y nota; y sus explicaciones posteriores.
- `inventory_custody_movements`: tipos `CUSTODY_ADJUSTMENT_IN/OUT` con su ajuste como fuente, y un número de secuencia. Todo movimiento bloquea antes la custodia, así que la secuencia ordena sin ambigüedad; la hora sola no basta con transacciones simultáneas.
- `inventory_dose_resolutions`: motivo `AFTER_LIQUIDATION`.
- Aditivo, con UUID idempotente, inmutable tras el cierre y RLS sin acceso para clientes, como V44–V47.
- **V39:** los conteos por entrega quedan como historia de solo lectura. El conteo nuevo los reemplaza y se retiran los botones para crear otros.

Orden de bloqueo: liquidación → custodias por id → frasco. El registro de una dosis conserva su orden y consulta la liquidación después de bloquear la custodia.

## 12. Hueco encontrado: cuarentena en campo

Cuando el vacunador reporta frascos **en cuarentena en campo** (`INCIDENT_QUARANTINED`, V22), salen de su custodia y no vuelven a ningún saldo: no se pueden recibir en el depósito, liberar ni dar de baja. La etapa 1 resolvió solo las **devoluciones** en cuarentena. Existen físicamente, pero el sistema no dice dónde están.

Propuesta: incluir en esta etapa su recepción en la cuarentena del depósito, con el mismo mecanismo de la etapa 1, y mostrarlos hasta entonces como «en cuarentena, sin recibir».

## 13. Decisiones (aprobadas)

1. **Liquidación por vacunador, de toda su custodia**, con períodos encadenados (§3). *Alternativa:* por lote o por rango libre de fechas. Permitiría huecos y solapes.
2. **El conteo fija el corte** y el vacunador sigue trabajando (§6). *Alternativa:* congelar la custodia hasta el cierre. Detendría la vacunación.
3. **Dosis tardía tras el cierre → incidencia**, sin descuento automático (§6).
4. **El cierre siempre lleva el libro a lo contado**; lo no explicado queda en seguimiento (§7). *Alternativa:* cerrar con el libro sin ajustar. Arrastraría la misma diferencia a cada período.
5. **Multidosis como evidencia, sin diferencia ni ajuste** (§8). **Advertencia:** en la base de pruebas, 2 de los 3 lotes son multidosis; para ellos la liquidación documentará pero no cuadrará hasta tener reglas por biológico. *Alternativa:* definir primero la multidosis y liquidar después.
6. **La jornada es una etiqueta del corte**, no un reparto de consumo; finalizarla avisa sin bloquear (§9).
7. **Consumo activado y custodia completa como requisitos** para contar (§4).
8. **Retirar los conteos por entrega de V39**, conservando su historia (§11).
9. **Incluir el destino de la cuarentena en campo** (§12). *Alternativa:* solo mostrarla como pendiente.

## 14. Criterios de aceptación

- `held_vials` sigue siendo igual a la suma de su libro, ahora con ajustes, y nunca es negativo.
- Para cada lote monodosis cerrado: esperado + ajustes = contado; y saldo final de un período = saldo inicial del siguiente.
- Todo movimiento de custodia pertenece a un solo período, y todo ajuste a una liquidación cerrada.
- Una dosis tardía nunca descuenta dos veces: ni antes del cierre, ni después, ni si llega **a la vez** que el cierre.
- En PostgreSQL real: conteo simultáneo con dosis, devoluciones y recepciones; dos cierres a la vez; reintentos con el mismo UUID; y fallo a mitad del cierre sin dejar ajustes ni acta.
- Ningún lote multidosis genera ajustes.
- Las pruebas de las etapas 1 a 3 siguen pasando.

## 15. Implementación (2026-12-20)

**Migración `V48__inventory_custody_liquidation.sql`:**

- `inventory_liquidations` (número, estado `COUNTED` / `CLOSED` / `CANCELLED`, corte) e `inventory_liquidation_lines` (lo contado y lo esperado en el corte).
- `inventory_liquidation_adjustments`: motivos `BROKEN`, `LOST`, `COLD_CHAIN` (solo faltantes), `REGISTRATION_ERROR` y `UNEXPLAINED`. `inventory_adjustment_explanations` guarda la explicación posterior de un ajuste sin explicar.
- `inventory_liquidation_movements` e `inventory_liquidation_doses`: qué movimientos y dosis pertenecen al período. Se fijan al cerrar.
- `inventory_custody_movements`: `sequence` (orden sin ambigüedad), `adjustment_id` y los tipos `CUSTODY_ADJUSTMENT_IN/OUT`.
- `inventory_dose_resolutions`: motivo `AFTER_LIQUIDATION`, con la liquidación que lo causó.
- RLS activado y sin acceso para `anon` y `authenticated`.

**Concurrencia:** un bloqueo por vacunador, exclusivo al contar y al cerrar, y compartido al resolver una dosis. Orden: liquidación → vacunador → custodias por id.

**Reglas precisadas al implementar:**

- El cierre registra la **diferencia**, no el valor contado, así que lo ocurrido después del corte se conserva.
- Una dosis registrada antes del corte con el reloj del teléfono adelantado pertenece a ese período.
- La hoja de conteo no muestra el saldo del libro, para no inducir lo contado. Incluye las jornadas del vacunador, también las finalizadas.

**Endpoints** (bajo `/institutions/{id}/inventory`):

- Administración: `liquidations` (lista y conteo presencial), `/vaccinators`, `/unexplained`, `/sheet`, `/{id}`, `/{id}/close`, `/{id}/cancel` y `/adjustments/{id}/explanations`.
- Vacunador: `my-liquidations` (lista y conteo), `/sheet` y `/{id}`.

**Web:** pestaña «Liquidaciones» en *Entregas y custodia* (estado por vacunador, conteo presencial, revisión y cierre, ajustes sin explicar) y acta imprimible. Finalizar una jornada avisa quién no tiene liquidación cerrada. La cuarentena en campo se recibe en el depósito desde el mismo panel que las devoluciones.

**Móvil:** «Mi custodia por lote» → «Contar mi custodia», y el estado y resultado de las liquidaciones propias. Contar exige conexión y que no quede ningún registro sin sincronizar, tampoco los rechazados; se comprueba al abrir y al enviar. Un reintento sin respuesta conserva el mismo id y los mismos datos.

**Conteos por entrega (V39):** se retiró el botón del móvil; la web no tenía. El historial se consulta y el endpoint sigue activo para versiones anteriores de la aplicación.

**Pruebas:** `LiquidationPostgresIntegrationTest` (PostgreSQL real: concurrencia, idempotencia, reversión de un cierre fallido) y las comprobaciones `custody_ledger_check.sql` y `liquidation_check.sql`.
