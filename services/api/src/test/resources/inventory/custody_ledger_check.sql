-- Verificacion de solo lectura del libro de custodia (doc 18). Debe devolver cero filas.
-- 1) held_vials de cada custodia = suma firmada de su libro.
-- 2) Cada entrega concuerda con sus fuentes: recepciones, novedades y adopcion.
-- 3) Cada movimiento concuerda con su fuente (misma entrega, misma cantidad, tipo coherente).
-- El signo de cada tipo replica CustodyLedgerService.sign; si se agrega un tipo, actualizar ambos.
WITH signed AS (
  SELECT m.*, CASE WHEN m.kind IN ('RECEIPT_IN', 'HISTORICAL_OPENING', 'ADOPTION_CORRECTION_IN',
    'CONSUMPTION_REVERSAL_IN', 'CUSTODY_ADJUSTMENT_IN')
    THEN m.vial_count ELSE -m.vial_count END AS delta
  FROM app.inventory_custody_movements m),
per_assignment AS (
  SELECT a.id, a.custody_mode, a.received_vials,
    d.id AS adoption_id, d.received_vials AS adopted_received, d.declared_vials AS adopted_declared,
    d.adopted_vials,
    COALESCE((SELECT SUM(m.vial_count) FROM signed m WHERE m.assignment_id = a.id AND m.kind = 'RECEIPT_IN'), 0) AS receipt_in,
    COALESCE((SELECT SUM(m.vial_count) FROM signed m WHERE m.assignment_id = a.id
      AND m.kind IN ('RETURN_OUT', 'INCIDENT_OUT')), 0) AS event_out,
    COALESCE((SELECT SUM(e.vial_count) FROM app.inventory_custody_events e WHERE e.assignment_id = a.id), 0) AS events,
    (SELECT COUNT(*) FROM signed m WHERE m.assignment_id = a.id) AS movements
  FROM app.inventory_assignments a
  LEFT JOIN app.inventory_custody_adoptions d ON d.assignment_id = a.id)
SELECT 'HELD_DIFFERS_FROM_LEDGER' AS problem, c.id AS subject, c.held_vials AS actual,
  COALESCE(SUM(m.delta), 0) AS expected
FROM app.inventory_custodies c LEFT JOIN signed m ON m.custody_id = c.id
GROUP BY c.id, c.held_vials HAVING c.held_vials <> COALESCE(SUM(m.delta), 0)
UNION ALL
SELECT 'LEDGER_RECEIPTS_DIFFER', id, receipt_in, received_vials FROM per_assignment
WHERE custody_mode = 'LEDGER' AND receipt_in <> received_vials
UNION ALL
SELECT 'LEDGER_EVENTS_DIFFER', id, event_out, events FROM per_assignment
WHERE custody_mode = 'LEDGER' AND event_out <> events
UNION ALL
SELECT 'UNADOPTED_HISTORY_HAS_MOVEMENTS', id, movements, 0 FROM per_assignment
WHERE custody_mode = 'HISTORICAL' AND adoption_id IS NULL AND movements > 0
UNION ALL
SELECT 'ADOPTED_RECEIPTS_DIFFER', id, adopted_received + receipt_in, received_vials FROM per_assignment
WHERE custody_mode = 'HISTORICAL' AND adoption_id IS NOT NULL AND adopted_received + receipt_in <> received_vials
UNION ALL
SELECT 'ADOPTED_EVENTS_DIFFER', id, adopted_declared + event_out, events FROM per_assignment
WHERE custody_mode = 'HISTORICAL' AND adoption_id IS NOT NULL AND adopted_declared + event_out <> events
UNION ALL
SELECT 'ADOPTION_ON_LEDGER_ASSIGNMENT', id, 1, 0 FROM per_assignment
WHERE custody_mode = 'LEDGER' AND adoption_id IS NOT NULL
UNION ALL
SELECT 'OPENING_DIFFERS_FROM_ADOPTION', d.id, COALESCE(SUM(m.vial_count), 0), d.adopted_vials
FROM app.inventory_custody_adoptions d
LEFT JOIN signed m ON m.adoption_id = d.id AND m.kind = 'HISTORICAL_OPENING'
GROUP BY d.id, d.adopted_vials HAVING COALESCE(SUM(m.vial_count), 0) <> d.adopted_vials
UNION ALL
SELECT 'NET_ADOPTION_OUT_OF_RANGE', d.id, d.adopted_vials + COALESCE(SUM(m.delta), 0),
  d.received_vials - d.declared_vials
FROM app.inventory_custody_adoptions d
LEFT JOIN signed m ON m.adoption_id = d.id AND m.kind LIKE 'ADOPTION_CORRECTION_%'
GROUP BY d.id, d.adopted_vials, d.received_vials, d.declared_vials
HAVING d.adopted_vials + COALESCE(SUM(m.delta), 0) NOT BETWEEN 0 AND d.received_vials - d.declared_vials
UNION ALL
SELECT 'RECEIPT_MOVEMENT_MISMATCH', m.id, m.vial_count, r.vials
FROM signed m JOIN app.inventory_receipts r ON r.id = m.receipt_id
WHERE r.assignment_id <> m.assignment_id OR r.vials <> m.vial_count
UNION ALL
SELECT 'LEGACY_RECEIPT_WITH_RECEIPT_ROWS', m.id, m.vial_count, 0
FROM signed m WHERE m.kind = 'RECEIPT_IN' AND m.receipt_id IS NULL
  AND EXISTS (SELECT 1 FROM app.inventory_receipts r WHERE r.assignment_id = m.assignment_id)
UNION ALL
SELECT 'EVENT_MOVEMENT_MISMATCH', m.id, m.vial_count, e.vial_count
FROM signed m JOIN app.inventory_custody_events e ON e.id = m.custody_event_id
WHERE e.assignment_id <> m.assignment_id OR e.vial_count <> m.vial_count
   OR (m.kind = 'RETURN_OUT') <> (e.status LIKE 'RETURN_%')
UNION ALL
SELECT 'MOVEMENT_OUTSIDE_ITS_CUSTODY', m.id, 0, 0
FROM signed m JOIN app.inventory_custodies c ON c.id = m.custody_id
WHERE c.vaccinator_id <> m.vaccinator_id OR c.lot_id <> m.lot_id;
