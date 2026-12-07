-- Decisión manual inmutable: conserva declaración y evidencia; no mueve stock.
CREATE TABLE app.clinical_lot_resolutions (
    operation_id uuid PRIMARY KEY,
    provisional_lot_id uuid NOT NULL UNIQUE REFERENCES app.clinical_provisional_lots(id),
    institution_id uuid NOT NULL REFERENCES app.institutions(id),
    lot_id uuid NOT NULL,
    resolved_by uuid NOT NULL REFERENCES app.users(id),
    reason varchar(1000) NOT NULL CHECK (length(btrim(reason)) > 0),
    resolved_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (institution_id, lot_id) REFERENCES app.inventory_lots(institution_id, id)
);
CREATE INDEX idx_clinical_resolution_institution ON app.clinical_lot_resolutions(institution_id, resolved_at);
CREATE INDEX idx_clinical_resolution_lot ON app.clinical_lot_resolutions(institution_id, lot_id);
CREATE INDEX idx_clinical_resolution_actor ON app.clinical_lot_resolutions(resolved_by);
ALTER TABLE app.clinical_lot_resolutions ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.clinical_lot_resolutions FROM PUBLIC, anon, authenticated;

CREATE FUNCTION app.guard_clinical_lot_resolution() RETURNS trigger
LANGUAGE plpgsql SET search_path = app, pg_temp AS $$
BEGIN
    RAISE EXCEPTION 'La resolución clínica es inmutable.';
END;
$$;
REVOKE ALL ON FUNCTION app.guard_clinical_lot_resolution() FROM PUBLIC, anon, authenticated;
CREATE TRIGGER clinical_lot_resolution_immutable
BEFORE UPDATE OR DELETE ON app.clinical_lot_resolutions
FOR EACH ROW EXECUTE FUNCTION app.guard_clinical_lot_resolution();
