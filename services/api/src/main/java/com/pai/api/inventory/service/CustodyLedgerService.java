package com.pai.api.inventory.service;

import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Custodia consolidada por vacunador y lote (doc 18).
 *
 * <p>{@code held_vials} son frascos cerrados registrados bajo responsabilidad del vacunador. Solo cambia
 * con movimientos del libro, cada uno con su fuente: recepción, novedad, adopción histórica o corrección.
 * Las operaciones de entrega bloquean primero la entrega y después la custodia, siempre en ese orden.
 *
 * <p>Una entrega {@code HISTORICAL} (con recepciones o novedades anteriores a la etapa 2) no mueve la
 * custodia hasta que un administrador adopta su residuo; mientras tanto la custodia es incompleta,
 * no cero. El consumo de dosis (etapa 3) lo registra {@link DoseConsumptionService} con sus propios
 * movimientos sobre este libro, y los ajustes de una liquidación (etapa 4), {@link LiquidationService}.
 * No certifica aptitud sanitaria.
 */
@Service
public class CustodyLedgerService {
  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;
  private final InventoryService inventory;

  public CustodyLedgerService(JdbcTemplate db, PermissionGuard guard, DataScope scope, InventoryService inventory) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
    this.inventory = inventory;
  }

  public static final Set<String> MOVEMENT_KINDS = Set.of("RECEIPT_IN", "RETURN_OUT", "INCIDENT_OUT",
      "HISTORICAL_OPENING", "ADOPTION_CORRECTION_IN", "ADOPTION_CORRECTION_OUT", "CONSUMPTION_OPEN",
      "CONSUMPTION_REVERSAL_IN", "CUSTODY_ADJUSTMENT_IN", "CUSTODY_ADJUSTMENT_OUT");

  /** Signo del movimiento sobre {@code held_vials}. */
  public static int sign(String kind) {
    return switch (kind) {
      case "RECEIPT_IN", "HISTORICAL_OPENING", "ADOPTION_CORRECTION_IN", "CONSUMPTION_REVERSAL_IN",
          "CUSTODY_ADJUSTMENT_IN" -> 1;
      case "RETURN_OUT", "INCIDENT_OUT", "ADOPTION_CORRECTION_OUT", "CONSUMPTION_OPEN", "CUSTODY_ADJUSTMENT_OUT" -> -1;
      default -> throw new IllegalArgumentException("Movimiento de custodia desconocido: " + kind);
    };
  }

  // ------------------------------------------------------------------ registro desde las operaciones

  /**
   * Acredita una recepción parcial, complementaria o completa ya registrada en esta transacción.
   * Reintentos con el mismo identificador no duplican.
   */
  void postReceipt(UUID actor, UUID institution, UUID assignmentId, UUID receiptId) {
    var assignment = lockAssignment(institution, assignmentId);
    if (!assignment.tracked()) return;
    Integer vials = single(db.query("SELECT vials FROM app.inventory_receipts WHERE institution_id = ? "
        + "AND id = ? AND assignment_id = ?", (rs, n) -> rs.getInt(1), institution, receiptId, assignmentId));
    if (vials == null) throw new IllegalStateException("La recepción no existe en la entrega.");
    if (vials == 0 || exists("receipt_id = ?", receiptId)) return;
    var custody = lockCustody(institution, assignment.vaccinator(), assignment.lot());
    insertMovement(derived("receipt", receiptId), institution, assignment, custody, "RECEIPT_IN", vials,
        receiptId, null, null, null, actor);
  }

  /** Recepción completa del endpoint anterior, que no deja fila de recepción. */
  void postLegacyReceipt(UUID actor, UUID institution, UUID assignmentId) {
    var assignment = lockAssignment(institution, assignmentId);
    if (!assignment.tracked() || assignment.received() == 0) return;
    Long receipts = db.queryForObject("SELECT COUNT(*) FROM app.inventory_receipts WHERE institution_id = ? "
        + "AND assignment_id = ?", Long.class, institution, assignmentId);
    // Si hubo recepciones explícitas, ellas ya acreditaron la custodia; el reintento no suma.
    if (receipts != null && receipts > 0) return;
    if (exists("assignment_id = ? AND kind = 'RECEIPT_IN' AND receipt_id IS NULL", assignmentId)) return;
    var custody = lockCustody(institution, assignment.vaccinator(), assignment.lot());
    insertMovement(derived("legacy-receipt", assignmentId), institution, assignment, custody, "RECEIPT_IN",
        assignment.received(), null, null, null, null, actor);
  }

  /**
   * Descuenta una devolución o novedad al declararla. La devolución queda en camino al depósito y
   * solo vuelve a su saldo cuando el administrador la confirma (no toca de nuevo la custodia).
   */
  void postEvent(UUID actor, UUID institution, UUID eventId) {
    var event = single(db.query("SELECT assignment_id, vial_count, status FROM app.inventory_custody_events "
            + "WHERE institution_id = ? AND id = ?",
        (rs, n) -> new StoredEvent(rs.getObject("assignment_id", UUID.class), rs.getInt("vial_count"),
            rs.getString("status")), institution, eventId));
    if (event == null) throw new IllegalStateException("La novedad no existe.");
    var assignment = lockAssignment(institution, event.assignment());
    if (!assignment.tracked() || exists("custody_event_id = ?", eventId)) return;
    var custody = lockCustody(institution, assignment.vaccinator(), assignment.lot());
    if (custody.held() < event.vials()) {
      throw new IllegalArgumentException("La cantidad supera los frascos en custodia de este lote ("
          + custody.held() + ").");
    }
    String kind = event.status().startsWith("RETURN_") ? "RETURN_OUT" : "INCIDENT_OUT";
    insertMovement(derived("event", eventId), institution, assignment, custody, kind, event.vials(),
        null, eventId, null, null, actor);
  }

  // ------------------------------------------------------------------ adopción histórica

  public record Adoption(UUID id, UUID assignmentId, UUID custodyId, UUID lotId, UUID vaccinatorId,
      int receivedVials, int declaredVials, int residueVials, int adoptedVials, int netAdoptedVials,
      String note, UUID adoptedBy, Instant adoptedAt) {}

  /**
   * Adopta el residuo de una entrega histórica (recibido menos novedades), o una cantidad menor
   * explicada. Una sola vez por entrega; no se edita ni se borra.
   */
  @Transactional
  public Adoption adopt(UUID actor, UUID institution, UUID adoptionId, UUID assignmentId, int vials, String note) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(adoptionId, "adoptionId");
    Objects.requireNonNull(assignmentId, "assignmentId");
    String detail = optionalText(note);
    var assignment = lockAssignment(institutionId, assignmentId);
    var previous = findAdoption(institutionId, "a.id = ?", adoptionId);
    if (previous != null) {
      if (!previous.assignmentId().equals(assignmentId) || previous.adoptedVials() != vials
          || !Objects.equals(previous.note(), detail) || !previous.adoptedBy().equals(actor))
        throw new IllegalArgumentException("Identificador de adopción usado con datos diferentes.");
      return previous;
    }
    if (!assignment.historical())
      throw new IllegalArgumentException("La entrega no es histórica: su custodia se registra con cada recepción.");
    if (assignment.adopted()) throw new IllegalArgumentException("La entrega ya fue adoptada.");
    var review = inventory.reviewHistoricalCustody(actor, institutionId, assignmentId);
    if (!review.reviewReasons().isEmpty())
      throw new IllegalArgumentException("La entrega requiere revisión antes de adoptarla: "
          + String.join(", ", review.reviewReasons()));
    int received = review.receivedVials();
    int declared = review.events().stream().mapToInt(InventoryService.HistoricalEvent::vials).sum();
    int residue = received - declared;
    if (vials < 0 || vials > residue)
      throw new IllegalArgumentException("La cantidad adoptada debe estar entre 0 y " + residue + " frascos.");
    if (vials < residue && detail == null)
      throw new IllegalArgumentException("Explica por qué se adoptan menos frascos que el residuo registrado.");
    var custody = lockCustody(institutionId, assignment.vaccinator(), assignment.lot());
    db.update("INSERT INTO app.inventory_custody_adoptions (id, institution_id, lot_id, vaccinator_id, custody_id, "
            + "assignment_id, received_vials, declared_vials, adopted_vials, note, adopted_by) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        adoptionId, institutionId, assignment.lot(), assignment.vaccinator(), custody.id(), assignmentId,
        received, declared, vials, detail, actor);
    if (vials > 0) insertMovement(derived("opening", adoptionId), institutionId, assignment, custody,
        "HISTORICAL_OPENING", vials, null, null, adoptionId, detail, actor);
    return findAdoption(institutionId, "a.id = ?", adoptionId);
  }

  /**
   * Corrige una adopción con un movimiento nuevo y su motivo; la adopción original no cambia.
   * El neto adoptado queda entre 0 y el residuo registrado al adoptar.
   */
  @Transactional
  public Adoption correctAdoption(UUID actor, UUID institution, UUID correctionId, UUID adoptionId,
      String direction, int vials, String note) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(correctionId, "correctionId");
    if (vials <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
    String kind = switch (direction == null ? "" : direction) {
      case "IN" -> "ADOPTION_CORRECTION_IN";
      case "OUT" -> "ADOPTION_CORRECTION_OUT";
      default -> throw new IllegalArgumentException("Indica si la corrección suma (IN) o resta (OUT).");
    };
    String detail = optionalText(note);
    if (detail == null) throw new IllegalArgumentException("El motivo de la corrección es obligatorio.");
    var adoption = findAdoption(institutionId, "a.id = ?", adoptionId);
    if (adoption == null) throw new IllegalArgumentException("Adopción no encontrada.");
    var assignment = lockAssignment(institutionId, adoption.assignmentId());
    var prior = single(db.query("SELECT kind, vial_count, adoption_id, note, recorded_by "
            + "FROM app.inventory_custody_movements WHERE id = ?",
        (rs, n) -> List.of(rs.getString(1), rs.getInt(2), String.valueOf(rs.getObject(3)), rs.getString(4),
            String.valueOf(rs.getObject(5))), correctionId));
    if (prior != null) {
      if (!prior.equals(List.of(kind, vials, adoptionId.toString(), detail, actor.toString())))
        throw new IllegalArgumentException("Identificador de corrección usado con datos diferentes.");
      return findAdoption(institutionId, "a.id = ?", adoptionId);
    }
    var custody = lockCustody(institutionId, assignment.vaccinator(), assignment.lot());
    int net = findAdoption(institutionId, "a.id = ?", adoptionId).netAdoptedVials();
    if (kind.equals("ADOPTION_CORRECTION_IN") && net + vials > adoption.residueVials())
      throw new IllegalArgumentException("La corrección supera el residuo registrado al adoptar ("
          + adoption.residueVials() + ").");
    if (kind.equals("ADOPTION_CORRECTION_OUT") && (vials > net || vials > custody.held()))
      throw new IllegalArgumentException("La corrección supera lo adoptado o los frascos en custodia.");
    insertMovement(correctionId, institutionId, assignment, custody, kind, vials, null, null, adoptionId,
        detail, actor);
    return findAdoption(institutionId, "a.id = ?", adoptionId);
  }

  /** Entrega histórica de un vacunador aún sin adoptar, con su revisión aritmética. */
  public record PendingHistorical(UUID assignmentId, UUID lotId, String vaccineName, String lotNumber,
      LocalDate expiresOn, Instant dispatchedAt, String status, int dispatchedVials, int receivedVials,
      int declaredVials, Integer residueVials, Set<String> reviewReasons) {}

  @Transactional(readOnly = true)
  public List<PendingHistorical> listPendingHistorical(UUID actor, UUID institution, UUID vaccinatorId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    Objects.requireNonNull(vaccinatorId, "vaccinatorId");
    record Row(UUID id, UUID lot, String vaccine, String lotNumber, LocalDate expires, Instant at) {}
    var rows = db.query("""
        SELECT a.id, a.lot_id, v.name, l.lot_number, l.expires_on, a.dispatched_at
        FROM app.inventory_assignments a
        JOIN app.inventory_lots l ON l.institution_id = a.institution_id AND l.id = a.lot_id
        JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE a.institution_id = ? AND a.vaccinator_id = ? AND a.custody_mode = 'HISTORICAL'
          AND NOT EXISTS (SELECT 1 FROM app.inventory_custody_adoptions d WHERE d.assignment_id = a.id)
        ORDER BY a.dispatched_at, a.id
        """, (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
            rs.getString(4), rs.getObject(5, LocalDate.class), rs.getTimestamp(6).toInstant()),
        institutionId, vaccinatorId);
    var result = new ArrayList<PendingHistorical>();
    for (var row : rows) {
      var review = inventory.reviewHistoricalCustody(actor, institutionId, row.id());
      int declared = review.events().stream().mapToInt(InventoryService.HistoricalEvent::vials).sum();
      Integer residue = review.reviewReasons().isEmpty() ? review.receivedVials() - declared : null;
      result.add(new PendingHistorical(row.id(), row.lot(), row.vaccine(), row.lotNumber(), row.expires(),
          row.at(), review.status(), review.dispatchedVials(), review.receivedVials(), declared, residue,
          review.reviewReasons()));
    }
    return result;
  }

  @Transactional(readOnly = true)
  public List<Adoption> listAdoptions(UUID actor, UUID institution, UUID custodyId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return queryAdoptions(institutionId, "a.custody_id = ?", custodyId);
  }

  // ------------------------------------------------------------------ consultas

  /**
   * Custodia de un vacunador en un lote. {@code complete} es falso si hay entregas históricas sin
   * adoptar: su residuo no está en {@code heldVials} y no debe leerse como cero. Desde la etapa 3,
   * {@code heldVials} descuenta los frascos abiertos por consumo (doc 19).
   */
  public record Custody(UUID id, UUID vaccinatorId, String vaccinatorName, UUID lotId, UUID vaccineId,
      String vaccineName, String lotNumber, LocalDate expiresOn, int dosesPerVial, int heldVials,
      int returnsInTransitVials, int inTransitToVaccinatorVials, int unadoptedAssignments,
      boolean complete, Instant lastMovementAt) {}

  @Transactional(readOnly = true)
  public List<Custody> listCustodies(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return queryCustodies(institutionId, null);
  }

  /** «Mi custodia»: solo la del vacunador autenticado. */
  @Transactional(readOnly = true)
  public List<Custody> listMine(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "ATTENTION_CREATE");
    return queryCustodies(institutionId, actor);
  }

  private List<Custody> queryCustodies(UUID institutionId, UUID vaccinator) {
    String sql = """
        SELECT c.id, c.vaccinator_id, u.full_name, c.lot_id, l.vaccine_id, v.name AS vaccine_name, l.lot_number,
          l.expires_on, l.doses_per_vial, c.held_vials,
          COALESCE((SELECT SUM(e.vial_count) FROM app.inventory_custody_events e
            JOIN app.inventory_assignments a ON a.id = e.assignment_id
            WHERE a.institution_id = c.institution_id AND a.vaccinator_id = c.vaccinator_id
              AND a.lot_id = c.lot_id AND e.status = 'RETURN_PENDING'), 0) AS returns_in_transit,
          COALESCE((SELECT SUM(a.vial_count - a.received_vials - a.resolved_vials) FROM app.inventory_assignments a
            WHERE a.institution_id = c.institution_id AND a.vaccinator_id = c.vaccinator_id
              AND a.lot_id = c.lot_id AND a.status IN ('IN_TRANSIT', 'PARTIALLY_RECEIVED')), 0) AS to_vaccinator,
          (SELECT COUNT(*) FROM app.inventory_assignments a
            WHERE a.institution_id = c.institution_id AND a.vaccinator_id = c.vaccinator_id
              AND a.lot_id = c.lot_id AND a.custody_mode = 'HISTORICAL'
              AND NOT EXISTS (SELECT 1 FROM app.inventory_custody_adoptions d WHERE d.assignment_id = a.id))
            AS unadopted,
          (SELECT MAX(m.recorded_at) FROM app.inventory_custody_movements m WHERE m.custody_id = c.id) AS last_at
        FROM app.inventory_custodies c
        JOIN app.users u ON u.id = c.vaccinator_id
        JOIN app.inventory_lots l ON l.institution_id = c.institution_id AND l.id = c.lot_id
        JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE c.institution_id = ?
        """ + (vaccinator == null ? "" : " AND c.vaccinator_id = ?") + " ORDER BY u.full_name, l.expires_on, l.lot_number";
    org.springframework.jdbc.core.RowMapper<Custody> mapper = (rs, n) -> {
      var last = rs.getTimestamp("last_at");
      int unadopted = rs.getInt("unadopted");
      return new Custody(rs.getObject("id", UUID.class), rs.getObject("vaccinator_id", UUID.class),
          rs.getString("full_name"), rs.getObject("lot_id", UUID.class), rs.getObject("vaccine_id", UUID.class),
          rs.getString("vaccine_name"), rs.getString("lot_number"), rs.getObject("expires_on", LocalDate.class),
          rs.getInt("doses_per_vial"), rs.getInt("held_vials"), rs.getInt("returns_in_transit"),
          rs.getInt("to_vaccinator"), unadopted, unadopted == 0, last == null ? null : last.toInstant());
    };
    var rows = vaccinator == null ? db.query(sql, mapper, institutionId) : db.query(sql, mapper, institutionId, vaccinator);
    return rows.stream().filter(c -> c.heldVials() > 0 || c.returnsInTransitVials() > 0
        || c.inTransitToVaccinatorVials() > 0 || !c.complete()).toList();
  }

  /** Movimiento del libro de custodia con saldo acumulado. */
  public record Movement(UUID id, String kind, int vials, int signedVials, int balanceAfter,
      UUID assignmentId, UUID receiptId, UUID custodyEventId, UUID adoptionId, String note,
      UUID recordedBy, String recordedByName, Instant recordedAt, UUID openVialId, Long vialNumber,
      UUID doseId, Long liquidationNumber) {}

  @Transactional(readOnly = true)
  public List<Movement> kardex(UUID actor, UUID institution, UUID custodyId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return queryKardex(institutionId, custodyId);
  }

  /** Kardex de una custodia propia (vacunador). */
  @Transactional(readOnly = true)
  public List<Movement> myKardex(UUID actor, UUID institution, UUID custodyId) {
    UUID institutionId = authorize(actor, institution, "ATTENTION_CREATE");
    Long own = db.queryForObject("SELECT COUNT(*) FROM app.inventory_custodies WHERE institution_id = ? "
        + "AND id = ? AND vaccinator_id = ?", Long.class, institutionId, custodyId, actor);
    if (own == null || own == 0) throw new IllegalArgumentException("Custodia no encontrada.");
    return queryKardex(institutionId, custodyId);
  }

  private List<Movement> queryKardex(UUID institutionId, UUID custodyId) {
    record Raw(UUID id, String kind, int vials, UUID assignment, UUID receipt, UUID event, UUID adoption,
        String note, UUID by, String byName, Instant at, UUID vial, Long vialNumber, UUID dose, Long liquidation) {}
    // La dosis de un frasco sale de su resolución o de la decisión «consumir ahora» que lo abrió.
    var raws = db.query("""
        SELECT m.id, m.kind, m.vial_count, m.assignment_id, m.receipt_id, m.custody_event_id, m.adoption_id,
          m.note, m.recorded_by, u.full_name, m.recorded_at, m.open_vial_id, v.vial_number,
          COALESCE((SELECT r.dose_id FROM app.inventory_dose_resolutions r WHERE r.open_vial_id = m.open_vial_id),
            (SELECT a.dose_id FROM app.inventory_dose_resolution_actions a
              WHERE a.open_vial_id = m.open_vial_id AND a.action = 'CONSUME_NOW')) AS dose_id,
          (SELECT q.number FROM app.inventory_liquidation_adjustments j JOIN app.inventory_liquidations q
            ON q.id = j.liquidation_id WHERE j.id = m.adjustment_id) AS liquidation_number
        FROM app.inventory_custody_movements m JOIN app.users u ON u.id = m.recorded_by
        LEFT JOIN app.inventory_open_vials v ON v.id = m.open_vial_id
        WHERE m.institution_id = ? AND m.custody_id = ? ORDER BY m.sequence
        """, (rs, n) -> new Raw(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
            rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getObject(6, UUID.class),
            rs.getObject(7, UUID.class), rs.getString(8), rs.getObject(9, UUID.class), rs.getString(10),
            rs.getTimestamp(11).toInstant(), rs.getObject(12, UUID.class), (Long) rs.getObject(13),
            rs.getObject(14, UUID.class), (Long) rs.getObject(15)), institutionId, custodyId);
    var result = new ArrayList<Movement>(raws.size());
    int balance = 0;
    for (var r : raws) {
      int signed = sign(r.kind()) * r.vials();
      balance += signed;
      result.add(new Movement(r.id(), r.kind(), r.vials(), signed, balance, r.assignment(), r.receipt(),
          r.event(), r.adoption(), r.note(), r.by(), r.byName(), r.at(), r.vial(), r.vialNumber(), r.dose(),
          r.liquidation()));
    }
    return result;
  }

  // ------------------------------------------------------------------ apoyo

  private record LockedAssignment(UUID id, UUID lot, UUID vaccinator, int received, boolean historical,
      boolean adopted) {
    boolean tracked() { return !historical || adopted; }
  }
  private record LockedCustody(UUID id, int held) {}
  private record StoredEvent(UUID assignment, int vials, String status) {}

  private LockedAssignment lockAssignment(UUID institution, UUID assignmentId) {
    var assignment = single(db.query("SELECT a.lot_id, a.vaccinator_id, a.received_vials, a.custody_mode "
            + "FROM app.inventory_assignments a WHERE a.institution_id = ? AND a.id = ? FOR UPDATE",
        (rs, n) -> new LockedAssignment(assignmentId, rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
            rs.getInt(3), rs.getString(4).equals("HISTORICAL"), false), institution, assignmentId));
    if (assignment == null) throw new IllegalArgumentException("Entrega no encontrada en la institución.");
    Long adopted = db.queryForObject("SELECT COUNT(*) FROM app.inventory_custody_adoptions WHERE assignment_id = ?",
        Long.class, assignmentId);
    return new LockedAssignment(assignmentId, assignment.lot(), assignment.vaccinator(), assignment.received(),
        assignment.historical(), adopted != null && adopted > 0);
  }

  /** Crea la identidad si falta (sin carrera) y bloquea la fila. */
  private LockedCustody lockCustody(UUID institution, UUID vaccinator, UUID lot) {
    db.update("INSERT INTO app.inventory_custodies (id, institution_id, vaccinator_id, lot_id) VALUES (?, ?, ?, ?) "
        + "ON CONFLICT DO NOTHING", UUID.randomUUID(), institution, vaccinator, lot);
    return db.queryForObject("SELECT id, held_vials FROM app.inventory_custodies WHERE institution_id = ? "
            + "AND vaccinator_id = ? AND lot_id = ? FOR UPDATE",
        (rs, n) -> new LockedCustody(rs.getObject(1, UUID.class), rs.getInt(2)), institution, vaccinator, lot);
  }

  private void insertMovement(UUID id, UUID institution, LockedAssignment assignment, LockedCustody custody,
      String kind, int vials, UUID receiptId, UUID eventId, UUID adoptionId, String note, UUID actor) {
    int held = Math.addExact(custody.held(), sign(kind) * vials);
    if (held < 0) throw new IllegalArgumentException("La custodia no puede quedar negativa.");
    db.update("INSERT INTO app.inventory_custody_movements (id, institution_id, lot_id, vaccinator_id, custody_id, "
            + "assignment_id, kind, vial_count, receipt_id, custody_event_id, adoption_id, note, recorded_by) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        id, institution, assignment.lot(), assignment.vaccinator(), custody.id(), assignment.id(), kind, vials,
        receiptId, eventId, adoptionId, note, actor);
    db.update("UPDATE app.inventory_custodies SET held_vials = ? WHERE id = ?", held, custody.id());
  }

  private Adoption findAdoption(UUID institution, String condition, UUID value) {
    return single(queryAdoptions(institution, condition, value));
  }

  private List<Adoption> queryAdoptions(UUID institution, String condition, UUID value) {
    return db.query("SELECT a.id, a.assignment_id, a.custody_id, a.lot_id, a.vaccinator_id, a.received_vials, "
            + "a.declared_vials, a.adopted_vials, a.note, a.adopted_by, a.adopted_at, "
            + "a.adopted_vials + COALESCE((SELECT SUM(CASE m.kind WHEN 'ADOPTION_CORRECTION_IN' THEN m.vial_count "
            + "  WHEN 'ADOPTION_CORRECTION_OUT' THEN -m.vial_count ELSE 0 END) "
            + "  FROM app.inventory_custody_movements m WHERE m.adoption_id = a.id), 0) AS net "
            + "FROM app.inventory_custody_adoptions a WHERE a.institution_id = ? AND " + condition
            + " ORDER BY a.adopted_at, a.id",
        (rs, n) -> new Adoption(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
            rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getInt(6),
            rs.getInt(7), rs.getInt(6) - rs.getInt(7), rs.getInt(8), rs.getInt("net"), rs.getString(9),
            rs.getObject(10, UUID.class), rs.getTimestamp(11).toInstant()), institution, value);
  }

  private boolean exists(String condition, UUID value) {
    Long n = db.queryForObject("SELECT COUNT(*) FROM app.inventory_custody_movements WHERE " + condition,
        Long.class, value);
    return n != null && n > 0;
  }

  private UUID authorize(UUID actor, UUID institution, String permission) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, permission), institution);
  }

  static UUID derived(String purpose, UUID source) {
    return UUID.nameUUIDFromBytes(("custody-ledger:" + purpose + ":" + source).getBytes(StandardCharsets.UTF_8));
  }

  private static String optionalText(String value) {
    if (value == null || value.isBlank()) return null;
    String text = value.trim();
    if (text.length() > 1000) throw new IllegalArgumentException("La observación admite hasta 1000 caracteres.");
    return text;
  }

  private static <T> T single(List<T> rows) {
    return rows.isEmpty() ? null : rows.getFirst();
  }
}
