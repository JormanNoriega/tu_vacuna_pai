# Tu Vacuna PAI · Panel de administración web (React)

Reemplazo progresivo del panel Flutter web (`apps/mobile/.../admin_web_*`).
La app Flutter sigue siendo el cliente móvil/tablet offline-first; este panel es **solo online**.

## Stack
Vite · React 19 · TypeScript · React Router · TanStack Query · Tailwind 4 · Supabase Auth · `openapi-fetch`.

## Puesta en marcha
```bash
cp .env.example .env.local   # Supabase URL, publishable key y API_BASE_URL
npm install
npm run dev                  # http://localhost:5173 (requiere la API Spring en :8080)
```

## Scripts
- `npm run gen:api` — regenera `src/api/schema.d.ts` desde `docs/api/openapi.yaml`.
- `npm run lint` · `npm test` · `npm run build`

## Estructura
- `src/auth` — sesión Supabase, `/me`, guard por rol (`SUPER_ADMIN`, `ADMIN_INSTITUTION` o permiso `USER_MANAGE`).
- `src/api/client.ts` — cliente tipado con JWT de Supabase; `unwrap()` lanza `ApiError` para distinguir "no disponible" de cero.
- `src/app/navigation.ts` — secciones del menú; `migrated: false` marca las que siguen en Flutter.
- `src/features/*` — una carpeta por módulo.

## Estado de la migración
| Sección | Ruta | Estado |
|---|---|---|
| Inicio | `/` | Migrada |
| Historial clínico (registro, expediente, reportes) | `/historial` | Migrada |
| Ficha integral del paciente | `/pacientes/:id` | Migrada (consulta y edición de demografía, contacto, residencia y antecedentes) |
| Personal y vacunadores | `/personal` | Migrada |
| Estadísticas | `/estadisticas` | Migrada |
| Catálogo (institucional y global) | `/catalogo` | Migrada |
| Inventario (lotes, movimientos, ajustes, lotes declarados) | `/inventario` | Migrada |
| Entregas, jornadas, devoluciones y ficha de entrega | `/entregas`, `/entregas/:id` | Migrada |
| Visor geográfico | `/geografia` | Migrada (requiere `app.geography.enabled` en la API) |
| Instituciones y usuarios globales (SUPER_ADMIN) | `/instituciones`, `/usuarios-globales` | Migrada |

Pendiente: validar cada sección con sesiones reales por rol y, después, retirar los `admin_web_*` de Flutter.

## Contrato de la API
- Todas las consultas usan tipos generados desde `docs/api/openapi.yaml` (`npm run gen:api`).
- Inventario (`Inv*`) y visor geográfico se añadieron al OpenAPI como espejo de los records Java.
- Las escrituras de inventario pasan por `src/api/raw.ts` con cuerpos tipados (`Inv*Request`). Cada formulario
  envía su propio UUID (`id`, `movementId`, `operationId`), estable mientras está abierto, para que un
  reintento tras un 5xx no duplique el registro.
