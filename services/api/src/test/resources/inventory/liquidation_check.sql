-- Verificacion de solo lectura de las liquidaciones (doc 20). Debe devolver cero filas.
-- Complementa custody_ledger_check.sql (saldo = libro, con ajustes) y consumption_check.sql.
-- 1) Linea monodosis cerrada: inicial + movimientos del periodo (con ajustes) = contado.
-- 2) Diferencia = suma de ajustes; ningun lote multidosis tiene ajustes.
-- 3) El saldo final de un periodo es el inicial del siguiente (inicial = suma de los periodos anteriores).
-- 4) Cada ajuste pertenece a una liquidacion cerrada y tiene exactamente un movimiento igual.
-- 5) Solo las liquidaciones cerradas tienen movimientos y dosis; ningun movimiento hasta el corte queda fuera.
-- 6) Una dosis AFTER_LIQUIDATION apunta a un cierre cuyo corte la incluye.
WITH signed AS (
  SELECT m.*, CASE WHEN m.kind IN ('RECEIPT_IN', 'HISTORICAL_OPENING', 'ADOPTION_CORRECTION_IN',
    'CONSUMPTION_REVERSAL_IN', 'CUSTODY_ADJUSTMENT_IN')
    THEN m.vial_count ELSE -m.vial_count END AS delta
  FROM app.inventory_custody_movements m),
line AS (
  SELECT n.*, q.status, q.number,
    COALESCE((SELECT SUM(m.delta) FROM app.inventory_liquidation_movements x JOIN signed m ON m.id = x.movement_id
      WHERE x.liquidation_id = n.liquidation_id AND x.custody_id = n.custody_id), 0) AS moved,
    COALESCE((SELECT SUM(a.signed_vials) FROM app.inventory_liquidation_adjustments a
      WHERE a.liquidation_id = n.liquidation_id AND a.custody_id = n.custody_id), 0) AS adjusted
  FROM app.inventory_liquidation_lines n JOIN app.inventory_liquidations q ON q.id = n.liquidation_id)
SELECT 'CLOSED_LINE_DIFFERS_FROM_COUNT' AS problem, custody_id AS subject, opening_vials + moved AS actual,
  counted_vials AS expected
FROM line WHERE status = 'CLOSED' AND NOT multidose AND opening_vials + moved <> counted_vials
UNION ALL
SELECT 'MULTIDOSE_LINE_ADJUSTED', custody_id, adjusted, 0 FROM line
WHERE multidose AND EXISTS (SELECT 1 FROM app.inventory_liquidation_adjustments a
  WHERE a.liquidation_id = line.liquidation_id AND a.custody_id = line.custody_id)
UNION ALL
SELECT 'OPENING_DIFFERS_FROM_PREVIOUS_CLOSING', l.custody_id, l.opening_vials, COALESCE((SELECT SUM(p.moved) FROM line p
  WHERE p.custody_id = l.custody_id AND p.status = 'CLOSED' AND p.number < l.number), 0)
FROM line l WHERE l.status = 'CLOSED' AND l.opening_vials <> COALESCE((SELECT SUM(p.moved) FROM line p
  WHERE p.custody_id = l.custody_id AND p.status = 'CLOSED' AND p.number < l.number), 0)
UNION ALL
SELECT 'ADJUSTMENT_WITHOUT_CLOSING', a.id, 0, 1
FROM app.inventory_liquidation_adjustments a JOIN app.inventory_liquidations q ON q.id = a.liquidation_id
WHERE q.status <> 'CLOSED'
UNION ALL
SELECT 'ADJUSTMENT_DIFFERS_FROM_LEDGER', a.id, COALESCE(m.delta, 0), a.signed_vials
FROM app.inventory_liquidation_adjustments a LEFT JOIN signed m ON m.adjustment_id = a.id
WHERE m.id IS NULL OR m.delta <> a.signed_vials
UNION ALL
SELECT 'ADJUSTMENT_MOVEMENT_OUTSIDE_ITS_PERIOD', m.id, 0, 1
FROM signed m JOIN app.inventory_liquidation_adjustments a ON a.id = m.adjustment_id
LEFT JOIN app.inventory_liquidation_movements x ON x.movement_id = m.id
WHERE x.liquidation_id IS DISTINCT FROM a.liquidation_id
UNION ALL
SELECT 'PERIOD_MOVEMENT_OF_OTHER_CUSTODY', m.id, 0, 0
FROM app.inventory_liquidation_movements x JOIN signed m ON m.id = x.movement_id WHERE m.custody_id <> x.custody_id
UNION ALL
SELECT 'OPEN_LIQUIDATION_WITH_MEMBERSHIP', q.id, 1, 0
FROM app.inventory_liquidations q WHERE q.status <> 'CLOSED' AND (
  EXISTS (SELECT 1 FROM app.inventory_liquidation_movements x WHERE x.liquidation_id = q.id)
  OR EXISTS (SELECT 1 FROM app.inventory_liquidation_doses x WHERE x.liquidation_id = q.id))
UNION ALL
SELECT 'MOVEMENT_BEFORE_CUT_WITHOUT_PERIOD', m.id, 0, 1
FROM signed m WHERE NOT EXISTS (SELECT 1 FROM app.inventory_liquidation_movements x WHERE x.movement_id = m.id)
  AND EXISTS (SELECT 1 FROM line l WHERE l.custody_id = m.custody_id AND l.status = 'CLOSED' AND m.sequence <= l.cut_sequence)
UNION ALL
SELECT 'BROKEN_CHAIN', q.id, 0, 1
FROM app.inventory_liquidations q JOIN app.inventory_liquidations p ON p.id = q.previous_id
WHERE p.status <> 'CLOSED' OR p.cut_at >= q.cut_at
UNION ALL
SELECT 'LATE_DOSE_WITHOUT_ITS_CLOSING', r.dose_id, 0, 1
FROM app.inventory_dose_resolutions r JOIN app.inventory_liquidations q ON q.id = r.liquidation_id
WHERE q.status <> 'CLOSED' OR q.cut_at < r.applied_at OR q.vaccinator_id <> r.vaccinator_id
UNION ALL
SELECT 'LATE_DOSE_CONSUMED_AUTOMATICALLY', r.dose_id, 1, 0
FROM app.inventory_dose_resolutions r JOIN app.inventory_open_vials v ON v.id = r.open_vial_id
JOIN app.inventory_liquidation_lines n ON n.custody_id = v.custody_id
JOIN app.inventory_liquidations q ON q.id = n.liquidation_id
WHERE r.outcome = 'CONSUMED' AND q.status = 'CLOSED' AND q.cut_at >= r.applied_at AND q.finished_at < r.recorded_at;
