-- Etapa 3 (doc 19): consumo de dosis en la atención.
-- Aditiva. Las dosis anteriores a la activación de cada institución no generan consumo retroactivo.
-- Solo los lotes monodosis consumen; los multidosis quedan MULTIDOSE_PENDING (sin frasco ni descuento).

-- 1. Activación por institución: un instante, interpretado en hora de Colombia.
--    Mientras el instante esté en el futuro puede reprogramarse; una vez alcanzado no cambia.
CREATE TABLE app.inventory_consumption_settings (
  institution_id UUID PRIMARY KEY REFERENCES app.institutions(id),
  enabled_at TIMESTAMPTZ NOT NULL,
  enabled_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE FUNCTION app.guard_consumption_settings() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
  IF TG_OP = 'DELETE' OR OLD.enabled_at <= clock_timestamp() OR NEW.enabled_at < clock_timestamp()
     OR NEW.institution_id IS DISTINCT FROM OLD.institution_id THEN
    RAISE EXCEPTION 'La activación del consumo ya está vigente y no se modifica';
  END IF;
  RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION app.guard_consumption_settings() FROM PUBLIC, anon, authenticated;
CREATE TRIGGER trg_consumption_settings_guard
  BEFORE UPDATE OR DELETE ON app.inventory_consumption_settings
  FOR EACH ROW EXECUTE FUNCTION app.guard_consumption_settings();

-- 2. Lote de la dosis en columnas con FK (H3). lot_id se conserva sin cambios por compatibilidad.
--    provisional_lot_id = declaración clínica de origen; inventory_lot_id = lote real conocido al registrar.
ALTER TABLE app.applied_doses
  ADD COLUMN inventory_lot_id UUID REFERENCES app.inventory_lots(id),
  ADD COLUMN provisional_lot_id UUID REFERENCES app.clinical_provisional_lots(id);
UPDATE app.applied_doses d SET inventory_lot_id = d.lot_id
  WHERE d.lot_id IS NOT NULL AND EXISTS (SELECT 1 FROM app.inventory_lots l WHERE l.id = d.lot_id);
UPDATE app.applied_doses d SET provisional_lot_id = d.lot_id
  WHERE d.lot_id IS NOT NULL AND EXISTS (SELECT 1 FROM app.clinical_provisional_lots p WHERE p.id = d.lot_id);
CREATE INDEX idx_applied_doses_inventory_lot ON app.applied_doses(inventory_lot_id) WHERE inventory_lot_id IS NOT NULL;
CREATE INDEX idx_applied_doses_provisional_lot ON app.applied_doses(provisional_lot_id) WHERE provisional_lot_id IS NOT NULL;

-- 3. Frasco abierto: sale del saldo cerrado de una custodia. Preparado para multidosis;
--    en esta etapa solo se abren frascos monodosis, que se agotan en la misma transacción.
CREATE TABLE app.inventory_open_vials (
  id UUID PRIMARY KEY,
  vial_number BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
  institution_id UUID NOT NULL,
  lot_id UUID NOT NULL,
  vaccinator_id UUID NOT NULL,
  custody_id UUID NOT NULL,
  nominal_doses INTEGER NOT NULL CHECK (nominal_doses > 0),
  used_doses INTEGER NOT NULL DEFAULT 0 CHECK (used_doses >= 0),
  discarded_doses INTEGER NOT NULL DEFAULT 0 CHECK (discarded_doses >= 0),
  status TEXT NOT NULL CHECK (status IN ('OPEN', 'EXHAUSTED', 'DISCARDED', 'REVERSED')),
  opened_at TIMESTAMPTZ NOT NULL,
  opened_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  closed_at TIMESTAMPTZ,
  closed_by UUID REFERENCES app.users(id),
  close_note TEXT CHECK (close_note IS NULL OR length(btrim(close_note)) BETWEEN 1 AND 1000),
  CONSTRAINT ck_open_vial_doses CHECK (used_doses + discarded_doses <= nominal_doses),
  CONSTRAINT ck_open_vial_closed CHECK ((status = 'OPEN') = (closed_at IS NULL)),
  CONSTRAINT ck_open_vial_exhausted CHECK (status <> 'EXHAUSTED' OR used_doses + discarded_doses = nominal_doses),
  CONSTRAINT fk_open_vial_custody FOREIGN KEY (institution_id, lot_id, vaccinator_id, custody_id)
    REFERENCES app.inventory_custodies(institution_id, lot_id, vaccinator_id, id),
  CONSTRAINT uq_open_vial_scope UNIQUE (institution_id, lot_id, vaccinator_id, custody_id, id),
  CONSTRAINT uq_open_vial_institution UNIQUE (institution_id, id)
);
-- Un solo frasco abierto por custodia: la selección nunca es ambigua (doc 03).
CREATE UNIQUE INDEX uq_open_vial_one_open ON app.inventory_open_vials(custody_id) WHERE status = 'OPEN';

-- 4. Movimientos de custodia por consumo. assignment_id es opcional solo para ellos:
--    la custodia consolidada no sale de una entrega concreta.
ALTER TABLE app.inventory_custody_movements ALTER COLUMN assignment_id DROP NOT NULL;
ALTER TABLE app.inventory_custody_movements ADD COLUMN open_vial_id UUID;
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT fk_custody_movement_open_vial
  FOREIGN KEY (institution_id, lot_id, vaccinator_id, custody_id, open_vial_id)
  REFERENCES app.inventory_open_vials(institution_id, lot_id, vaccinator_id, custody_id, id);
ALTER TABLE app.inventory_custody_movements DROP CONSTRAINT inventory_custody_movements_kind_check;
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT inventory_custody_movements_kind_check
  CHECK (kind IN ('RECEIPT_IN', 'RETURN_OUT', 'INCIDENT_OUT', 'HISTORICAL_OPENING',
    'ADOPTION_CORRECTION_IN', 'ADOPTION_CORRECTION_OUT', 'CONSUMPTION_OPEN', 'CONSUMPTION_REVERSAL_IN'));
ALTER TABLE app.inventory_custody_movements DROP CONSTRAINT ck_custody_movement_source;
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT ck_custody_movement_source CHECK (
  (kind = 'RECEIPT_IN' AND custody_event_id IS NULL AND adoption_id IS NULL)
  OR (kind IN ('RETURN_OUT', 'INCIDENT_OUT') AND custody_event_id IS NOT NULL
      AND receipt_id IS NULL AND adoption_id IS NULL)
  OR (kind = 'HISTORICAL_OPENING' AND adoption_id IS NOT NULL
      AND receipt_id IS NULL AND custody_event_id IS NULL)
  OR (kind IN ('ADOPTION_CORRECTION_IN', 'ADOPTION_CORRECTION_OUT') AND adoption_id IS NOT NULL
      AND receipt_id IS NULL AND custody_event_id IS NULL AND note IS NOT NULL)
  OR (kind = 'CONSUMPTION_OPEN' AND open_vial_id IS NOT NULL AND vial_count = 1
      AND receipt_id IS NULL AND custody_event_id IS NULL AND adoption_id IS NULL)
  OR (kind = 'CONSUMPTION_REVERSAL_IN' AND open_vial_id IS NOT NULL AND vial_count = 1 AND note IS NOT NULL
      AND receipt_id IS NULL AND custody_event_id IS NULL AND adoption_id IS NULL));
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT ck_custody_movement_assignment
  CHECK (assignment_id IS NOT NULL OR kind IN ('CONSUMPTION_OPEN', 'CONSUMPTION_REVERSAL_IN'));
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT ck_custody_movement_vial
  CHECK (open_vial_id IS NULL OR kind IN ('CONSUMPTION_OPEN', 'CONSUMPTION_REVERSAL_IN'));
-- Un frasco se abre una vez y se revierte a lo sumo una vez.
CREATE UNIQUE INDEX uq_custody_movement_vial_kind ON app.inventory_custody_movements(open_vial_id, kind)
  WHERE open_vial_id IS NOT NULL;

-- 5. Resolución logística de una dosis: exactamente una por dosis posterior a la activación
--    (y la incidencia EXPIRED_LOT, que puede existir también antes). La PK es la idempotencia duradera.
CREATE TABLE app.inventory_dose_resolutions (
  dose_id UUID PRIMARY KEY REFERENCES app.applied_doses(id),
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  vaccinator_id UUID NOT NULL REFERENCES app.users(id),
  vaccine_id UUID NOT NULL REFERENCES app.vaccines(id),
  lot_id UUID,
  custody_id UUID,
  open_vial_id UUID,
  outcome TEXT NOT NULL CHECK (outcome IN ('CONSUMED', 'INCIDENT', 'MULTIDOSE_PENDING')),
  reason TEXT CHECK (reason IN ('LOT_UNRESOLVED', 'NOT_IN_CUSTODY', 'NO_BALANCE', 'CUSTODY_INCOMPLETE',
    'EXPIRED_LOT')),
  declared_note TEXT CHECK (declared_note IS NULL OR length(btrim(declared_note)) BETWEEN 1 AND 500),
  applied_at TIMESTAMPTZ NOT NULL,
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CONSTRAINT fk_dose_resolution_lot FOREIGN KEY (institution_id, lot_id)
    REFERENCES app.inventory_lots(institution_id, id),
  CONSTRAINT fk_dose_resolution_vial FOREIGN KEY (institution_id, lot_id, vaccinator_id, custody_id, open_vial_id)
    REFERENCES app.inventory_open_vials(institution_id, lot_id, vaccinator_id, custody_id, id),
  CONSTRAINT ck_dose_resolution_shape CHECK (
    (outcome = 'CONSUMED' AND reason IS NULL AND open_vial_id IS NOT NULL AND lot_id IS NOT NULL)
    OR (outcome = 'INCIDENT' AND reason IS NOT NULL AND open_vial_id IS NULL)
    OR (outcome = 'MULTIDOSE_PENDING' AND reason IS NULL AND open_vial_id IS NULL AND lot_id IS NOT NULL)),
  CONSTRAINT uq_dose_resolution_scope UNIQUE (institution_id, dose_id)
);
CREATE INDEX idx_dose_resolutions_institution ON app.inventory_dose_resolutions(institution_id, outcome, recorded_at);
CREATE INDEX idx_dose_resolutions_vaccinator ON app.inventory_dose_resolutions(institution_id, vaccinator_id);
CREATE INDEX idx_dose_resolutions_vial ON app.inventory_dose_resolutions(open_vial_id) WHERE open_vial_id IS NOT NULL;

-- 6. Decisiones administrativas sobre una resolución. Inmutables; el estado se deriva.
--    CONSUME_NOW / DOCUMENT cierran una incidencia; REVERSE / KEEP deciden sobre el consumo de una dosis anulada.
CREATE TABLE app.inventory_dose_resolution_actions (
  id UUID PRIMARY KEY,
  institution_id UUID NOT NULL,
  dose_id UUID NOT NULL,
  action TEXT NOT NULL CHECK (action IN ('CONSUME_NOW', 'DOCUMENT', 'REVERSE', 'KEEP')),
  lot_id UUID,
  vaccinator_id UUID,
  custody_id UUID,
  open_vial_id UUID,
  note TEXT NOT NULL CHECK (length(btrim(note)) BETWEEN 1 AND 1000),
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CONSTRAINT fk_resolution_action_dose FOREIGN KEY (institution_id, dose_id)
    REFERENCES app.inventory_dose_resolutions(institution_id, dose_id),
  CONSTRAINT fk_resolution_action_vial FOREIGN KEY (institution_id, lot_id, vaccinator_id, custody_id, open_vial_id)
    REFERENCES app.inventory_open_vials(institution_id, lot_id, vaccinator_id, custody_id, id),
  CONSTRAINT ck_resolution_action_vial CHECK ((action IN ('CONSUME_NOW', 'REVERSE')) = (open_vial_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_resolution_action_closing ON app.inventory_dose_resolution_actions(dose_id)
  WHERE action IN ('CONSUME_NOW', 'DOCUMENT');
CREATE UNIQUE INDEX uq_resolution_action_after_cancel ON app.inventory_dose_resolution_actions(dose_id)
  WHERE action IN ('REVERSE', 'KEEP');
CREATE UNIQUE INDEX uq_resolution_action_vial ON app.inventory_dose_resolution_actions(open_vial_id, action)
  WHERE open_vial_id IS NOT NULL;

CREATE TRIGGER trg_dose_resolutions_immutable
  BEFORE UPDATE OR DELETE ON app.inventory_dose_resolutions
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();
CREATE TRIGGER trg_dose_resolution_actions_immutable
  BEFORE UPDATE OR DELETE ON app.inventory_dose_resolution_actions
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();

ALTER TABLE app.inventory_consumption_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_open_vials ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_dose_resolutions ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_dose_resolution_actions ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.inventory_consumption_settings, app.inventory_open_vials, app.inventory_dose_resolutions,
  app.inventory_dose_resolution_actions FROM PUBLIC, anon, authenticated;
