# Diseño funcional: etapa 5 (jornadas y territorio)

**Estado:** APROBADO (2026-12-20) e IMPLEMENTADO (2026-12-21), con las nueve decisiones tal como se recomendaron (§16). · **Base:** [auditoría integral](16-auditoria-integral-flujo.md) §5, §12 y §13; [doc 20](20-diseno-etapa-4-liquidacion.md) §9 (jornada en la liquidación); [plan del visor geográfico](../domain/mapa-calor-atenciones-plan.md).

---

## 1. Problema

La jornada organiza un equipo y agrupa entregas, pero no se puede saber qué ocurrió en ella:

- **La atención no dice a qué jornada pertenece.** Por eso no hay progreso ni consumo por jornada.
- **El lugar es texto libre.** «Vereda El Salado» y «El Salado» son lugares distintos, y no se sabe quién cubre cada uno.
- **El vacunador no recibe la lista de sus jornadas en el teléfono**: consultarlas exige `INVENTORY_READ`, que solo tiene el administrador.
- Una jornada creada con un error no se puede editar, ni se puede retirar a alguien del equipo.

## 2. Objetivo de la etapa

1. **Vincular cada atención nueva a una jornada**, de forma opcional, visible y también sin conexión.
2. **Lugares con municipio oficial**, reutilizables, asignados a cada vacunador de la jornada.
3. **Progreso de la jornada** con cifras que se puedan sostener: atenciones, dosis y frascos por separado.
4. **Cierre comprensible:** distinguir «la actividad terminó» de «las cuentas están revisadas».

Fuera de esta etapa: cuota offline y multidosis (etapa 6), polígonos y zonas dibujadas, recorridos o secuencias de atenciones, seguimiento GPS, cobertura de población y mapas sin conexión.

## 3. Conceptos

| Concepto | Qué es | Qué no es |
|---|---|---|
| **Jornada** | Actividad con fechas, equipo y lugares. | No es dueña de existencias: los frascos siguen en la custodia del vacunador. |
| **Lugar** | Vereda, corregimiento, barrio o puesto de un municipio, guardado una vez por institución. | No es una zona con límites ni una medida de cobertura. |
| **Asignación** | Qué vacunador cubre qué lugares en la jornada. | No impide atender en otro lugar. |
| **Finalizada** | La actividad terminó: no admite entregas nuevas. | No significa que las cuentas cuadren. |
| **Cuentas revisadas** | Todo el equipo que movió vacunas liquidó después. Se calcula, no se marca a mano. | No es un requisito para finalizar. |

## 4. Flujo

```mermaid
flowchart LR
  L[Lugares de la institución] --> J[Jornada<br/>fechas, equipo, lugares]
  J --> E[Entregas]
  J --> T[Teléfono del vacunador<br/>sus jornadas y lugares]
  T --> A[Atenciones<br/>con jornada y lugar]
  A --> P[Progreso]
  E --> P
  J --> F[Finalizada]
  F --> S[Atenciones tardías<br/>se siguen aceptando]
  S --> P
  F --> Q[Equipo liquida] --> R[Cuentas revisadas]
```

1. **Preparar (web).** El admin crea la jornada, elige lugares, arma el equipo y reparte los lugares.
2. **Entregar.** Igual que hoy.
3. **Atender (móvil).** El vacunador elige la jornada una vez y la app la recuerda. Puede atender «Sin jornada».
4. **Seguir (web).** El admin ve el progreso y quién no ha registrado nada.
5. **Finalizar y revisar cuentas.** Son dos pasos independientes.

## 5. La jornada en la atención

- El primer paso de la atención muestra siempre la jornada activa, por ejemplo «Jornada: El Salado · Vereda El Salado», con opción de cambiarla o quitarla.
- Solo se ofrecen jornadas en las que participa el vacunador, activas y cuyas fechas incluyan **la fecha de la atención**, en hora de Colombia. Si cambia la fecha y la jornada deja de aplicar, la app avisa y pide elegir de nuevo.
- **La primera vez se elige; no se asigna sola**, aunque haya una única jornada. La elección se recuerda por usuario y caduca con la jornada.
- Con varios lugares se propone el asignado al vacunador. El lugar no se deduce del GPS.
- La lista se descarga con la custodia y queda guardada para trabajar sin conexión.

**Una atención nunca se rechaza por su jornada.** La vacuna ya se aplicó, así que el servidor la guarda y avisa:

| Situación al llegar al servidor | Tratamiento |
|---|---|
| La jornada se finalizó mientras el teléfono no tenía conexión | Se vincula. El progreso indica que llegó después. |
| La fecha está fuera de la jornada | Se vincula, con aviso para el admin. |
| El vacunador ya no está en el equipo | Se vincula, con aviso. No lo vuelve a incorporar. |
| La jornada o el lugar no existen en su institución | Se guarda **sin** ese vínculo, con aviso. No se revela si existen en otra. |
| Aplicación anterior, que no envía jornada | Se guarda sin jornada. |

**Corrección.** El admin puede poner, cambiar o quitar la jornada de una atención, con motivo. No modifica la atención clínica, que sigue inmutable, ni mueve inventario; el cambio queda en un historial.

**Historia.** Las atenciones existentes quedan sin jornada. No se deduce por fecha ni por entregas.

## 6. Lugares

El catálogo DANE cargado tiene los municipios (1122), pero **no veredas**. Propuesta:

- Cada institución mantiene su lista: municipio oficial, tipo (vereda, corregimiento, barrio, puesto u otro) y nombre. Se evita repetir el mismo nombre y tipo en un municipio, sin distinguir mayúsculas ni tildes.
- Admite un **código oficial opcional**, para enlazar más adelante un catálogo de veredas sin rehacer los datos.
- Admite un **punto de referencia opcional**, que el admin marca en el mapa. Es una ayuda visual, no un límite.
- Un lugar usado no se borra: se desactiva.
- Las jornadas existentes conservan su texto. El admin puede asignarles lugares al editarlas.

## 7. Progreso

| Bloque | Cifra | Origen |
|---|---|---|
| Atenciones | Finalizadas y no anuladas; por día, lugar y vacunador | Atenciones vinculadas |
| Personas | Pacientes distintos atendidos | Atenciones vinculadas |
| Dosis | Aplicadas vigentes, por vacuna | Dosis de esas atenciones |
| Frascos | Entregados y recibidos | Entregas de la jornada |
| Frascos | Consumidos en atenciones de la jornada | Resoluciones de la etapa 3, solo monodosis |
| Pendientes | Incidencias, dosis sin efecto en inventario y multidosis | Resoluciones de la etapa 3 |

Reglas de presentación:

- **No se calcula «sobrante de la jornada».** El vacunador puede usar en ella frascos que ya tenía, o guardar los entregados. El saldo real lo da su liquidación.
- **Nunca se restan dosis de frascos.**
- Solo hay porcentaje si la jornada tiene una **meta de personas**, que es opcional. Sin meta se muestran cantidades.
- Se indica la hora de la última atención recibida y que puede haber teléfonos sin sincronizar.
- Antes de activar el consumo, los frascos consumidos aparecen como «no disponible», no como cero.

## 8. Mapa

La vista de la jornada muestra **los puntos de referencia de sus lugares**, con el equipo asignado y las atenciones de cada uno. Reutiliza el mapa que ya tiene la web. Los lugares sin punto aparecen en la lista.

**No muestra las coordenadas de las atenciones.** En una vereda pequeña, un punto puede ser la casa de un paciente. El mapa de calor conserva sus celdas y su mínimo de 5 atenciones, sin filtro por jornada: ese filtro permitiría aislar grupos pequeños.

En la base de pruebas solo 14 de 40 atenciones tienen coordenadas, otra razón para basar el territorio en el lugar elegido.

## 9. Finalizar y revisar cuentas

- **Finalizar** sigue avisando sin bloquear. Exigir la liquidación dejaría jornadas abiertas por un teléfono sin señal o por una institución que aún no activa el consumo.
- **«Cuentas revisadas»** aparece cuando cada integrante que recibió frascos o registró atenciones tiene una liquidación **cerrada, asociada a la jornada y con corte posterior** a su última recepción y a su última atención en ella.
- Si después llega una atención tardía con dosis anteriores al corte, sigue la regla de la etapa 4 (`AFTER_LIQUIDATION`) y la jornada muestra «Revisar: llegaron registros después».
- Una jornada finalizada no se reabre. No hace falta: las atenciones tardías y las correcciones se siguen aceptando.

## 10. Editar y retirar

- Se pueden cambiar nombre, fechas, lugares y meta mientras la jornada esté activa. Si las fechas nuevas dejan atenciones fuera, se avisa cuántas.
- Se puede retirar a un integrante **solo si no tiene entregas, atenciones ni liquidaciones** en la jornada. Si las tiene, permanece en el equipo.

## 11. Vistas y permisos

| Usuario | Vista | Permiso |
|---|---|---|
| Admin (web) | **Lugares**: crear, editar, marcar el punto, desactivar | `INVENTORY_WRITE` |
| Admin (web) | **Detalle de la jornada**: resumen, equipo y lugares, progreso, mapa, avisos | `INVENTORY_READ`; editar, `INVENTORY_WRITE` |
| Admin (web) | Corregir la jornada de una atención | `INVENTORY_WRITE` y `ATTENTION_READ` |
| Vacunador (móvil) | Elegir jornada y lugar al atender; ver sus jornadas y sus propias cifras | `ATTENTION_CREATE`, solo lo propio |

El móvil del administrador conserva sus pantallas actuales de jornada. El detalle nuevo se hace solo en la web.

## 12. Cambios de datos previstos

Migración `V49`, aditiva y con RLS sin acceso para clientes, como V44–V48:

- `institution_places`: institución, municipio, tipo, nombre, código oficial, punto de referencia y si está activo.
- `inventory_campaign_places` e `inventory_campaign_place_assignments`: lugares de la jornada y quién los cubre.
- `inventory_campaigns`: meta de personas opcional. `location` se conserva para las versiones anteriores.
- `attentions`: `campaign_id` y `campaign_place_id`, opcionales, con claves que impiden cruzar instituciones y exigen que el lugar pertenezca a la jornada.
- `attention_campaign_changes`: historial de correcciones; no se modifica ni se borra.

Contrato: dos campos opcionales en `CREATE_ATTENTION` y en la atención de `REGISTER_ATTENTION`; el teléfono los guarda con la atención. La API omite los campos vacíos al comparar reintentos, así que las operaciones ya enviadas siguen siendo válidas.

**Despliegue:** primero la API. Una API anterior ignoraría los campos y **perdería el vínculo sin avisar**.

## 13. Decisiones aprobadas

1. **Jornada opcional, elegida la primera vez y recordada** (§5). *Alternativa:* asignarla sola si hay una única jornada activa. Ahorra un toque, pero mete en la jornada atenciones intramurales del mismo día.
2. **Nunca rechazar una atención por su jornada**; guardar y avisar (§5).
3. **Lugares propios de cada institución sobre el municipio oficial** (§6). *Alternativa:* importar antes un catálogo nacional de veredas. Habría que validar su fuente y vigencia, y no cubre barrios ni puestos.
4. **Lugar elegido por el vacunador, no deducido del GPS** (§5 y §8).
5. **Mapa con los lugares, sin las coordenadas de las atenciones** (§8). *Alternativa:* mostrar puntos o recorridos. Requiere antes una política de privacidad aprobada.
6. **Sin «sobrante de la jornada»; porcentaje solo con meta** (§7).
7. **Finalizar avisa y no bloquea; «Cuentas revisadas» se calcula** (§9). *Alternativa:* exigir todas las liquidaciones para finalizar.
8. **Corrección de la jornada solo por el admin, con motivo e historial** (§5).
9. **Detalle y lugares solo en la web; elección y cifras propias en el móvil** (§11).

## 14. Orden de construcción

1. **Vínculo:** lugares, migración, atención con jornada en la API y el móvil, y jornadas descargadas. Es lo primero porque lo que no se capture no se podrá reconstruir.
2. **Gestión y progreso:** editar, retirar, asignar lugares, detalle y correcciones en la web.
3. **Cierre y mapa:** «Cuentas revisadas», avisos de registros tardíos y mapa de lugares.

## 15. Criterios de aceptación

- Una atención sin conexión conserva jornada y lugar al sincronizar. Reintentarla no duplica nada.
- Ningún caso del §5 rechaza la atención, sus dosis ni su consumo.
- La jornada no cambia el consumo: las mismas dosis descuentan igual con ella o sin ella.
- Ninguna consulta ni vínculo cruza instituciones, y el vacunador solo ve sus jornadas.
- Las cifras del progreso coinciden con las atenciones, dosis y entregas de origen. Las anuladas no cuentan.
- Una fecha cercana a la medianoche se evalúa en hora de Colombia.
- «Cuentas revisadas» desaparece si llega un registro posterior que la contradiga.
- En PostgreSQL real: finalizar mientras llega una atención, retirar a un integrante mientras se le entrega, y correcciones simultáneas.
- Las colas de aplicaciones anteriores y las pruebas de las etapas 1 a 4 siguen funcionando.

## 16. Implementación (2026-12-21)

**Migración `V49__campaign_places_and_attention_link.sql`:** lo previsto en §12, con RLS activado y sin acceso para `anon` y `authenticated`. `attention_campaign_changes` guarda las correcciones (`CORRECTION`) y los vínculos que no se pudieron reconocer (`UNRESOLVED`).

**Reglas precisadas al implementar:**

- El vínculo se resuelve en la misma transacción que la atención, con un bloqueo compartido de la jornada. Finalizarla o editarla a la vez no pierde ni rechaza la atención.
- Un lugar usado por atenciones de la jornada no se puede quitar de ella.
- La elección del teléfono caduca cuando la jornada deja de admitir la fecha, se finaliza o pierde el lugar elegido. «Sin jornada» se recuerda hasta que aparece otra jornada.
- Siempre se puede elegir «Otro lugar»: el vacunador no declara un lugar falso por falta de opciones.
- Si la jornada cambia mientras se llena el formulario, se vuelve a preguntar antes de guardar.
- Los registros parciales de versiones anteriores del móvil se finalizan sin jornada. El admin puede corregirla.
- «Cuentas revisadas» usa el momento en que el servidor recibió el registro si el reloj del teléfono estaba adelantado, como la etapa 4.

**Endpoints** (bajo `/institutions/{id}/inventory`):

- Lugares: `places` y `places/{id}`.
- Jornada: `campaigns/{id}` (detalle; crear o editar), `campaigns/{id}/participants/{vacunador}` (incluir y repartir lugares, o retirar) y `campaigns/{id}/attentions`.
- Correcciones: `attention-campaigns/{atención}` y `campaign-notices`.
- Vacunador: `my-campaigns`.

**Web:** *Entregas y custodia* → «Jornadas y campañas», con los lugares y la página de cada jornada. La jornada de una atención se corrige desde esa página o desde la ficha del paciente, también si quedó sin jornada.

**Móvil:** la jornada se muestra en el primer paso de la atención y en la revisión final. *Inventario* → «Mis jornadas» muestra las cifras propias. No cambia el esquema de la base local (sigue en v8).

**Pruebas:** `CampaignPostgresIntegrationTest` (PostgreSQL real, incluidas las simultaneidades de §15), `campaign_choice_test.dart`, `nueva_atencion_wizard_test.dart` y `campaigns.test.tsx`.

**Fuera de esta etapa:** cuota offline (etapa 6), reglas multidosis, catálogo nacional de veredas, polígonos y recorridos.
