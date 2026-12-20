-- Etapa 2 (doc 18): custodia consolidada por vacunador y lote.
-- Aditiva: recepciones, novedades, conciliacion y evidencia V39 no se reescriben.
-- No hay backfill de saldos: la historia anterior se adopta de forma explicita.

-- 1. Modo de custodia de cada entrega. HISTORICAL = ya tenia recepciones o novedades
--    antes de esta etapa; su residuo solo entra a la custodia mediante una adopcion.
ALTER TABLE app.inventory_assignments ADD COLUMN custody_mode TEXT NOT NULL DEFAULT 'LEDGER'
  CHECK (custody_mode IN ('LEDGER', 'HISTORICAL'));
UPDATE app.inventory_assignments a SET custody_mode = 'HISTORICAL'
  WHERE a.received_vials > 0
     OR EXISTS (SELECT 1 FROM app.inventory_receipts r WHERE r.assignment_id = a.id)
     OR EXISTS (SELECT 1 FROM app.inventory_custody_events e WHERE e.assignment_id = a.id);
ALTER TABLE app.inventory_assignments ADD CONSTRAINT uq_assignment_custody_scope
  UNIQUE (institution_id, lot_id, vaccinator_id, id);

CREATE FUNCTION app.guard_assignment_custody_mode() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
  IF NEW.custody_mode IS DISTINCT FROM OLD.custody_mode THEN
    RAISE EXCEPTION 'El modo de custodia de una entrega no se modifica';
  END IF;
  RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION app.guard_assignment_custody_mode() FROM PUBLIC, anon, authenticated;
CREATE TRIGGER trg_assignment_custody_mode
  BEFORE UPDATE OF custody_mode ON app.inventory_assignments
  FOR EACH ROW EXECUTE FUNCTION app.guard_assignment_custody_mode();

-- 2. Acta de entrega: agrupa los despachos de varios lotes a un vacunador.
CREATE TABLE app.inventory_delivery_acts (
  id UUID PRIMARY KEY,
  act_number BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  vaccinator_id UUID NOT NULL REFERENCES app.users(id),
  campaign_id UUID REFERENCES app.inventory_campaigns(id),
  note TEXT NOT NULL CHECK (length(btrim(note)) BETWEEN 1 AND 1000),
  delivered_at TIMESTAMPTZ NOT NULL,
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT uq_delivery_act_scope UNIQUE (institution_id, id)
);
ALTER TABLE app.inventory_assignments ADD COLUMN delivery_act_id UUID;
ALTER TABLE app.inventory_assignments ADD CONSTRAINT fk_assignment_delivery_act
  FOREIGN KEY (institution_id, delivery_act_id) REFERENCES app.inventory_delivery_acts(institution_id, id);
CREATE UNIQUE INDEX uq_delivery_act_lot ON app.inventory_assignments(delivery_act_id, lot_id)
  WHERE delivery_act_id IS NOT NULL;

-- 3. Custodia: identidad institucion x vacunador x lote y saldo en frascos cerrados.
CREATE TABLE app.inventory_custodies (
  id UUID PRIMARY KEY,
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  vaccinator_id UUID NOT NULL REFERENCES app.users(id),
  lot_id UUID NOT NULL,
  held_vials INTEGER NOT NULL DEFAULT 0 CHECK (held_vials >= 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT fk_custody_lot FOREIGN KEY (institution_id, lot_id)
    REFERENCES app.inventory_lots(institution_id, id),
  CONSTRAINT uq_custody_identity UNIQUE (institution_id, vaccinator_id, lot_id),
  CONSTRAINT uq_custody_scope UNIQUE (institution_id, lot_id, vaccinator_id, id)
);

-- 4. Adopcion explicita del residuo de una entrega historica. Una por entrega, inmutable.
CREATE TABLE app.inventory_custody_adoptions (
  id UUID PRIMARY KEY,
  institution_id UUID NOT NULL,
  lot_id UUID NOT NULL,
  vaccinator_id UUID NOT NULL,
  custody_id UUID NOT NULL,
  assignment_id UUID NOT NULL UNIQUE,
  received_vials INTEGER NOT NULL CHECK (received_vials >= 0),
  declared_vials INTEGER NOT NULL CHECK (declared_vials >= 0),
  adopted_vials INTEGER NOT NULL CHECK (adopted_vials >= 0),
  note TEXT CHECK (note IS NULL OR length(btrim(note)) BETWEEN 1 AND 1000),
  adopted_by UUID NOT NULL REFERENCES app.users(id),
  adopted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT fk_adoption_custody FOREIGN KEY (institution_id, lot_id, vaccinator_id, custody_id)
    REFERENCES app.inventory_custodies(institution_id, lot_id, vaccinator_id, id),
  CONSTRAINT fk_adoption_assignment FOREIGN KEY (institution_id, lot_id, vaccinator_id, assignment_id)
    REFERENCES app.inventory_assignments(institution_id, lot_id, vaccinator_id, id),
  CONSTRAINT ck_adoption_residue CHECK (declared_vials <= received_vials
    AND adopted_vials <= received_vials - declared_vials),
  CONSTRAINT ck_adoption_explained CHECK (adopted_vials = received_vials - declared_vials OR note IS NOT NULL),
  CONSTRAINT uq_adoption_scope UNIQUE (institution_id, id)
);

-- 5. Libro de custodia. Cada movimiento identifica su fuente; ninguna fuente se cuenta dos veces.
CREATE TABLE app.inventory_custody_movements (
  id UUID PRIMARY KEY,
  institution_id UUID NOT NULL,
  lot_id UUID NOT NULL,
  vaccinator_id UUID NOT NULL,
  custody_id UUID NOT NULL,
  assignment_id UUID NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('RECEIPT_IN', 'RETURN_OUT', 'INCIDENT_OUT',
    'HISTORICAL_OPENING', 'ADOPTION_CORRECTION_IN', 'ADOPTION_CORRECTION_OUT')),
  vial_count INTEGER NOT NULL CHECK (vial_count > 0),
  receipt_id UUID UNIQUE REFERENCES app.inventory_receipts(id),
  custody_event_id UUID UNIQUE REFERENCES app.inventory_custody_events(id),
  adoption_id UUID,
  note TEXT CHECK (note IS NULL OR length(btrim(note)) BETWEEN 1 AND 1000),
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CONSTRAINT fk_custody_movement_custody FOREIGN KEY (institution_id, lot_id, vaccinator_id, custody_id)
    REFERENCES app.inventory_custodies(institution_id, lot_id, vaccinator_id, id),
  CONSTRAINT fk_custody_movement_assignment FOREIGN KEY (institution_id, lot_id, vaccinator_id, assignment_id)
    REFERENCES app.inventory_assignments(institution_id, lot_id, vaccinator_id, id),
  CONSTRAINT fk_custody_movement_adoption FOREIGN KEY (institution_id, adoption_id)
    REFERENCES app.inventory_custody_adoptions(institution_id, id),
  CONSTRAINT ck_custody_movement_source CHECK (
    (kind = 'RECEIPT_IN' AND custody_event_id IS NULL AND adoption_id IS NULL)
    OR (kind IN ('RETURN_OUT', 'INCIDENT_OUT') AND custody_event_id IS NOT NULL
        AND receipt_id IS NULL AND adoption_id IS NULL)
    OR (kind = 'HISTORICAL_OPENING' AND adoption_id IS NOT NULL
        AND receipt_id IS NULL AND custody_event_id IS NULL)
    OR (kind IN ('ADOPTION_CORRECTION_IN', 'ADOPTION_CORRECTION_OUT') AND adoption_id IS NOT NULL
        AND receipt_id IS NULL AND custody_event_id IS NULL AND note IS NOT NULL))
);
-- Recepcion completa del endpoint anterior: sin fila de recepcion, una sola por entrega.
CREATE UNIQUE INDEX uq_custody_movement_legacy_receipt ON app.inventory_custody_movements(assignment_id)
  WHERE kind = 'RECEIPT_IN' AND receipt_id IS NULL;
CREATE UNIQUE INDEX uq_custody_movement_opening ON app.inventory_custody_movements(adoption_id)
  WHERE kind = 'HISTORICAL_OPENING';
CREATE INDEX idx_custody_movements_custody ON app.inventory_custody_movements(custody_id, recorded_at);
CREATE INDEX idx_custody_movements_assignment ON app.inventory_custody_movements(assignment_id);

-- 6. Identidades de custodia para la historia existente, sin saldo (held_vials = 0).
INSERT INTO app.inventory_custodies (id, institution_id, vaccinator_id, lot_id)
SELECT gen_random_uuid(), institution_id, vaccinator_id, lot_id
FROM (SELECT DISTINCT institution_id, vaccinator_id, lot_id FROM app.inventory_assignments) s;

-- 7. Libro y adopciones inmutables: una correccion es un movimiento nuevo.
CREATE FUNCTION app.guard_custody_ledger() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
  RAISE EXCEPTION 'El libro de custodia es inmutable; registra un movimiento correctivo';
END;
$$;
REVOKE ALL ON FUNCTION app.guard_custody_ledger() FROM PUBLIC, anon, authenticated;
CREATE TRIGGER trg_custody_movements_immutable
  BEFORE UPDATE OR DELETE ON app.inventory_custody_movements
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();
CREATE TRIGGER trg_custody_adoptions_immutable
  BEFORE UPDATE OR DELETE ON app.inventory_custody_adoptions
  FOR EACH ROW EXECUTE FUNCTION app.guard_custody_ledger();

ALTER TABLE app.inventory_delivery_acts ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_custodies ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_custody_adoptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_custody_movements ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.inventory_delivery_acts, app.inventory_custodies, app.inventory_custody_adoptions,
  app.inventory_custody_movements FROM PUBLIC, anon, authenticated;
