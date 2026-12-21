-- Etapa 5 (doc 21): jornadas y territorio.
-- Aditiva. Las atenciones existentes quedan sin jornada: no se deduce por fecha ni por entregas.
-- La jornada no participa en el consumo ni en la custodia.

-- 1. Lugares de cada institución sobre el municipio oficial (DIVIPOLA). El punto es una referencia visual.
CREATE TABLE app.institution_places (
  id UUID PRIMARY KEY,
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  municipality_id UUID NOT NULL REFERENCES app.geo_municipalities(id),
  kind TEXT NOT NULL CHECK (kind IN ('VEREDA', 'CORREGIMIENTO', 'BARRIO', 'PUESTO', 'OTRO')),
  name TEXT NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 120),
  -- Nombre sin tildes, mayúsculas ni espacios repetidos: evita duplicados.
  name_key TEXT NOT NULL CHECK (length(name_key) BETWEEN 1 AND 240),
  official_code TEXT CHECK (official_code IS NULL OR length(btrim(official_code)) BETWEEN 1 AND 30),
  latitude DOUBLE PRECISION CHECK (latitude BETWEEN -90 AND 90),
  longitude DOUBLE PRECISION CHECK (longitude BETWEEN -180 AND 180),
  active BOOLEAN NOT NULL DEFAULT true,
  created_by UUID NOT NULL REFERENCES app.users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  updated_by UUID NOT NULL REFERENCES app.users(id),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CONSTRAINT ck_place_point CHECK ((latitude IS NULL) = (longitude IS NULL)),
  CONSTRAINT uq_place_scope UNIQUE (institution_id, id),
  CONSTRAINT uq_place_name UNIQUE (institution_id, municipality_id, kind, name_key)
);
CREATE INDEX idx_places_municipality ON app.institution_places(municipality_id);

-- 2. Lugares de la jornada y quién los cubre. Al retirar un lugar o una persona se retira su asignación.
ALTER TABLE app.inventory_campaigns ADD COLUMN goal_people INTEGER CHECK (goal_people > 0);

CREATE TABLE app.inventory_campaign_places (
  institution_id UUID NOT NULL,
  campaign_id UUID NOT NULL,
  place_id UUID NOT NULL,
  added_by UUID NOT NULL REFERENCES app.users(id),
  added_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (campaign_id, place_id),
  CONSTRAINT uq_campaign_place_scope UNIQUE (institution_id, campaign_id, place_id),
  CONSTRAINT fk_campaign_place_campaign FOREIGN KEY (institution_id, campaign_id)
    REFERENCES app.inventory_campaigns(institution_id, id),
  CONSTRAINT fk_campaign_place_place FOREIGN KEY (institution_id, place_id)
    REFERENCES app.institution_places(institution_id, id)
);
CREATE INDEX idx_campaign_places_place ON app.inventory_campaign_places(institution_id, place_id);

CREATE TABLE app.inventory_campaign_place_assignments (
  campaign_id UUID NOT NULL,
  place_id UUID NOT NULL,
  vaccinator_id UUID NOT NULL,
  assigned_by UUID NOT NULL REFERENCES app.users(id),
  assigned_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (campaign_id, place_id, vaccinator_id),
  CONSTRAINT fk_place_assignment_place FOREIGN KEY (campaign_id, place_id)
    REFERENCES app.inventory_campaign_places(campaign_id, place_id) ON DELETE CASCADE,
  CONSTRAINT fk_place_assignment_participant FOREIGN KEY (campaign_id, vaccinator_id)
    REFERENCES app.inventory_campaign_participants(campaign_id, vaccinator_id) ON DELETE CASCADE
);
CREATE INDEX idx_place_assignments_participant
  ON app.inventory_campaign_place_assignments(campaign_id, vaccinator_id);

-- 3. Vínculo opcional de la atención. El lugar debe pertenecer a esa jornada y ambos a la institución.
ALTER TABLE app.attentions
  ADD COLUMN campaign_id UUID,
  ADD COLUMN campaign_place_id UUID,
  ADD CONSTRAINT fk_attention_campaign FOREIGN KEY (institution_id, campaign_id)
    REFERENCES app.inventory_campaigns(institution_id, id),
  ADD CONSTRAINT fk_attention_campaign_place FOREIGN KEY (institution_id, campaign_id, campaign_place_id)
    REFERENCES app.inventory_campaign_places(institution_id, campaign_id, place_id),
  ADD CONSTRAINT ck_attention_campaign_place CHECK (campaign_place_id IS NULL OR campaign_id IS NOT NULL);
CREATE INDEX idx_attentions_campaign ON app.attentions(institution_id, campaign_id) WHERE campaign_id IS NOT NULL;

-- 4. Historial. CORRECTION: la cambió un administrador. UNRESOLVED: el teléfono declaró una jornada o un lugar
--    que la institución no tiene; la atención se guardó sin ese vínculo.
CREATE TABLE app.attention_campaign_changes (
  id UUID PRIMARY KEY,
  sequence BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
  attention_id UUID NOT NULL REFERENCES app.attentions(id),
  institution_id UUID NOT NULL REFERENCES app.institutions(id),
  kind TEXT NOT NULL CHECK (kind IN ('CORRECTION', 'UNRESOLVED')),
  previous_campaign_id UUID,
  previous_place_id UUID,
  campaign_id UUID,
  place_id UUID,
  declared_campaign_id UUID,
  declared_place_id UUID,
  note TEXT NOT NULL CHECK (length(btrim(note)) BETWEEN 1 AND 1000),
  recorded_by UUID NOT NULL REFERENCES app.users(id),
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CONSTRAINT fk_campaign_change_previous FOREIGN KEY (institution_id, previous_campaign_id)
    REFERENCES app.inventory_campaigns(institution_id, id),
  CONSTRAINT fk_campaign_change_campaign FOREIGN KEY (institution_id, campaign_id)
    REFERENCES app.inventory_campaigns(institution_id, id),
  CONSTRAINT fk_campaign_change_previous_place FOREIGN KEY (institution_id, previous_place_id)
    REFERENCES app.institution_places(institution_id, id),
  CONSTRAINT fk_campaign_change_place FOREIGN KEY (institution_id, place_id)
    REFERENCES app.institution_places(institution_id, id),
  CONSTRAINT ck_campaign_change_declared CHECK (
    (kind = 'UNRESOLVED') = (declared_campaign_id IS NOT NULL OR declared_place_id IS NOT NULL))
);
CREATE INDEX idx_campaign_changes_attention ON app.attention_campaign_changes(attention_id, sequence);
CREATE INDEX idx_campaign_changes_institution ON app.attention_campaign_changes(institution_id, kind);

CREATE FUNCTION app.guard_campaign_change() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
  RAISE EXCEPTION 'El historial de jornada de una atención no se modifica ni se elimina';
END;
$$;
REVOKE ALL ON FUNCTION app.guard_campaign_change() FROM PUBLIC, anon, authenticated;
CREATE TRIGGER trg_campaign_changes_immutable BEFORE UPDATE OR DELETE ON app.attention_campaign_changes
  FOR EACH ROW EXECUTE FUNCTION app.guard_campaign_change();

ALTER TABLE app.institution_places ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_campaign_places ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.inventory_campaign_place_assignments ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.attention_campaign_changes ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON app.institution_places, app.inventory_campaign_places, app.inventory_campaign_place_assignments,
  app.attention_campaign_changes FROM PUBLIC, anon, authenticated;
