-- Verificacion de solo lectura del consumo de dosis (doc 19). Debe devolver cero filas.
-- Complementa custody_ledger_check.sql (saldo = libro), que ya incluye los movimientos de consumo.
-- 1) Toda dosis aplicada desde la activacion tiene exactamente una resolucion (la PK impide mas de una).
-- 2) Antes de la activacion solo existe la incidencia EXPIRED_LOT.
-- 3) Cada frasco abierto tiene un CONSUMPTION_OPEN; uno revertido, ademas un CONSUMPTION_REVERSAL_IN.
-- 4) used_doses de cada frasco = consumos que lo referencian y no fueron revertidos.
-- 5) Ningun lote multidosis abrio frascos; MULTIDOSE_PENDING solo para multidosis.
-- 6) Resoluciones y decisiones coherentes con la dosis (vacunador = profesional, vacuna, lote).
WITH vial_uses AS (
  SELECT v.id, v.status, v.used_doses, v.nominal_doses,
    (SELECT COUNT(*) FROM app.inventory_dose_resolutions r WHERE r.open_vial_id = v.id)
      + (SELECT COUNT(*) FROM app.inventory_dose_resolution_actions a
          WHERE a.open_vial_id = v.id AND a.action = 'CONSUME_NOW') AS consumers,
    (SELECT COUNT(*) FROM app.inventory_custody_movements m WHERE m.open_vial_id = v.id
      AND m.kind = 'CONSUMPTION_OPEN') AS openings,
    (SELECT COUNT(*) FROM app.inventory_custody_movements m WHERE m.open_vial_id = v.id
      AND m.kind = 'CONSUMPTION_REVERSAL_IN') AS reversals
  FROM app.inventory_open_vials v)
SELECT 'DOSE_WITHOUT_RESOLUTION' AS problem, d.id AS subject, 0 AS actual, 1 AS expected
FROM app.applied_doses d
JOIN app.attentions t ON t.id = d.attention_id
JOIN app.inventory_consumption_settings s ON s.institution_id = t.institution_id
WHERE d.application_date >= s.enabled_at
  AND NOT EXISTS (SELECT 1 FROM app.inventory_dose_resolutions r WHERE r.dose_id = d.id)
UNION ALL
SELECT 'RESOLUTION_BEFORE_ACTIVATION', r.dose_id, 1, 0
FROM app.inventory_dose_resolutions r
LEFT JOIN app.inventory_consumption_settings s ON s.institution_id = r.institution_id
WHERE (s.enabled_at IS NULL OR r.applied_at < s.enabled_at) AND r.reason IS DISTINCT FROM 'EXPIRED_LOT'
UNION ALL
SELECT 'RESOLUTION_DIFFERS_FROM_DOSE', r.dose_id, 0, 0
FROM app.inventory_dose_resolutions r
JOIN app.applied_doses d ON d.id = r.dose_id JOIN app.attentions t ON t.id = d.attention_id
WHERE t.institution_id <> r.institution_id OR t.professional_id <> r.vaccinator_id
   OR d.vaccine_id <> r.vaccine_id OR d.application_date <> r.applied_at
UNION ALL
SELECT 'VIAL_OPENINGS', id, openings, 1 FROM vial_uses WHERE openings <> 1
UNION ALL
SELECT 'VIAL_REVERSALS', id, reversals, CASE WHEN status = 'REVERSED' THEN 1 ELSE 0 END FROM vial_uses
WHERE reversals <> CASE WHEN status = 'REVERSED' THEN 1 ELSE 0 END
UNION ALL
SELECT 'VIAL_USES_DIFFER', id, used_doses, consumers - reversals FROM vial_uses
WHERE used_doses <> consumers - reversals OR consumers > nominal_doses
UNION ALL
SELECT 'MULTIDOSE_VIAL_OPENED', v.id, l.doses_per_vial, 1
FROM app.inventory_open_vials v JOIN app.inventory_lots l ON l.id = v.lot_id
WHERE l.doses_per_vial > 1 OR v.nominal_doses <> l.doses_per_vial
UNION ALL
SELECT 'MULTIDOSE_PENDING_ON_MONODOSE', r.dose_id, l.doses_per_vial, 2
FROM app.inventory_dose_resolutions r JOIN app.inventory_lots l ON l.id = r.lot_id
WHERE r.outcome = 'MULTIDOSE_PENDING' AND l.doses_per_vial = 1
UNION ALL
SELECT 'CONSUMED_LOT_DIFFERS_FROM_DOSE', r.dose_id, 0, 0
FROM app.inventory_dose_resolutions r JOIN app.applied_doses d ON d.id = r.dose_id
LEFT JOIN app.clinical_provisional_lots p ON p.id = d.provisional_lot_id
WHERE r.outcome = 'CONSUMED' AND r.lot_id IS DISTINCT FROM COALESCE(d.inventory_lot_id, p.resolved_lot_id)
UNION ALL
SELECT 'ACTION_VIAL_OUTSIDE_DOSE_VACCINATOR', a.id, 0, 0
FROM app.inventory_dose_resolution_actions a JOIN app.inventory_dose_resolutions r ON r.dose_id = a.dose_id
WHERE a.open_vial_id IS NOT NULL AND a.vaccinator_id <> r.vaccinator_id;
