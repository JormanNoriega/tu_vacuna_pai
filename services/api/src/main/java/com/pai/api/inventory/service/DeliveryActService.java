package com.pai.api.inventory.service;

import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Acta de entrega (doc 18 §6): despacha varios lotes a un vacunador en una sola transacción.
 * Cada línea sigue siendo una entrega con su recepción, diferencias y finalización propias.
 */
@Service
public class DeliveryActService {
  static final int MAX_LINES = 30;

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;
  private final InventoryService inventory;

  public DeliveryActService(JdbcTemplate db, PermissionGuard guard, DataScope scope, InventoryService inventory) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
    this.inventory = inventory;
  }

  public record Line(UUID lotId, int vials) {}

  public record ActLine(UUID assignmentId, UUID lotId, String vaccineName, String lotNumber,
      LocalDate expiresOn, int dosesPerVial, int vials, int receivedVials, String status) {}

  public record Act(UUID id, long number, UUID vaccinatorId, String vaccinatorName, UUID campaignId,
      String campaignName, String note, Instant deliveredAt, UUID recordedBy, String recordedByName,
      Instant recordedAt, int totalVials, List<ActLine> lines) {}

  /** Todo o nada: si una línea no puede despacharse, no sale ningún lote. Reintento con el mismo id seguro. */
  @Transactional
  public Act create(UUID actor, UUID institution, UUID actId, UUID vaccinatorId, UUID campaignId,
      Instant deliveredAt, String note, List<Line> lines) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(actId, "actId");
    Objects.requireNonNull(vaccinatorId, "vaccinatorId");
    Objects.requireNonNull(deliveredAt, "deliveredAt");
    if (note == null || note.isBlank() || note.trim().length() > 1000)
      throw new IllegalArgumentException("La observación del acta es obligatoria (hasta 1000 caracteres).");
    String detail = note.trim();
    if (lines == null || lines.isEmpty() || lines.size() > MAX_LINES)
      throw new IllegalArgumentException("El acta debe tener entre 1 y " + MAX_LINES + " lotes.");
    var lots = new HashSet<UUID>();
    for (var line : lines) {
      Objects.requireNonNull(line.lotId(), "lotId");
      if (line.vials() <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
      if (!lots.add(line.lotId())) throw new IllegalArgumentException("Un lote aparece dos veces en el acta.");
    }
    Instant at = deliveredAt.truncatedTo(ChronoUnit.MICROS);
    int inserted = db.update("INSERT INTO app.inventory_delivery_acts (id, institution_id, vaccinator_id, campaign_id, "
            + "note, delivered_at, recorded_by) VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
        actId, institutionId, vaccinatorId, campaignId, detail, java.sql.Timestamp.from(at), actor);
    if (inserted == 0) return replay(institutionId, actId, actor, vaccinatorId, campaignId, at, detail, lines);
    // Orden fijo de bloqueo de lotes: dos actas simultáneas no se bloquean mutuamente.
    for (var line : lines.stream().sorted(Comparator.comparing(Line::lotId)).toList()) {
      UUID assignmentId = derived(actId, "assignment", line.lotId());
      inventory.dispatch(actor, institutionId, derived(actId, "dispatch", line.lotId()), assignmentId,
          line.lotId(), vaccinatorId, line.vials(), at, detail, campaignId);
      db.update("UPDATE app.inventory_assignments SET delivery_act_id = ? WHERE institution_id = ? AND id = ?",
          actId, institutionId, assignmentId);
    }
    return find(institutionId, actId);
  }

  private Act replay(UUID institutionId, UUID actId, UUID actor, UUID vaccinatorId, UUID campaignId,
      Instant at, String note, List<Line> lines) {
    var act = find(institutionId, actId);
    if (act == null) throw new IllegalArgumentException("Identificador de acta usado en otra institución.");
    var requested = lines.stream().map(l -> l.lotId() + ":" + l.vials()).sorted().toList();
    var stored = act.lines().stream().map(l -> l.lotId() + ":" + l.vials()).sorted().toList();
    if (!act.vaccinatorId().equals(vaccinatorId) || !Objects.equals(act.campaignId(), campaignId)
        || !act.note().equals(note) || !act.deliveredAt().equals(at) || !act.recordedBy().equals(actor)
        || !requested.equals(stored))
      throw new IllegalArgumentException("Identificador de acta usado con datos diferentes.");
    return act;
  }

  @Transactional(readOnly = true)
  public Act get(UUID actor, UUID institution, UUID actId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    var act = find(institutionId, actId);
    if (act == null) throw new IllegalArgumentException("Acta no encontrada.");
    return act;
  }

  /** Actas recientes, sin líneas (la cantidad total sí). */
  @Transactional(readOnly = true)
  public List<Act> list(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query(header() + " WHERE d.institution_id = ? ORDER BY d.recorded_at DESC, d.id LIMIT 200",
        (rs, n) -> mapHeader(rs, List.of()), institutionId);
  }

  private Act find(UUID institutionId, UUID actId) {
    var headers = db.query(header() + " WHERE d.institution_id = ? AND d.id = ?",
        (rs, n) -> mapHeader(rs, List.of()), institutionId, actId);
    if (headers.isEmpty()) return null;
    var lines = db.query("""
        SELECT a.id, a.lot_id, v.name, l.lot_number, l.expires_on, l.doses_per_vial, a.vial_count,
          a.received_vials, a.status
        FROM app.inventory_assignments a
        JOIN app.inventory_lots l ON l.institution_id = a.institution_id AND l.id = a.lot_id
        JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE a.institution_id = ? AND a.delivery_act_id = ? ORDER BY v.name, l.expires_on, l.lot_number
        """, (rs, n) -> new ActLine(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
            rs.getString(4), rs.getObject(5, LocalDate.class), rs.getInt(6), rs.getInt(7), rs.getInt(8),
            rs.getString(9)), institutionId, actId);
    var h = headers.getFirst();
    return new Act(h.id(), h.number(), h.vaccinatorId(), h.vaccinatorName(), h.campaignId(), h.campaignName(),
        h.note(), h.deliveredAt(), h.recordedBy(), h.recordedByName(), h.recordedAt(), h.totalVials(), lines);
  }

  private static String header() {
    return """
        SELECT d.id, d.act_number, d.vaccinator_id, vu.full_name AS vaccinator_name, d.campaign_id,
          c.name AS campaign_name, d.note, d.delivered_at, d.recorded_by, ru.full_name AS recorded_by_name,
          d.recorded_at,
          COALESCE((SELECT SUM(a.vial_count) FROM app.inventory_assignments a
            WHERE a.delivery_act_id = d.id), 0) AS total
        FROM app.inventory_delivery_acts d
        JOIN app.users vu ON vu.id = d.vaccinator_id
        JOIN app.users ru ON ru.id = d.recorded_by
        LEFT JOIN app.inventory_campaigns c ON c.id = d.campaign_id
        """;
  }

  private static Act mapHeader(java.sql.ResultSet rs, List<ActLine> lines) throws java.sql.SQLException {
    return new Act(rs.getObject("id", UUID.class), rs.getLong("act_number"), rs.getObject("vaccinator_id", UUID.class),
        rs.getString("vaccinator_name"), rs.getObject("campaign_id", UUID.class), rs.getString("campaign_name"),
        rs.getString("note"), rs.getTimestamp("delivered_at").toInstant(), rs.getObject("recorded_by", UUID.class),
        rs.getString("recorded_by_name"), rs.getTimestamp("recorded_at").toInstant(), rs.getInt("total"), lines);
  }

  private UUID authorize(UUID actor, UUID institution, String permission) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, permission), institution);
  }

  static UUID derived(UUID actId, String purpose, UUID lotId) {
    return UUID.nameUUIDFromBytes(("delivery-act:" + actId + ":" + purpose + ":" + lotId)
        .getBytes(StandardCharsets.UTF_8));
  }
}
