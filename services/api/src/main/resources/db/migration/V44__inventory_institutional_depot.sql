-- Etapa 1: deposito institucional (docs/trazabilidad-biologicos/17).
-- Todo es aditivo y sin backfill: los movimientos existentes conservan su significado
-- y las devoluciones ya confirmadas en cuarentena se incorporan solo de forma explicita.

-- Ingreso documentado: agrupa las entradas recibidas en un mismo acto.
CREATE TABLE app.inventory_intakes (
  id UUID PRIMARY KEY,
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  source TEXT NOT NULL CHECK (source IN
    ('SECRETARIA_SALUD', 'MINISTERIO', 'COMPRA', 'TRASLADO', 'DONACION', 'OTRO')),
  supplier TEXT NOT NULL CHECK (length(btrim(supplier)) BETWEEN 1 AND 200),
  document_number TEXT CHECK (document_number IS NULL OR length(btrim(document_number)) BETWEEN 1 AND 100),
  received_at TIMESTAMPTZ NOT NULL,
  arrival_temperature NUMERIC(4, 1) CHECK (arrival_temperature BETWEEN -50 AND 60),
  temperature_decision TEXT CHECK (temperature_decision IN ('ACCEPTED', 'QUARANTINED')),
  note TEXT CHECK (note IS NULL OR length(btrim(note)) BETWEEN 1 AND 1000),
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT uq_inventory_intake_scope UNIQUE (institution_id, id),
  -- Aceptar una llegada fuera de rango exige dejar la justificacion.
  CONSTRAINT ck_inventory_intake_accepted_note CHECK (
    temperature_decision IS DISTINCT FROM 'ACCEPTED' OR note IS NOT NULL)
);
CREATE INDEX idx_inventory_intakes_scope ON app.inventory_intakes(institution_id, received_at DESC);
CREATE INDEX idx_inventory_intakes_recorded_by ON app.inventory_intakes(recorded_by);

-- Conteo fisico: cabecera y lineas. Las lineas guardan el saldo esperado en el
-- momento de contar para detectar movimientos posteriores antes de ajustar.
CREATE TABLE app.inventory_counts (
  id UUID PRIMARY KEY,
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  vaccine_id UUID REFERENCES app.vaccines(id),
  status TEXT NOT NULL CHECK (status IN ('OPEN', 'CLOSED', 'CANCELLED')),
  note TEXT CHECK (note IS NULL OR length(btrim(note)) BETWEEN 1 AND 1000),
  started_by UUID NOT NULL REFERENCES app.users(id),
  started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  finished_by UUID REFERENCES app.users(id),
  finished_at TIMESTAMPTZ,
  CONSTRAINT uq_inventory_count_scope UNIQUE (institution_id, id),
  CONSTRAINT ck_inventory_count_finish CHECK (
    (status = 'OPEN' AND finished_by IS NULL AND finished_at IS NULL)
    OR (status <> 'OPEN' AND finished_by IS NOT NULL AND finished_at IS NOT NULL))
);
-- Un solo conteo abierto por institucion.
CREATE UNIQUE INDEX uq_inventory_count_open ON app.inventory_counts(institution_id) WHERE status = 'OPEN';
CREATE INDEX idx_inventory_counts_started_by ON app.inventory_counts(started_by);
CREATE INDEX idx_inventory_counts_finished_by ON app.inventory_counts(finished_by);
CREATE INDEX idx_inventory_counts_vaccine ON app.inventory_counts(vaccine_id);

CREATE TABLE app.inventory_count_lines (
  institution_id UUID NOT NULL,
  count_id UUID NOT NULL,
  lot_id UUID NOT NULL,
  expected_available INTEGER CHECK (expected_available >= 0),
  expected_quarantined INTEGER CHECK (expected_quarantined >= 0),
  counted_available INTEGER CHECK (counted_available >= 0),
  counted_quarantined INTEGER CHECK (counted_quarantined >= 0),
  counted_by UUID REFERENCES app.users(id),
  counted_at TIMESTAMPTZ,
  PRIMARY KEY (count_id, lot_id),
  CONSTRAINT fk_count_line_count FOREIGN KEY (institution_id, count_id)
    REFERENCES app.inventory_counts(institution_id, id),
  CONSTRAINT fk_count_line_lot FOREIGN KEY (institution_id, lot_id)
    REFERENCES app.inventory_lots(institution_id, id),
  CONSTRAINT ck_count_line_counted CHECK (
    (counted_available IS NULL AND counted_quarantined IS NULL AND counted_by IS NULL
      AND counted_at IS NULL AND expected_available IS NULL AND expected_quarantined IS NULL)
    OR (counted_available IS NOT NULL AND counted_quarantined IS NOT NULL AND counted_by IS NOT NULL
      AND counted_at IS NOT NULL AND expected_available IS NOT NULL AND expected_quarantined IS NOT NULL))
);
CREATE INDEX idx_inventory_count_lines_lot ON app.inventory_count_lines(institution_id, lot_id);
CREATE INDEX idx_inventory_count_lines_counted_by ON app.inventory_count_lines(counted_by);

-- Segundo saldo del lote: frascos retenidos que no se pueden despachar.
ALTER TABLE app.inventory_lots
  ADD COLUMN quarantined_vials INTEGER NOT NULL DEFAULT 0 CHECK (quarantined_vials >= 0);

-- Saldo que afecta el movimiento. Las transferencias entre saldos tienen efecto fijo
-- (QUARANTINE_IN: disponible -> cuarentena; QUARANTINE_RELEASE: cuarentena -> disponible;
-- QUARANTINE_RETURN: devolucion confirmada -> cuarentena) y se registran como AVAILABLE.
ALTER TABLE app.inventory_movements
  ADD COLUMN balance TEXT NOT NULL DEFAULT 'AVAILABLE' CHECK (balance IN ('AVAILABLE', 'QUARANTINE')),
  ADD COLUMN reason TEXT,
  ADD COLUMN evidence TEXT CHECK (evidence IS NULL OR length(btrim(evidence)) BETWEEN 1 AND 500),
  ADD COLUMN intake_id UUID,
  ADD COLUMN count_id UUID,
  ADD COLUMN custody_event_id UUID UNIQUE REFERENCES app.inventory_custody_events(id),
  ADD CONSTRAINT fk_movement_intake_scope FOREIGN KEY (institution_id, intake_id)
    REFERENCES app.inventory_intakes(institution_id, id),
  ADD CONSTRAINT fk_movement_count_scope FOREIGN KEY (institution_id, count_id)
    REFERENCES app.inventory_counts(institution_id, id);
CREATE INDEX idx_inventory_movements_intake ON app.inventory_movements(institution_id, intake_id)
  WHERE intake_id IS NOT NULL;
CREATE INDEX idx_inventory_movements_count ON app.inventory_movements(institution_id, count_id)
  WHERE count_id IS NOT NULL;

ALTER TABLE app.inventory_movements DROP CONSTRAINT ck_inventory_movement_kind;
ALTER TABLE app.inventory_movements ADD CONSTRAINT ck_inventory_movement_kind CHECK (kind IN (
  'ENTRY', 'DISPATCH', 'RETURN', 'DEPOT_CORRECTION', 'WRITE_OFF', 'QUARANTINE_IN',
  'QUARANTINE_RELEASE', 'QUARANTINE_RETURN', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT'));

ALTER TABLE app.inventory_movements DROP CONSTRAINT ck_inventory_movement_assignment;
ALTER TABLE app.inventory_movements ADD CONSTRAINT ck_inventory_movement_assignment CHECK (
  (kind IN ('DISPATCH', 'RETURN', 'DEPOT_CORRECTION', 'QUARANTINE_RETURN') AND assignment_id IS NOT NULL)
  OR (kind NOT IN ('DISPATCH', 'RETURN', 'DEPOT_CORRECTION', 'QUARANTINE_RETURN') AND assignment_id IS NULL));

ALTER TABLE app.inventory_movements ADD CONSTRAINT ck_inventory_movement_balance CHECK (
  balance = 'AVAILABLE' OR kind IN ('ENTRY', 'WRITE_OFF', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT'));

ALTER TABLE app.inventory_movements ADD CONSTRAINT ck_inventory_movement_reason CHECK (
  (kind = 'WRITE_OFF' AND reason IN ('EXPIRED', 'BROKEN', 'COLD_CHAIN', 'LOST', 'OTHER'))
  OR (kind = 'QUARANTINE_IN' AND reason IN ('COLD_CHAIN', 'DAMAGE', 'QUALITY_ALERT', 'OTHER'))
  OR (kind IN ('ADJUSTMENT_IN', 'ADJUSTMENT_OUT')
    AND reason IN ('RECORDING_ERROR', 'UNRECORDED_LOSS', 'UNRECORDED_ENTRY', 'OTHER'))
  OR (kind NOT IN ('WRITE_OFF', 'QUARANTINE_IN', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT') AND reason IS NULL));

-- Liberar de cuarentena exige soporte; las referencias solo aplican a su tipo.
ALTER TABLE app.inventory_movements ADD CONSTRAINT ck_inventory_movement_links CHECK (
  (kind <> 'QUARANTINE_RELEASE' OR evidence IS NOT NULL)
  AND (intake_id IS NULL OR kind = 'ENTRY')
  AND (count_id IS NULL OR kind IN ('ADJUSTMENT_IN', 'ADJUSTMENT_OUT'))
  AND ((kind = 'QUARANTINE_RETURN') = (custody_event_id IS NOT NULL)));

ALTER TABLE app.inventory_intakes ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_counts ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_count_lines ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.inventory_intakes, app.inventory_counts, app.inventory_count_lines
  FROM PUBLIC, anon, authenticated;
