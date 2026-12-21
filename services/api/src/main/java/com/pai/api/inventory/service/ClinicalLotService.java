package com.pai.api.inventory.service;

import com.pai.api.attentions.dto.RegisterDoseRequest;
import com.pai.api.attentions.service.ClinicalLotPolicy;
import com.pai.api.attentions.service.ClinicalLotPolicy.LotReference;
import com.pai.api.identity.service.DataScope;
import com.pai.api.identity.service.IdentityService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClinicalLotService implements ClinicalLotPolicy {
  /** Misma zona que el despacho: el vencimiento se juzga con la fecha local de Colombia. */
  private static final ZoneId OPERATIONAL_ZONE = ZoneId.of("America/Bogota");
  private final JdbcTemplate db;
  private final IdentityService identity;
  private final DataScope scope;

  public ClinicalLotService(JdbcTemplate db, IdentityService identity, DataScope scope) {
    this.db = db;
    this.identity = identity;
    this.scope = scope;
  }

  public record Lot(UUID id, UUID vaccineId, String lotNumber, String manufacturer,
      LocalDate expiresOn) {}
  public record PendingLot(UUID id, UUID vaccineId, String vaccineName, String lotNumber,
      String manufacturer, LocalDate expiresOn, UUID declaredBy, java.time.Instant declaredAt) {}

  /** Declaraciones sincronizadas pendientes; no representa stock ni reserva. */
  @Transactional(readOnly = true)
  public List<PendingLot> pending(UUID actorId, UUID institutionId) {
    if (!scope.institutionOf(identity.resolve(actorId)).equals(institutionId))
      throw new IllegalArgumentException("Institución incorrecta.");
    return db.query("SELECT p.id, p.vaccine_id, v.name, p.lot_number, p.manufacturer, "
        + "p.expires_on, p.declared_by, p.declared_at FROM app.clinical_provisional_lots p "
        + "JOIN app.vaccines v ON v.id = p.vaccine_id "
        + "WHERE p.institution_id = ? AND p.resolved_lot_id IS NULL "
        + "ORDER BY p.declared_at, p.id",
        (rs, n) -> new PendingLot(rs.getObject("id", UUID.class),
            rs.getObject("vaccine_id", UUID.class), rs.getString("name"),
            rs.getString("lot_number"), rs.getString("manufacturer"),
            rs.getObject("expires_on", LocalDate.class), rs.getObject("declared_by", UUID.class),
            rs.getTimestamp("declared_at").toInstant()), institutionId);
  }

  /** Snapshot institucional para consulta clínica local; no es una reserva de stock. */
  @Transactional(readOnly = true)
  public List<Lot> list(UUID actorId, UUID institutionId) {
    if (!scope.institutionOf(identity.resolve(actorId)).equals(institutionId))
      throw new IllegalArgumentException("Institución incorrecta.");
    return db.query("SELECT id, vaccine_id, lot_number, manufacturer, expires_on "
        + "FROM app.inventory_lots WHERE institution_id = ? ORDER BY expires_on, id",
        (rs, n) -> new Lot(rs.getObject("id", UUID.class), rs.getObject("vaccine_id", UUID.class),
            rs.getString("lot_number"), rs.getString("manufacturer"),
            rs.getObject("expires_on", LocalDate.class)), institutionId);
  }

  @Override
  @Transactional
  public LotReference resolve(UUID actorId, UUID institutionId, RegisterDoseRequest request) {
    var provisional = request.provisionalLot();
    if (request.lotId() != null && provisional != null)
      throw new IllegalArgumentException("Selecciona un lote o declara uno provisional.");
    if (request.lotId() != null) {
      var rows = db.query("SELECT id, vaccine_id, lot_number, manufacturer, expires_on "
          + "FROM app.inventory_lots WHERE institution_id = ? AND id = ?",
          (rs, n) -> new Lot(rs.getObject("id", UUID.class), rs.getObject("vaccine_id", UUID.class),
              rs.getString("lot_number"), rs.getString("manufacturer"),
              rs.getObject("expires_on", LocalDate.class)), institutionId, request.lotId());
      if (rows.isEmpty()) throw new IllegalArgumentException("El lote no existe en la institución.");
      var lot = rows.getFirst();
      if (!lot.vaccineId().equals(request.vaccineId()) ||
          !lot.lotNumber().equalsIgnoreCase(request.lotNumber()))
        throw new IllegalArgumentException("El lote no corresponde a la vacuna o al número indicado.");
      return new LotReference(lot.id(), lot.id(), null, expired(lot.expiresOn(), request));
    }
    if (provisional == null || provisional.id() == null || provisional.expiresOn() == null
        || provisional.manufacturer() == null || provisional.manufacturer().isBlank()
        || provisional.lotNumber() == null || provisional.lotNumber().isBlank()
        || !provisional.lotNumber().equals(request.lotNumber()))
      throw new IllegalArgumentException("Selecciona un lote existente o declara un lote provisional completo.");
    boolean expired = expired(provisional.expiresOn(), request);
    // Mismo orden que InventoryService: institución antes de declaración/lote.
    // Así una creación concurrente no deja una declaración sin conciliar.
    var institutions = db.query("SELECT id FROM app.institutions WHERE id = ? FOR UPDATE",
        (rs, n) -> rs.getObject("id", UUID.class), institutionId);
    if (institutions.isEmpty()) throw new IllegalArgumentException("Institución no encontrada.");
    db.update("INSERT INTO app.clinical_provisional_lots "
        + "(id, institution_id, vaccine_id, lot_number, manufacturer, expires_on, declared_by) "
        + "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING",
        provisional.id(), institutionId, request.vaccineId(), provisional.lotNumber().trim(),
        provisional.manufacturer().trim(), provisional.expiresOn(), actorId);
    Integer same = db.queryForObject("SELECT count(*) FROM app.clinical_provisional_lots "
        + "WHERE id = ? AND institution_id = ? AND vaccine_id = ? AND lot_number = ? "
        + "AND manufacturer = ? AND expires_on = ? AND declared_by = ?", Integer.class,
        provisional.id(), institutionId, request.vaccineId(), provisional.lotNumber().trim(),
        provisional.manufacturer().trim(), provisional.expiresOn(), actorId);
    if (!Objects.equals(same, 1)) throw new IllegalArgumentException("Identificador de lote reutilizado con otros datos.");
    // Conciliar únicamente coincidencias inequívocas; mantener declaración original.
    db.update("UPDATE app.clinical_provisional_lots p SET resolved_lot_id = "
        + "(SELECT min(l.id::text)::uuid FROM app.inventory_lots l "
        + "WHERE l.institution_id = p.institution_id AND l.vaccine_id = p.vaccine_id "
        + "AND lower(btrim(l.lot_number)) = lower(btrim(p.lot_number)) "
        + "AND lower(btrim(l.manufacturer)) = lower(btrim(p.manufacturer)) "
        + "AND l.expires_on = p.expires_on HAVING count(*) = 1) "
        + "WHERE p.id = ? AND p.resolved_lot_id IS NULL",
        provisional.id());
    UUID resolved = db.queryForObject("SELECT resolved_lot_id FROM app.clinical_provisional_lots "
        + "WHERE id = ?", UUID.class, provisional.id());
    return new LotReference(resolved == null ? provisional.id() : resolved, resolved, provisional.id(), expired);
  }

  /**
   * Vencido para la fecha de aplicación (hora de Colombia). No rechaza: la dosis ya se aplicó y se
   * conserva con una incidencia crítica; el bloqueo previo está en la selección del lote.
   */
  static boolean expired(LocalDate expires, RegisterDoseRequest request) {
    if (request.applicationDate() == null)
      throw new IllegalArgumentException("La fecha de aplicación es obligatoria.");
    return request.applicationDate().atZone(OPERATIONAL_ZONE).toLocalDate().isAfter(expires);
  }
}
