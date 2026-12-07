package com.pai.api.inventory.service;

import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Conciliación con evidencia: misma vacuna y número; conserva las discrepancias originales. */
@Service
public class ClinicalLotResolutionService {
  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;

  public ClinicalLotResolutionService(JdbcTemplate db, PermissionGuard guard, DataScope scope) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
  }

  @Transactional
  public UUID resolve(UUID actor, UUID institution, UUID declaration, UUID operation, UUID lot, String reason) {
    UUID institutionId = scope.resolveInstitutionId(guard.require(actor, "INVENTORY_WRITE"), institution);
    Objects.requireNonNull(operation, "operationId");
    Objects.requireNonNull(lot, "lotId");
    if (reason == null || reason.isBlank() || reason.trim().length() > 1000)
      throw new IllegalArgumentException("Indica el motivo de conciliación (máximo 1000 caracteres).");
    String note = reason.trim();
    var institutions = db.query("SELECT id FROM app.institutions WHERE id = ? FOR UPDATE",
        (rs, n) -> rs.getObject(1, UUID.class), institutionId);
    if (institutions.isEmpty()) throw new IllegalArgumentException("Institución no encontrada.");
    var previous = db.query("SELECT provisional_lot_id, institution_id, lot_id, resolved_by, reason "
        + "FROM app.clinical_lot_resolutions WHERE operation_id = ?",
        (rs, n) -> Objects.equals(declaration, rs.getObject(1, UUID.class))
            && Objects.equals(institutionId, rs.getObject(2, UUID.class))
            && Objects.equals(lot, rs.getObject(3, UUID.class))
            && Objects.equals(actor, rs.getObject(4, UUID.class))
            && note.equals(rs.getString(5)), operation);
    if (!previous.isEmpty()) {
      if (!previous.getFirst()) throw new IllegalArgumentException("operationId reutilizado con otros datos.");
      return lot;
    }
    Integer eligible = db.queryForObject("""
        SELECT count(*) FROM app.clinical_provisional_lots p
        JOIN app.inventory_lots l ON l.institution_id = p.institution_id
          AND l.vaccine_id = p.vaccine_id
          AND lower(btrim(l.lot_number)) = lower(btrim(p.lot_number))
        WHERE p.id = ? AND p.institution_id = ? AND p.resolved_lot_id IS NULL AND l.id = ?
        """, Integer.class, declaration, institutionId, lot);
    if (!Objects.equals(eligible, 1))
      throw new IllegalArgumentException("La declaración ya está conciliada o el lote no corresponde a la vacuna y número declarados.");
    db.update("INSERT INTO app.clinical_lot_resolutions "
        + "(operation_id, provisional_lot_id, institution_id, lot_id, resolved_by, reason) "
        + "VALUES (?, ?, ?, ?, ?, ?)", operation, declaration, institutionId, lot, actor, note);
    db.update("UPDATE app.clinical_provisional_lots SET resolved_lot_id = ? "
        + "WHERE id = ? AND institution_id = ?", lot, declaration, institutionId);
    return lot;
  }
}
