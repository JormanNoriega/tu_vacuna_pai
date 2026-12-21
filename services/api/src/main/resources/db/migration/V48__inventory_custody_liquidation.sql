-- Etapa 4 (doc 20): liquidación de la custodia por vacunador.
-- Aditiva. No ajusta saldos por sí sola: cada ajuste nace de una liquidación cerrada.

-- 1. Orden del libro. Todo movimiento se inserta con la custodia bloqueada, así que la secuencia ordena
--    sin ambigüedad los movimientos de una misma custodia; la hora no basta con transacciones simultáneas.
ALTER TABLE app.inventory_custody_movements ADD COLUMN sequence BIGINT GENERATED ALWAYS AS IDENTITY;
CREATE UNIQUE INDEX uq_custody_movement_sequence ON app.inventory_custody_movements(custody_id, sequence);

-- 2. Liquidación: el conteo fija el corte (cut_at); se cierra o se anula una sola vez.
CREATE TABLE app.inventory_liquidations (
  id UUID PRIMARY KEY,
  number BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  vaccinator_id UUID NOT NULL REFERENCES app.users(id),
  previous_id UUID,
  campaign_id UUID,
  status TEXT NOT NULL CHECK (status IN ('COUNTED', 'CLOSED', 'CANCELLED')),
  cut_at TIMESTAMPTZ NOT NULL,
  counted_by UUID NOT NULL REFERENCES app.users(id),
  count_note TEXT CHECK (count_note IS NULL OR length(btrim(count_note)) BETWEEN 1 AND 1000),
  finished_by UUID REFERENCES app.users(id),
  finished_at TIMESTAMPTZ,
  finish_note TEXT CHECK (finish_note IS NULL OR length(btrim(finish_note)) BETWEEN 1 AND 1000),
  CONSTRAINT uq_liquidation_scope UNIQUE (institution_id, vaccinator_id, id),
  CONSTRAINT fk_liquidation_previous FOREIGN KEY (institution_id, vaccinator_id, previous_id)
    REFERENCES app.inventory_liquidations(institution_id, vaccinator_id, id),
  CONSTRAINT fk_liquidation_campaign FOREIGN KEY (institution_id, campaign_id)
    REFERENCES app.inventory_campaigns(institution_id, id),
  -- Un conteo presencial (lo registra otra persona) necesita explicación.
  CONSTRAINT ck_liquidation_presential CHECK (counted_by = vaccinator_id OR count_note IS NOT NULL),
  CONSTRAINT ck_liquidation_finish CHECK (
    (status = 'COUNTED' AND finished_by IS NULL AND finished_at IS NULL AND finish_note IS NULL)
    OR (status = 'CLOSED' AND finished_by IS NOT NULL AND finished_at IS NOT NULL)
    OR (status = 'CANCELLED' AND finished_by IS NOT NULL AND finished_at IS NOT NULL AND finish_note IS NOT NULL))
);
CREATE UNIQUE INDEX uq_liquidation_one_open ON app.inventory_liquidations(institution_id, vaccinator_id)
  WHERE status = 'COUNTED';
-- Períodos encadenados: cada liquidación cerrada tiene a lo sumo una sucesora y solo hay una primera.
CREATE UNIQUE INDEX uq_liquidation_chain ON app.inventory_liquidations(previous_id)
  WHERE status = 'CLOSED' AND previous_id IS NOT NULL;
CREATE UNIQUE INDEX uq_liquidation_first ON app.inventory_liquidations(institution_id, vaccinator_id)
  WHERE status = 'CLOSED' AND previous_id IS NULL;
CREATE INDEX idx_liquidations_campaign ON app.inventory_liquidations(institution_id, campaign_id)
  WHERE campaign_id IS NOT NULL;

-- 3. Una línea por custodia. expected_at_cut es el saldo del libro en el corte; cut_sequence, su último movimiento.
--    En multidosis (consumo diferido) lo contado es evidencia: sin diferencia ni ajuste.
CREATE TABLE app.inventory_liquidation_lines (
  liquidation_id UUID NOT NULL,
  custody_id UUID NOT NULL,
  institution_id UUID NOT NULL,
  vaccinator_id UUID NOT NULL,
  lot_id UUID NOT NULL,
  multidose BOOLEAN NOT NULL,
  opening_vials INTEGER NOT NULL CHECK (opening_vials >= 0),
  cut_sequence BIGINT NOT NULL CHECK (cut_sequence >= 0),
  expected_at_cut INTEGER NOT NULL CHECK (expected_at_cut >= 0),
  counted_vials INTEGER NOT NULL CHECK (counted_vials >= 0),
  open_vials INTEGER NOT NULL DEFAULT 0 CHECK (open_vials >= 0),
  exhausted_vials INTEGER NOT NULL DEFAULT 0 CHECK (exhausted_vials >= 0),
  discarded_vials INTEGER NOT NULL DEFAULT 0 CHECK (discarded_vials >= 0),
  discarded_doses INTEGER NOT NULL DEFAULT 0 CHECK (discarded_doses >= 0),
  returns_in_transit INTEGER NOT NULL DEFAULT 0 CHECK (returns_in_transit >= 0),
  to_receive INTEGER NOT NULL DEFAULT 0 CHECK (to_receive >= 0),
  PRIMARY KEY (liquidation_id, custody_id),
  CONSTRAINT fk_liquidation_line_header FOREIGN KEY (institution_id, vaccinator_id, liquidation_id)
    REFERENCES app.inventory_liquidations(institution_id, vaccinator_id, id),
  CONSTRAINT fk_liquidation_line_custody FOREIGN KEY (institution_id, lot_id, vaccinator_id, custody_id)
    REFERENCES app.inventory_custodies(institution_id, lot_id, vaccinator_id, id),
  CONSTRAINT ck_liquidation_line_monodose CHECK (multidose
    OR (open_vials = 0 AND exhausted_vials = 0 AND discarded_vials = 0 AND discarded_doses = 0))
);
CREATE INDEX idx_liquidation_lines_custody ON app.inventory_liquidation_lines(custody_id);

-- 4. Ajustes: partes explicadas de una diferencia. signed_vials < 0 = faltante.
CREATE TABLE app.inventory_liquidation_adjustments (
  id UUID PRIMARY KEY,
  liquidation_id UUID NOT NULL,
  custody_id UUID NOT NULL,
  reason TEXT NOT NULL CHECK (reason IN ('BROKEN', 'LOST', 'COLD_CHAIN', 'REGISTRATION_ERROR', 'UNEXPLAINED')),
  signed_vials INTEGER NOT NULL CHECK (signed_vials <> 0),
  note TEXT NOT NULL CHECK (length(btrim(note)) BETWEEN 1 AND 1000),
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CONSTRAINT fk_liquidation_adjustment_line FOREIGN KEY (liquidation_id, custody_id)
    REFERENCES app.inventory_liquidation_lines(liquidation_id, custody_id),
  CONSTRAINT uq_liquidation_adjustment_custody UNIQUE (custody_id, id),
  CONSTRAINT ck_liquidation_adjustment_sign CHECK (signed_vials < 0 OR reason IN ('REGISTRATION_ERROR', 'UNEXPLAINED'))
);
CREATE INDEX idx_liquidation_adjustments_line ON app.inventory_liquidation_adjustments(liquidation_id, custody_id);

-- Explicación posterior de un ajuste «sin explicar». No modifica el acta ni las existencias.
CREATE TABLE app.inventory_adjustment_explanations (
  id UUID PRIMARY KEY,
  adjustment_id UUID NOT NULL UNIQUE REFERENCES app.inventory_liquidation_adjustments(id),
  reason TEXT NOT NULL CHECK (reason IN ('BROKEN', 'LOST', 'COLD_CHAIN', 'REGISTRATION_ERROR')),
  note TEXT NOT NULL CHECK (length(btrim(note)) BETWEEN 1 AND 1000),
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

-- 5. Movimientos de ajuste en el libro de custodia.
ALTER TABLE app.inventory_custody_movements ADD COLUMN adjustment_id UUID UNIQUE;
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT fk_custody_movement_adjustment
  FOREIGN KEY (custody_id, adjustment_id) REFERENCES app.inventory_liquidation_adjustments(custody_id, id);
ALTER TABLE app.inventory_custody_movements DROP CONSTRAINT inventory_custody_movements_kind_check;
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT inventory_custody_movements_kind_check
  CHECK (kind IN ('RECEIPT_IN', 'RETURN_OUT', 'INCIDENT_OUT', 'HISTORICAL_OPENING',
    'ADOPTION_CORRECTION_IN', 'ADOPTION_CORRECTION_OUT', 'CONSUMPTION_OPEN', 'CONSUMPTION_REVERSAL_IN',
    'CUSTODY_ADJUSTMENT_IN', 'CUSTODY_ADJUSTMENT_OUT'));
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
      AND receipt_id IS NULL AND custody_event_id IS NULL AND adoption_id IS NULL)
  OR (kind IN ('CUSTODY_ADJUSTMENT_IN', 'CUSTODY_ADJUSTMENT_OUT') AND adjustment_id IS NOT NULL AND note IS NOT NULL
      AND receipt_id IS NULL AND custody_event_id IS NULL AND adoption_id IS NULL));
ALTER TABLE app.inventory_custody_movements DROP CONSTRAINT ck_custody_movement_assignment;
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT ck_custody_movement_assignment
  CHECK (assignment_id IS NOT NULL OR kind IN ('CONSUMPTION_OPEN', 'CONSUMPTION_REVERSAL_IN',
    'CUSTODY_ADJUSTMENT_IN', 'CUSTODY_ADJUSTMENT_OUT'));
ALTER TABLE app.inventory_custody_movements ADD CONSTRAINT ck_custody_movement_adjustment
  CHECK ((adjustment_id IS NOT NULL) = (kind IN ('CUSTODY_ADJUSTMENT_IN', 'CUSTODY_ADJUSTMENT_OUT')));

-- 6. Pertenencia, fijada al cerrar: cada movimiento y cada dosis entran en un solo período.
CREATE TABLE app.inventory_liquidation_movements (
  movement_id UUID PRIMARY KEY REFERENCES app.inventory_custody_movements(id),
  liquidation_id UUID NOT NULL,
  custody_id UUID NOT NULL,
  CONSTRAINT fk_liquidation_movement_line FOREIGN KEY (liquidation_id, custody_id)
    REFERENCES app.inventory_liquidation_lines(liquidation_id, custody_id)
);
CREATE INDEX idx_liquidation_movements_line ON app.inventory_liquidation_movements(liquidation_id, custody_id);

-- category queda congelada: anular una dosis después no cambia un acta cerrada.
CREATE TABLE app.inventory_liquidation_doses (
  dose_id UUID PRIMARY KEY REFERENCES app.applied_doses(id),
  liquidation_id UUID NOT NULL REFERENCES app.inventory_liquidations(id),
  lot_id UUID REFERENCES app.inventory_lots(id),
  category TEXT NOT NULL CHECK (category IN ('CONSUMED', 'DOCUMENTED', 'MULTIDOSE_PENDING', 'CANCELLED'))
);
CREATE INDEX idx_liquidation_doses_liquidation ON app.inventory_liquidation_doses(liquidation_id);

-- 7. Dosis aplicada antes de un corte ya cerrado: no descuenta sola, porque el cierre ya igualó el libro a lo
--    contado. liquidation_id la enlaza con ese cierre.
ALTER TABLE app.inventory_dose_resolutions ADD COLUMN liquidation_id UUID REFERENCES app.inventory_liquidations(id);
ALTER TABLE app.inventory_dose_resolutions DROP CONSTRAINT inventory_dose_resolutions_reason_check;
ALTER TABLE app.inventory_dose_resolutions ADD CONSTRAINT inventory_dose_resolutions_reason_check
  CHECK (reason IN ('LOT_UNRESOLVED', 'NOT_IN_CUSTODY', 'NO_BALANCE', 'CUSTODY_INCOMPLETE', 'EXPIRED_LOT',
    'AFTER_LIQUIDATION'));
ALTER TABLE app.inventory_dose_resolutions ADD CONSTRAINT ck_dose_resolution_liquidation
  CHECK ((liquidation_id IS NOT NULL) = (reason IS NOT NULL AND reason = 'AFTER_LIQUIDATION'));
CREATE INDEX idx_dose_resolutions_liquidation ON app.inventory_dose_resolutions(liquidation_id)
  WHERE liquidation_id IS NOT NULL;

-- 8. Inmutabilidad. La cabecera solo pasa de COUNTED a CLOSED o CANCELLED.
CREATE FUNCTION app.guard_liquidation() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'La liquidación no se elimina; anúlala con un motivo';
  END IF;
  IF OLD.status <> 'COUNTED' OR NEW.status = 'COUNTED'
     OR (to_jsonb(NEW) - ARRAY['status', 'finished_by', 'finished_at', 'finish_note'])
        IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'finished_by', 'finished_at', 'finish_note']) THEN
    RAISE EXCEPTION 'La liquidación terminada es inmutable; registra una nueva';
  END IF;
  RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION app.guard_liquidation() FROM PUBLIC, anon, authenticated;
CREATE TRIGGER trg_liquidations_guard BEFORE UPDATE OR DELETE ON app.inventory_liquidations
  FOR EACH ROW EXECUTE FUNCTION app.guard_liquidation();
CREATE TRIGGER trg_liquidation_lines_immutable BEFORE UPDATE OR DELETE ON app.inventory_liquidation_lines
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();
CREATE TRIGGER trg_liquidation_adjustments_immutable BEFORE UPDATE OR DELETE ON app.inventory_liquidation_adjustments
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();
CREATE TRIGGER trg_adjustment_explanations_immutable BEFORE UPDATE OR DELETE ON app.inventory_adjustment_explanations
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();
CREATE TRIGGER trg_liquidation_movements_immutable BEFORE UPDATE OR DELETE ON app.inventory_liquidation_movements
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();
CREATE TRIGGER trg_liquidation_doses_immutable BEFORE UPDATE OR DELETE ON app.inventory_liquidation_doses
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();

ALTER TABLE app.inventory_liquidations ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_liquidation_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_liquidation_adjustments ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_adjustment_explanations ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_liquidation_movements ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_liquidation_doses ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.inventory_liquidations, app.inventory_liquidation_lines, app.inventory_liquidation_adjustments,
  app.inventory_adjustment_explanations, app.inventory_liquidation_movements, app.inventory_liquidation_doses
  FROM PUBLIC, anon, authenticated;
