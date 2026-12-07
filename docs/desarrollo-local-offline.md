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

La migración `V40__clinical_provisional_lots.sql` y la concurrencia PostgreSQL
deben validarse en una base local aislada antes de cualquier despliegue clínico.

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

Comprobación manual pendiente en dispositivo:

1. Abrir una atención y activar modo avión: debe aparecer «modo offline».
2. Guardar datos clínicos y comprobar que aparecen como pendientes.
3. Recuperar la red: debe comenzar un intento automático sin reiniciar la app.
4. Interrumpir y recuperar la API manteniendo el wifi: debe recuperarse mediante
   la comprobación periódica, conservando los pendientes durante la interrupción.
5. Salir y volver a la app; comprobar el estado y que la atención en curso se
   conserva. Revisar en servidor que los reintentos no duplicaron las dosis.
