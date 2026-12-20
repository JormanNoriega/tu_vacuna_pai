-- Normaliza patient_demographics.gender a los codigos del catalogo de referencia
-- `gender` (MASCULINO, FEMENINO, TRANSGENERO, INDETERMINADO). Algunos registros se
-- guardaron con el vocabulario en ingles del endpoint de edicion (MALE, FEMALE,
-- OTHER, TRANSGENDER, INDETERMINATE). OTHER se trata como TRANSGENERO, igual que la
-- app movil lo mostraba. Valores no reconocidos se conservan para revision manual.
UPDATE app.patient_demographics
SET gender = CASE upper(btrim(gender))
    WHEN 'MALE' THEN 'MASCULINO'
    WHEN 'FEMALE' THEN 'FEMENINO'
    WHEN 'TRANSGENDER' THEN 'TRANSGENERO'
    WHEN 'OTHER' THEN 'TRANSGENERO'
    WHEN 'INDETERMINATE' THEN 'INDETERMINADO'
    ELSE upper(btrim(gender))
  END
WHERE gender IS NOT NULL AND btrim(gender) <> '';

UPDATE app.patient_demographics SET gender = NULL WHERE gender IS NOT NULL AND btrim(gender) = '';
