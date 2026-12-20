-- SUPER_ADMIN administra instituciones, sus administradores y el catalogo global.
-- No opera inventario, pacientes ni atenciones de ninguna institucion: cada
-- ADMIN_INSTITUTION gestiona la suya (docs/trazabilidad-biologicos/16, H10).
--
-- V1 y V5 le concedieron todos los permisos. Se retiran solo los operativos y se
-- conservan INSTITUTION_WRITE (alcance global), USER_READ/USER_MANAGE y los
-- permisos de catalogo (CATALOG_*), necesarios para sembrar o clonar el catalogo
-- de una institucion. Los permisos se leen de la base en cada peticion: el
-- cambio aplica sin cerrar sesiones.
DELETE FROM app.role_permissions rp
USING app.roles r, app.permissions p
WHERE rp.role_id = r.id
  AND rp.permission_id = p.id
  AND r.code = 'SUPER_ADMIN'
  AND p.code IN (
    'PATIENT_READ', 'PATIENT_WRITE',
    'ATTENTION_READ', 'ATTENTION_CREATE',
    'INVENTORY_READ', 'INVENTORY_WRITE',
    'MERGE_RESOLVE');
