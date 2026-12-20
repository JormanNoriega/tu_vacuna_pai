-- Esquema minimo H2 del libro de custodia (V46) para pruebas unitarias.
-- No sustituye la migracion: restricciones, inmutabilidad y concurrencia se prueban en PostgreSQL.
ALTER TABLE app.inventory_assignments ADD COLUMN IF NOT EXISTS custody_mode VARCHAR DEFAULT 'LEDGER' NOT NULL;
ALTER TABLE app.inventory_assignments ADD COLUMN IF NOT EXISTS delivery_act_id UUID;
CREATE TABLE app.inventory_custodies (id UUID PRIMARY KEY, institution_id UUID NOT NULL, vaccinator_id UUID NOT NULL,
  lot_id UUID NOT NULL, held_vials INT DEFAULT 0 NOT NULL CHECK (held_vials >= 0),
  created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uq_h2_custody_identity UNIQUE (institution_id, vaccinator_id, lot_id));
CREATE TABLE app.inventory_custody_adoptions (id UUID PRIMARY KEY, institution_id UUID, lot_id UUID,
  vaccinator_id UUID, custody_id UUID, assignment_id UUID UNIQUE, received_vials INT, declared_vials INT,
  adopted_vials INT, note VARCHAR, adopted_by UUID, adopted_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE app.inventory_custody_movements (id UUID PRIMARY KEY, institution_id UUID, lot_id UUID,
  vaccinator_id UUID, custody_id UUID, assignment_id UUID, kind VARCHAR, vial_count INT CHECK (vial_count > 0),
  receipt_id UUID UNIQUE, custody_event_id UUID UNIQUE, adoption_id UUID, note VARCHAR, recorded_by UUID,
  recorded_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP);
