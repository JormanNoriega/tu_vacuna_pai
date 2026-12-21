package com.pai.api.inventory.service;

import com.pai.api.attentions.service.DoseLogisticsPolicy;
import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumo de dosis en la atención (etapa 3, doc 19).
 *
 * <p>Cada dosis aplicada desde la activación de su institución recibe exactamente una resolución
 * logística, en la misma transacción que la dosis: {@code CONSUMED} (abre y agota un frasco monodosis
 * de la custodia del profesional), {@code INCIDENT} (con motivo, sin tocar existencias) o
 * {@code MULTIDOSE_PENDING} (lote multidosis: sin frasco ni descuento hasta que existan reglas
 * verificadas). Un lote vencido nunca rechaza la dosis: produce la incidencia crítica
 * {@code EXPIRED_LOT}, también antes de la activación.
 *
 * <p>Una dosis aplicada antes del corte de una liquidación ya cerrada no descuenta: el cierre igualó el
 * libro a lo contado. Queda como incidencia {@code AFTER_LIQUIDATION} enlazada a ese cierre (doc 20).
 *
 * <p>Orden de bloqueo: resolución → vacunador (compartido) → custodia → frasco. Las operaciones de entrega bloquean
 * entrega → custodia; ninguna bloquea custodia y luego entrega, así que no hay ciclos.
 */
@Service
public class DoseConsumptionService implements DoseLogisticsPolicy {
  /** Tolerancia de reloj para programar la activación «ahora». */
  private static final Duration ACTIVATION_SKEW = Duration.ofMinutes(2);
  public static final Set<String> ACTIONS = Set.of("CONSUME_NOW", "DOCUMENT", "REVERSE", "KEEP");

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;

  public DoseConsumptionService(JdbcTemplate db, PermissionGuard guard, DataScope scope) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
  }

  // ------------------------------------------------------------------ resolución de la dosis

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void settle(UUID actorId, RegisteredDose dose) {
    Objects.requireNonNull(dose.doseId(), "doseId");
    // Idempotencia duradera: la PK es la dosis. Un reintento (aun purgado processed_operations) no repite.
    if (exists("SELECT COUNT(*) FROM app.inventory_dose_resolutions WHERE dose_id = ?", dose.doseId())) return;
    // Antes de cualquier custodia: un conteo o un cierre espera a la atención completa, o ella a él.
    LiquidationService.lockVaccinator(db, dose.institutionId(), dose.vaccinatorId(), false);
    var lot = dose.lot();
    String note = dose.declaredNote();
    if (lot != null && lot.expired()) {
      insertResolution(dose, lot.inventoryLotId(), null, null, "INCIDENT", "EXPIRED_LOT", note, actorId);
      return;
    }
    Instant enabledAt = enabledAt(dose.institutionId());
    if (enabledAt == null || dose.appliedAt().isBefore(enabledAt)) return;
    UUID lotId = lot == null ? null : lot.inventoryLotId();
    if (lotId == null) {
      insertResolution(dose, null, null, null, "INCIDENT", "LOT_UNRESOLVED", note, actorId);
      return;
    }
    Integer dosesPerVial = single(db.query("SELECT doses_per_vial FROM app.inventory_lots WHERE institution_id = ? "
        + "AND id = ? AND vaccine_id = ?", (rs, n) -> rs.getInt(1), dose.institutionId(), lotId, dose.vaccineId()));
    if (dosesPerVial == null) {
      insertResolution(dose, null, null, null, "INCIDENT", "LOT_UNRESOLVED", note, actorId);
      return;
    }
    if (!dispatchedTo(dose.institutionId(), dose.vaccinatorId(), lotId)) {
      insertResolution(dose, lotId, null, null, "INCIDENT", "NOT_IN_CUSTODY", note, actorId);
      return;
    }
    var custody = lockCustody(dose.institutionId(), dose.vaccinatorId(), lotId);
    // Repetido tras el bloqueo: un reintento simultáneo de la misma dosis ya pudo resolverla.
    if (exists("SELECT COUNT(*) FROM app.inventory_dose_resolutions WHERE dose_id = ?", dose.doseId())) return;
    UUID custodyId = custody == null ? null : custody.id();
    if (dosesPerVial > 1) {
      insertResolution(dose, lotId, custodyId, null, "MULTIDOSE_PENDING", null, note, actorId);
      return;
    }
    UUID closedCut = custody == null ? null : closedLiquidation(custodyId, dose.appliedAt());
    if (closedCut != null) {
      insertResolution(dose, lotId, custodyId, null, "INCIDENT", "AFTER_LIQUIDATION", note, closedCut, actorId);
      return;
    }
    if (custody != null && custody.held() > 0) {
      UUID vial = openMonodoseVial(dose.institutionId(), dose.vaccinatorId(), lotId, custody,
          derived("vial", dose.doseId()), dose.appliedAt(), actorId);
      insertResolution(dose, lotId, custodyId, vial, "CONSUMED", null, note, actorId);
      return;
    }
    String reason = unadopted(dose.institutionId(), dose.vaccinatorId(), lotId) > 0 ? "CUSTODY_INCOMPLETE" : "NO_BALANCE";
    insertResolution(dose, lotId, custodyId, null, "INCIDENT", reason, note, actorId);
  }

  // ------------------------------------------------------------------ decisiones del administrador

  /**
   * Decisión administrativa sobre una resolución. {@code CONSUME_NOW} y {@code DOCUMENT} cierran una
   * incidencia; {@code REVERSE} y {@code KEEP} deciden sobre el consumo de una dosis anulada.
   * Idempotente por {@code actionId}; nunca descuenta dos veces.
   */
  @Transactional
  public Reconciliation act(UUID actor, UUID institution, UUID actionId, UUID doseId, String action, String note) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(actionId, "actionId");
    Objects.requireNonNull(doseId, "doseId");
    if (action == null || !ACTIONS.contains(action)) throw new IllegalArgumentException("Acción desconocida.");
    String detail = text(note);
    if (detail == null) throw new IllegalArgumentException("El motivo es obligatorio.");
    // Bloquea la resolución: serializa decisiones simultáneas sobre la misma dosis.
    var resolution = single(db.query("SELECT r.outcome, r.vaccinator_id, r.lot_id, r.applied_at, "
            + "(d.status = 'CANCELLED' OR t.status = 'CANCELLED'), "
            + "d.inventory_lot_id, p.resolved_lot_id, r.vaccine_id "
            + "FROM app.inventory_dose_resolutions r JOIN app.applied_doses d ON d.id = r.dose_id "
            + "JOIN app.attentions t ON t.id = d.attention_id "
            + "LEFT JOIN app.clinical_provisional_lots p ON p.id = d.provisional_lot_id "
            + "WHERE r.institution_id = ? AND r.dose_id = ? FOR UPDATE OF r",
        (rs, n) -> new LockedResolution(rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
            rs.getTimestamp(4).toInstant(), rs.getBoolean(5), rs.getObject(6, UUID.class),
            rs.getObject(7, UUID.class), rs.getObject(8, UUID.class)), institutionId, doseId));
    if (resolution == null) throw new IllegalArgumentException("La dosis no tiene resolución logística.");
    var previous = single(db.query("SELECT dose_id, action, note, recorded_by FROM app.inventory_dose_resolution_actions "
            + "WHERE id = ?", (rs, n) -> List.of(String.valueOf(rs.getObject(1)), rs.getString(2), rs.getString(3),
            String.valueOf(rs.getObject(4))), actionId));
    if (previous != null) {
      if (!previous.equals(List.of(doseId.toString(), action, detail, actor.toString())))
        throw new IllegalArgumentException("Identificador de decisión usado con datos diferentes.");
      return reconciliation(institutionId, doseId);
    }
    var actions = db.queryForList("SELECT action FROM app.inventory_dose_resolution_actions WHERE dose_id = ?",
        String.class, doseId);
    boolean closed = actions.contains("CONSUME_NOW") || actions.contains("DOCUMENT");
    boolean consumed = resolution.outcome().equals("CONSUMED") || actions.contains("CONSUME_NOW");
    switch (action) {
      case "CONSUME_NOW" -> {
        requireOpenIncident(resolution, closed);
        if (resolution.cancelled())
          throw new IllegalArgumentException("La dosis está anulada: documenta la incidencia en lugar de consumir.");
        UUID lotId = firstNonNull(resolution.lot(), resolution.doseLot(), resolution.provisionalResolved());
        if (lotId == null)
          throw new IllegalArgumentException("El lote de la dosis no está identificado: resuelve primero el lote provisional.");
        Integer dosesPerVial = single(db.query("SELECT doses_per_vial FROM app.inventory_lots WHERE institution_id = ? "
            + "AND id = ? AND vaccine_id = ?", (rs, n) -> rs.getInt(1), institutionId, lotId, resolution.vaccine()));
        if (dosesPerVial == null) throw new IllegalArgumentException("El lote no corresponde a la vacuna de la dosis.");
        if (dosesPerVial > 1)
          throw new IllegalArgumentException("El consumo multidosis no está activo; documenta la incidencia.");
        var custody = lockCustody(institutionId, resolution.vaccinator(), lotId);
        if (custody == null || custody.held() == 0)
          throw new IllegalArgumentException("El vacunador no tiene frascos cerrados de este lote en custodia.");
        UUID vial = openMonodoseVial(institutionId, resolution.vaccinator(), lotId, custody,
            derived("action-vial", actionId), resolution.appliedAt(), actor);
        insertAction(actionId, institutionId, doseId, action, lotId, resolution.vaccinator(), custody.id(), vial,
            detail, actor);
      }
      case "DOCUMENT" -> {
        requireOpenIncident(resolution, closed);
        insertAction(actionId, institutionId, doseId, action, null, null, null, null, detail, actor);
      }
      case "REVERSE", "KEEP" -> {
        if (!resolution.cancelled() || !consumed)
          throw new IllegalArgumentException("Solo se decide sobre el consumo de una dosis anulada.");
        if (actions.contains("REVERSE") || actions.contains("KEEP"))
          throw new IllegalArgumentException("El consumo de esta dosis ya fue revisado.");
        if (action.equals("KEEP")) {
          insertAction(actionId, institutionId, doseId, action, null, null, null, null, detail, actor);
        } else {
          var vial = single(db.query("""
              SELECT v.id, v.lot_id, v.vaccinator_id, v.custody_id FROM app.inventory_open_vials v
              WHERE v.institution_id = ? AND v.id = COALESCE(
                (SELECT r.open_vial_id FROM app.inventory_dose_resolutions r WHERE r.dose_id = ?),
                (SELECT a.open_vial_id FROM app.inventory_dose_resolution_actions a
                  WHERE a.dose_id = ? AND a.action = 'CONSUME_NOW'))
              """, (rs, n) -> new VialRef(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                  rs.getObject(3, UUID.class), rs.getObject(4, UUID.class)), institutionId, doseId, doseId));
          if (vial == null) throw new IllegalStateException("No se encontró el frasco del consumo.");
          var custody = lockCustody(institutionId, vial.vaccinator(), vial.lot());
          int updated = db.update("UPDATE app.inventory_open_vials SET used_doses = 0, status = 'REVERSED', "
              + "close_note = ? WHERE id = ? AND status = 'EXHAUSTED' AND nominal_doses = 1 AND used_doses = 1",
              detail, vial.id());
          if (updated != 1) throw new IllegalArgumentException("Solo se revierte un frasco monodosis agotado.");
          insertMovement(derived("reversal", vial.id()), institutionId, vial.lot(), vial.vaccinator(), custody,
              "CONSUMPTION_REVERSAL_IN", vial.id(), detail, actor);
          insertAction(actionId, institutionId, doseId, action, vial.lot(), vial.vaccinator(), vial.custody(),
              vial.id(), detail, actor);
        }
      }
      default -> throw new IllegalArgumentException("Acción desconocida.");
    }
    return reconciliation(institutionId, doseId);
  }

  private static void requireOpenIncident(LockedResolution resolution, boolean closed) {
    if (resolution.outcome().equals("MULTIDOSE_PENDING"))
      throw new IllegalArgumentException("La multidosis pendiente se resuelve cuando se activen sus reglas.");
    if (!resolution.outcome().equals("INCIDENT")) throw new IllegalArgumentException("La dosis no tiene incidencia.");
    if (closed) throw new IllegalArgumentException("La incidencia ya fue resuelta.");
  }

  // ------------------------------------------------------------------ activación

  public record Activation(Instant enabledAt, UUID enabledBy, String enabledByName, Instant recordedAt,
      boolean effective) {}

  @Transactional(readOnly = true)
  public Activation activation(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return findActivation(institutionId);
  }

  /**
   * Programa la activación: {@code null} = ahora. No admite instantes pasados (no hay consumo
   * retroactivo). Reprogramable solo mientras no se haya alcanzado.
   */
  @Transactional
  public Activation activate(UUID actor, UUID institution, Instant requested) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Instant now = db.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant();
    Instant at = requested == null ? now : requested;
    if (at.isBefore(now.minus(ACTIVATION_SKEW)))
      throw new IllegalArgumentException("La activación no puede ser anterior al momento actual.");
    if (at.isBefore(now)) at = now;
    var current = findActivation(institutionId);
    if (current != null && current.effective())
      throw new IllegalArgumentException("El consumo ya está activo desde " + current.enabledAt() + ".");
    db.update("INSERT INTO app.inventory_consumption_settings (institution_id, enabled_at, enabled_by) VALUES (?, ?, ?) "
        + "ON CONFLICT (institution_id) DO UPDATE SET enabled_at = EXCLUDED.enabled_at, enabled_by = EXCLUDED.enabled_by, "
        + "recorded_at = clock_timestamp()", institutionId, java.sql.Timestamp.from(at), actor);
    return findActivation(institutionId);
  }

  private Activation findActivation(UUID institutionId) {
    return single(db.query("SELECT s.enabled_at, s.enabled_by, u.full_name, s.recorded_at, "
            + "s.enabled_at <= clock_timestamp() FROM app.inventory_consumption_settings s "
            + "JOIN app.users u ON u.id = s.enabled_by WHERE s.institution_id = ?",
        (rs, n) -> new Activation(rs.getTimestamp(1).toInstant(), rs.getObject(2, UUID.class), rs.getString(3),
            rs.getTimestamp(4).toInstant(), rs.getBoolean(5)), institutionId));
  }

  private Instant enabledAt(UUID institutionId) {
    var at = single(db.query("SELECT enabled_at FROM app.inventory_consumption_settings WHERE institution_id = ?",
        (rs, n) -> rs.getTimestamp(1).toInstant(), institutionId));
    return at;
  }

  // ------------------------------------------------------------------ consultas

  /**
   * Fila de la bandeja de conciliación. {@code state}: {@code PENDING} (incidencia abierta),
   * {@code CANCELLED_REVIEW} (dosis anulada con consumo sin revisar), {@code MULTIDOSE_PENDING} o
   * {@code RESOLVED}.
   */
  public record Reconciliation(UUID doseId, UUID attentionId, UUID vaccinatorId, String vaccinatorName,
      UUID vaccineId, String vaccineName, UUID lotId, String lotNumber, LocalDate expiresOn, String outcome,
      String reason, boolean critical, String declaredNote, Instant appliedAt, Instant recordedAt,
      boolean doseCancelled, String state, Long vialNumber, Long liquidationNumber, List<Action> actions) {}

  public record Action(UUID id, String action, Long vialNumber, String note, UUID recordedBy,
      String recordedByName, Instant recordedAt) {}

  public static final Set<String> FILTERS = Set.of("pending", "multidose", "resolved", "all");

  @Transactional(readOnly = true)
  public List<Reconciliation> reconciliation(UUID actor, UUID institution, String filter, UUID vaccinatorId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    String f = filter == null ? "pending" : filter;
    if (!FILTERS.contains(f)) throw new IllegalArgumentException("Filtro desconocido.");
    return queryReconciliation(institutionId, vaccinatorId, f, null);
  }

  /** Dosis propias del vacunador con incidencia o multidosis pendiente (móvil). */
  @Transactional(readOnly = true)
  public List<Reconciliation> mine(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "ATTENTION_CREATE");
    return queryReconciliation(institutionId, actor, "pending-or-multidose", null);
  }

  private Reconciliation reconciliation(UUID institutionId, UUID doseId) {
    return single(queryReconciliation(institutionId, null, "all", doseId));
  }

  private List<Reconciliation> queryReconciliation(UUID institutionId, UUID vaccinatorId, String filter, UUID doseId) {
    String state = """
        CASE
          WHEN r.outcome = 'MULTIDOSE_PENDING' THEN 'MULTIDOSE_PENDING'
          WHEN r.outcome = 'INCIDENT' AND NOT EXISTS (SELECT 1 FROM app.inventory_dose_resolution_actions a
            WHERE a.dose_id = r.dose_id AND a.action IN ('CONSUME_NOW', 'DOCUMENT')) THEN 'PENDING'
          WHEN (d.status = 'CANCELLED' OR t.status = 'CANCELLED') AND (r.outcome = 'CONSUMED' OR EXISTS (SELECT 1
              FROM app.inventory_dose_resolution_actions a WHERE a.dose_id = r.dose_id AND a.action = 'CONSUME_NOW'))
            AND NOT EXISTS (SELECT 1 FROM app.inventory_dose_resolution_actions a
              WHERE a.dose_id = r.dose_id AND a.action IN ('REVERSE', 'KEEP')) THEN 'CANCELLED_REVIEW'
          ELSE 'RESOLVED' END""";
    String where = switch (filter) {
      case "pending" -> " AND s.state IN ('PENDING', 'CANCELLED_REVIEW')";
      case "multidose" -> " AND s.state = 'MULTIDOSE_PENDING'";
      case "resolved" -> " AND s.state = 'RESOLVED' AND s.outcome <> 'CONSUMED'";
      case "pending-or-multidose" -> " AND s.state IN ('PENDING', 'CANCELLED_REVIEW', 'MULTIDOSE_PENDING')";
      default -> "";
    };
    var args = new java.util.ArrayList<Object>(List.of(institutionId));
    if (vaccinatorId != null) { where += " AND s.vaccinator_id = ?"; args.add(vaccinatorId); }
    if (doseId != null) { where += " AND s.dose_id = ?"; args.add(doseId); }
    String sql = """
        SELECT * FROM (
          SELECT r.dose_id, d.attention_id, r.vaccinator_id, u.full_name, r.vaccine_id, d.vaccine_name_snapshot,
            COALESCE(r.lot_id, d.inventory_lot_id, p.resolved_lot_id) AS lot_id,
            COALESCE(l.lot_number, d.lot_number) AS lot_number, COALESCE(l.expires_on, p.expires_on) AS expires_on,
            r.outcome, r.reason, r.declared_note, r.applied_at, r.recorded_at, (d.status = 'CANCELLED' OR t.status = 'CANCELLED') AS cancelled,
            v.vial_number, q.number AS liquidation_number, %s AS state
          FROM app.inventory_dose_resolutions r
          JOIN app.applied_doses d ON d.id = r.dose_id
          JOIN app.attentions t ON t.id = d.attention_id
          JOIN app.users u ON u.id = r.vaccinator_id
          LEFT JOIN app.clinical_provisional_lots p ON p.id = d.provisional_lot_id
          LEFT JOIN app.inventory_lots l ON l.id = COALESCE(r.lot_id, d.inventory_lot_id, p.resolved_lot_id)
          LEFT JOIN app.inventory_open_vials v ON v.id = r.open_vial_id
          LEFT JOIN app.inventory_liquidations q ON q.id = r.liquidation_id
          WHERE r.institution_id = ?) s
        WHERE true %s
        ORDER BY (s.reason = 'EXPIRED_LOT') DESC NULLS LAST, s.applied_at DESC, s.dose_id
        LIMIT 500
        """.formatted(state, where);
    var rows = db.query(sql, (rs, n) -> new Reconciliation(rs.getObject("dose_id", UUID.class),
        rs.getObject("attention_id", UUID.class), rs.getObject("vaccinator_id", UUID.class), rs.getString("full_name"),
        rs.getObject("vaccine_id", UUID.class), rs.getString("vaccine_name_snapshot"), rs.getObject("lot_id", UUID.class),
        rs.getString("lot_number"), rs.getObject("expires_on", LocalDate.class), rs.getString("outcome"),
        rs.getString("reason"), "EXPIRED_LOT".equals(rs.getString("reason")), rs.getString("declared_note"),
        rs.getTimestamp("applied_at").toInstant(), rs.getTimestamp("recorded_at").toInstant(),
        rs.getBoolean("cancelled"), rs.getString("state"), (Long) rs.getObject("vial_number"),
        (Long) rs.getObject("liquidation_number"), List.of()), args.toArray());
    return rows.stream().map(r -> new Reconciliation(r.doseId(), r.attentionId(), r.vaccinatorId(), r.vaccinatorName(),
        r.vaccineId(), r.vaccineName(), r.lotId(), r.lotNumber(), r.expiresOn(), r.outcome(), r.reason(), r.critical(),
        r.declaredNote(), r.appliedAt(), r.recordedAt(), r.doseCancelled(), r.state(), r.vialNumber(), r.liquidationNumber(),
        actions(r.doseId()))).toList();
  }

  private List<Action> actions(UUID doseId) {
    return db.query("SELECT a.id, a.action, v.vial_number, a.note, a.recorded_by, u.full_name, a.recorded_at "
            + "FROM app.inventory_dose_resolution_actions a JOIN app.users u ON u.id = a.recorded_by "
            + "LEFT JOIN app.inventory_open_vials v ON v.id = a.open_vial_id WHERE a.dose_id = ? "
            + "ORDER BY a.recorded_at, a.id",
        (rs, n) -> new Action(rs.getObject(1, UUID.class), rs.getString(2), (Long) rs.getObject(3), rs.getString(4),
            rs.getObject(5, UUID.class), rs.getString(6), rs.getTimestamp(7).toInstant()), doseId);
  }

  // ------------------------------------------------------------------ apoyo

  private record LockedCustody(UUID id, int held) {}
  private record LockedResolution(String outcome, UUID vaccinator, UUID lot, Instant appliedAt, boolean cancelled,
      UUID doseLot, UUID provisionalResolved, UUID vaccine) {}
  private record VialRef(UUID id, UUID lot, UUID vaccinator, UUID custody) {}

  /** Bloquea la custodia existente; no la crea (una dosis no inventa custodia). */
  private LockedCustody lockCustody(UUID institution, UUID vaccinator, UUID lot) {
    return single(db.query("SELECT id, held_vials FROM app.inventory_custodies WHERE institution_id = ? "
            + "AND vaccinator_id = ? AND lot_id = ? FOR UPDATE",
        (rs, n) -> new LockedCustody(rs.getObject(1, UUID.class), rs.getInt(2)), institution, vaccinator, lot));
  }

  private boolean dispatchedTo(UUID institution, UUID vaccinator, UUID lot) {
    return exists("SELECT COUNT(*) FROM app.inventory_assignments WHERE institution_id = ? AND vaccinator_id = ? "
        + "AND lot_id = ?", institution, vaccinator, lot);
  }

  private long unadopted(UUID institution, UUID vaccinator, UUID lot) {
    Long n = db.queryForObject("SELECT COUNT(*) FROM app.inventory_assignments a WHERE a.institution_id = ? "
        + "AND a.vaccinator_id = ? AND a.lot_id = ? AND a.custody_mode = 'HISTORICAL' AND NOT EXISTS "
        + "(SELECT 1 FROM app.inventory_custody_adoptions d WHERE d.assignment_id = a.id)", Long.class,
        institution, vaccinator, lot);
    return n == null ? 0 : n;
  }

  /** Abre y agota un frasco monodosis de la custodia (ya bloqueada) y registra su salida del libro. */
  private UUID openMonodoseVial(UUID institution, UUID vaccinator, UUID lot, LockedCustody custody, UUID vialId,
      Instant openedAt, UUID actor) {
    db.update("INSERT INTO app.inventory_open_vials (id, institution_id, lot_id, vaccinator_id, custody_id, "
            + "nominal_doses, used_doses, status, opened_at, opened_by, closed_at, closed_by) "
            + "VALUES (?, ?, ?, ?, ?, 1, 1, 'EXHAUSTED', ?, ?, ?, ?)",
        vialId, institution, lot, vaccinator, custody.id(), java.sql.Timestamp.from(openedAt), actor,
        java.sql.Timestamp.from(openedAt), actor);
    insertMovement(derived("open", vialId), institution, lot, vaccinator, custody, "CONSUMPTION_OPEN", vialId, null,
        actor);
    return vialId;
  }

  private void insertMovement(UUID id, UUID institution, UUID lot, UUID vaccinator, LockedCustody custody, String kind,
      UUID vialId, String note, UUID actor) {
    int held = Math.addExact(custody.held(), CustodyLedgerService.sign(kind));
    if (held < 0) throw new IllegalArgumentException("La custodia no puede quedar negativa.");
    db.update("INSERT INTO app.inventory_custody_movements (id, institution_id, lot_id, vaccinator_id, custody_id, "
            + "assignment_id, kind, vial_count, open_vial_id, note, recorded_by) VALUES (?, ?, ?, ?, ?, NULL, ?, 1, ?, ?, ?)",
        id, institution, lot, vaccinator, custody.id(), kind, vialId, note, actor);
    db.update("UPDATE app.inventory_custodies SET held_vials = ? WHERE id = ?", held, custody.id());
  }

  /** Primera liquidación cerrada de la custodia cuyo corte incluye {@code appliedAt}. */
  private UUID closedLiquidation(UUID custody, Instant appliedAt) {
    return single(db.query("SELECT q.id FROM app.inventory_liquidation_lines n JOIN app.inventory_liquidations q "
        + "ON q.id = n.liquidation_id WHERE n.custody_id = ? AND q.status = 'CLOSED' AND q.cut_at >= ? "
        + "ORDER BY q.cut_at LIMIT 1", (rs, n) -> rs.getObject(1, UUID.class), custody,
        java.sql.Timestamp.from(appliedAt)));
  }

  private void insertResolution(RegisteredDose dose, UUID lot, UUID custody, UUID vial, String outcome, String reason,
      String note, UUID actor) {
    insertResolution(dose, lot, custody, vial, outcome, reason, note, null, actor);
  }

  private void insertResolution(RegisteredDose dose, UUID lot, UUID custody, UUID vial, String outcome, String reason,
      String note, UUID liquidation, UUID actor) {
    db.update("INSERT INTO app.inventory_dose_resolutions (dose_id, institution_id, vaccinator_id, vaccine_id, lot_id, "
            + "custody_id, open_vial_id, outcome, reason, declared_note, applied_at, liquidation_id, recorded_by) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        dose.doseId(), dose.institutionId(), dose.vaccinatorId(), dose.vaccineId(), lot, custody, vial, outcome, reason,
        declared(note), java.sql.Timestamp.from(dose.appliedAt()), liquidation, actor);
  }

  private void insertAction(UUID id, UUID institution, UUID dose, String action, UUID lot, UUID vaccinator,
      UUID custody, UUID vial, String note, UUID actor) {
    db.update("INSERT INTO app.inventory_dose_resolution_actions (id, institution_id, dose_id, action, lot_id, "
            + "vaccinator_id, custody_id, open_vial_id, note, recorded_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        id, institution, dose, action, lot, vaccinator, custody, vial, note, actor);
  }

  private boolean exists(String sql, Object... args) {
    Long n = db.queryForObject(sql, Long.class, args);
    return n != null && n > 0;
  }

  private UUID authorize(UUID actor, UUID institution, String permission) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, permission), institution);
  }

  static UUID derived(String purpose, UUID source) {
    return UUID.nameUUIDFromBytes(("dose-consumption:" + purpose + ":" + source).getBytes(StandardCharsets.UTF_8));
  }

  @SafeVarargs
  private static <T> T firstNonNull(T... values) {
    for (T value : values) if (value != null) return value;
    return null;
  }

  private static String text(String value) {
    if (value == null || value.isBlank()) return null;
    String text = value.trim();
    if (text.length() > 1000) throw new IllegalArgumentException("El texto admite hasta 1000 caracteres.");
    return text;
  }

  /** El motivo declarado nunca hace fallar la dosis: se recorta al límite de la columna. */
  private static String declared(String value) {
    if (value == null || value.isBlank()) return null;
    String text = value.trim();
    return text.length() > 500 ? text.substring(0, 500) : text;
  }

  private static <T> T single(List<T> rows) {
    return rows.isEmpty() ? null : rows.getFirst();
  }
}
