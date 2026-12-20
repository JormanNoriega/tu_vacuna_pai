-- Verificacion de solo lectura (doc 16, H9; doc 17, etapa 1): saldos cacheados del lote
-- frente al libro de movimientos. Debe devolver cero filas. No modifica datos.
-- El efecto de cada tipo replica com.pai.api.inventory.domain.DepotLedger; si se agrega
-- un tipo de movimiento, actualizar ambos.
WITH ledger AS (
  SELECT institution_id, lot_id,
    SUM(CASE
          WHEN kind IN ('ENTRY', 'ADJUSTMENT_IN') AND balance = 'AVAILABLE' THEN vial_count
          WHEN kind IN ('WRITE_OFF', 'ADJUSTMENT_OUT') AND balance = 'AVAILABLE' THEN -vial_count
          WHEN kind IN ('RETURN', 'DEPOT_CORRECTION', 'QUARANTINE_RELEASE') THEN vial_count
          WHEN kind IN ('DISPATCH', 'QUARANTINE_IN') THEN -vial_count
          ELSE 0 END) AS ledger_available,
    SUM(CASE
          WHEN kind IN ('ENTRY', 'ADJUSTMENT_IN') AND balance = 'QUARANTINE' THEN vial_count
          WHEN kind IN ('WRITE_OFF', 'ADJUSTMENT_OUT') AND balance = 'QUARANTINE' THEN -vial_count
          WHEN kind IN ('QUARANTINE_IN', 'QUARANTINE_RETURN') THEN vial_count
          WHEN kind = 'QUARANTINE_RELEASE' THEN -vial_count
          ELSE 0 END) AS ledger_quarantined
  FROM app.inventory_movements
  GROUP BY institution_id, lot_id)
SELECT l.institution_id, l.id AS lot_id, l.lot_number,
       l.available_vials, COALESCE(g.ledger_available, 0) AS ledger_available,
       l.quarantined_vials, COALESCE(g.ledger_quarantined, 0) AS ledger_quarantined
FROM app.inventory_lots l
LEFT JOIN ledger g ON g.institution_id = l.institution_id AND g.lot_id = l.id
WHERE l.available_vials <> COALESCE(g.ledger_available, 0)
   OR l.quarantined_vials <> COALESCE(g.ledger_quarantined, 0)
ORDER BY l.institution_id, l.id;
