# Tu Vacuna PAI · Panel de administración web (React)

Panel de administración web. Reemplazó al panel Flutter web (vistas `admin_web_*`, ya retiradas de `apps/mobile`).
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
- `src/app/navigation.ts` — secciones del menú por rol; `src/app/router.tsx` — página de cada sección.
- `src/features/*` — una carpeta por módulo.

## Secciones
| Sección | Ruta | Notas |
|---|---|---|
| Inicio | `/` | |
| Historial clínico (registro, expediente, reportes) | `/historial` | |
| Ficha integral del paciente | `/pacientes/:id` | consulta y edición de demografía, contacto, residencia y antecedentes |
| Personal y vacunadores | `/personal` | |
| Estadísticas | `/estadisticas` | |
| Catálogo (institucional y global) | `/catalogo` | |
| Inventario (lotes, movimientos, ajustes, lotes declarados) | `/inventario` | |
| Entregas, jornadas, devoluciones y ficha de entrega | `/entregas`, `/entregas/:id` | |
| Visor geográfico | `/geografia` | requiere `app.geography.enabled` en la API |
| Instituciones y usuarios globales (SUPER_ADMIN) | `/instituciones`, `/usuarios-globales` | |

Validado contra la API real con una cuenta ADMIN_INSTITUTION de pruebas (todas las lecturas y las escrituras de la ficha del paciente).
Pendiente: recorrido con SUPER_ADMIN y mejora visual general.

## Contrato de la API
- Todas las consultas usan tipos generados desde `docs/api/openapi.yaml` (`npm run gen:api`).
- Inventario (`Inv*`) y visor geográfico se añadieron al OpenAPI como espejo de los records Java.
- Las escrituras de inventario pasan por `src/api/raw.ts` con cuerpos tipados (`Inv*Request`). Cada formulario
  envía su propio UUID (`id`, `movementId`, `operationId`), estable mientras está abierto, para que un
  reintento tras un 5xx no duplique el registro.
