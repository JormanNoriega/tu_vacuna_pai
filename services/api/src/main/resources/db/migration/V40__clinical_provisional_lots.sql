-- Declaraciones clínicas: no crean stock ni movimientos de frascos.
CREATE TABLE app.clinical_provisional_lots (
    id uuid PRIMARY KEY,
    institution_id uuid NOT NULL REFERENCES app.institutions(id),
    vaccine_id uuid NOT NULL REFERENCES app.vaccines(id),
    lot_number varchar(60) NOT NULL CHECK (length(btrim(lot_number)) > 0),
    manufacturer varchar(200) NOT NULL CHECK (length(btrim(manufacturer)) > 0),
    expires_on date NOT NULL,
    declared_by uuid NOT NULL REFERENCES app.users(id),
    declared_at timestamptz NOT NULL DEFAULT now(),
    resolved_lot_id uuid,
    CONSTRAINT fk_provisional_resolved_scope FOREIGN KEY (institution_id, resolved_lot_id)
      REFERENCES app.inventory_lots(institution_id, id)
);
CREATE INDEX idx_clinical_provisional_pending ON app.clinical_provisional_lots
    (institution_id, vaccine_id) WHERE resolved_lot_id IS NULL;
CREATE INDEX idx_clinical_provisional_declared_by ON app.clinical_provisional_lots(declared_by);
CREATE INDEX idx_clinical_provisional_resolved ON app.clinical_provisional_lots(institution_id, resolved_lot_id);
ALTER TABLE app.clinical_provisional_lots ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.clinical_provisional_lots FROM anon, authenticated;
