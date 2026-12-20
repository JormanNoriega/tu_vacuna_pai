-- Condicion de conservacion por biologico (doc 17, decision 2 revisada).
-- Sin fila: biologico del PAI ordinario, usa el rango predeterminado del deposito
--   (app.inventory.intake.temperature-min/max, 2-8 °C).
-- Fila sin rango: biologico especial cuya condicion aun no esta definida; no admite ingresos.
-- Fila con rango: biologico especial con su rango (congelacion, ultracongelacion o el que
--   declare el fabricante), con la fuente que lo respalda.
CREATE TABLE app.vaccine_storage_conditions (
  vaccine_id UUID PRIMARY KEY REFERENCES app.vaccines(id),
  min_celsius NUMERIC(4, 1),
  max_celsius NUMERIC(4, 1),
  source TEXT CHECK (source IS NULL OR length(btrim(source)) BETWEEN 1 AND 500),
  updated_by UUID NOT NULL REFERENCES app.users(id),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT ck_storage_condition_range CHECK (
    (min_celsius IS NULL AND max_celsius IS NULL)
    OR (min_celsius IS NOT NULL AND max_celsius IS NOT NULL AND min_celsius <= max_celsius
      AND min_celsius >= -100 AND max_celsius <= 60)),
  CONSTRAINT ck_storage_condition_source CHECK (min_celsius IS NULL OR source IS NOT NULL)
);
CREATE INDEX idx_vaccine_storage_conditions_updated_by ON app.vaccine_storage_conditions(updated_by);

-- Historial de cambios: quien definio cada condicion y cuando.
CREATE TABLE app.vaccine_storage_condition_changes (
  id BIGSERIAL PRIMARY KEY,
  vaccine_id UUID NOT NULL REFERENCES app.vaccines(id),
  mode TEXT NOT NULL CHECK (mode IN ('STANDARD', 'SPECIAL')),
  min_celsius NUMERIC(4, 1),
  max_celsius NUMERIC(4, 1),
  source TEXT,
  changed_by UUID NOT NULL REFERENCES app.users(id),
  changed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_vaccine_storage_changes_vaccine ON app.vaccine_storage_condition_changes(vaccine_id, changed_at);
CREATE INDEX idx_vaccine_storage_changes_changed_by ON app.vaccine_storage_condition_changes(changed_by);

-- El ingreso guarda el rango aplicado; los biologicos ultracongelados llegan bajo -50 °C.
ALTER TABLE app.inventory_intakes DROP CONSTRAINT inventory_intakes_arrival_temperature_check;
ALTER TABLE app.inventory_intakes
  ADD CONSTRAINT ck_inventory_intake_temperature CHECK (arrival_temperature BETWEEN -100 AND 60),
  ADD COLUMN applied_min_celsius NUMERIC(4, 1),
  ADD COLUMN applied_max_celsius NUMERIC(4, 1),
  ADD CONSTRAINT ck_inventory_intake_applied_range CHECK (
    (applied_min_celsius IS NULL AND applied_max_celsius IS NULL)
    OR (applied_min_celsius IS NOT NULL AND applied_max_celsius IS NOT NULL
      AND applied_min_celsius <= applied_max_celsius));

ALTER TABLE app.vaccine_storage_conditions ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.vaccine_storage_condition_changes ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.vaccine_storage_conditions, app.vaccine_storage_condition_changes
  FROM PUBLIC, anon, authenticated;
