# Administración: corrección y rediseño progresivo

## Dirección aprobada

Modo Operate. Referencia visual Stitch: azul `#0037B0`, verde azulado
`#006A63`, fondo `#EFF4FF`, superficies blancas y bordes `#C4C5D7`.
La navegación de escritorio muestra sus etiquetas al entrar y permite contraer
el menú. Flutter conserva la navegación compacta para celulares.

## Cambios implementados

- Entregas y jornadas usan los formularios y detalles operativos compartidos.
  Se eliminó la vista duplicada que contenía cierres locales y simulaciones.
- El historial muestra un error recuperable cuando falla la consulta.
- Los resúmenes del historial indican que pertenecen a la página actual.
  Se retiró el porcentaje fijo de oportunidad PAI.
- El tema compartido usa la paleta aprobada y texto auxiliar más contrastado.
- El catálogo de escritorio se reconstruyó con búsqueda, filtro, tabla,
  consulta de lotes y navegación a formularios operativos. Se retiraron
  configuraciones locales que anunciaban guardados sin persistencia.
- El resumen institucional ya no presenta una meta fija de 500 dosis ni
  usuarios activos como personal en turno. Una consulta diaria fallida
  se muestra como no disponible, no como cero.
- Los indicadores de usuarios distinguen profesión y estado del directorio
  de habilitación clínica, turnos o verificación Rethus.
- El expediente no infiere vía de administración, institución o vacunador.
- Estadísticas recarga al cambiar la conectividad y el último trimestre
  comprende tres meses, incluido el actual.

## Validación y trabajo pendiente

Pasaron 61 pruebas seleccionadas de catálogos, dashboard, usuarios, historial
e inventario, y la compilación web JavaScript. El análisis general señala una
recomendación de estilo previa en custody_workflow_page.dart. El ensayo Wasm
advierte incompatibilidades en la dependencia image.

Se revisaron en Chrome, a 390 y 1440 px, las vistas de pacientes e historial,
personal, estadísticas y jornadas con datos sintéticos de prueba. Las vistas
comparten la jerarquía de encabezados, y las tablas preservan sus acciones con
desplazamiento horizontal. La consulta de expediente tiene su propio espacio
y el registro usa los campos de profesional, dosis, lote y estado de la API.
Estadísticas distingue la falta de consulta de un período con cero registros.
En jornadas, el lugar, las fechas y el estado se leen por separado; el detalle
pone la acción de gestionar el equipo antes de los registros.

Sigue pendiente la validación integral con sesiones reales por rol.

Las operaciones clínicas locales y las operaciones logísticas que requieren
conexión deben seguir distinguiéndose. Ningún indicador debe inferir que el
servidor confirmó un cambio a partir de un estado local.
