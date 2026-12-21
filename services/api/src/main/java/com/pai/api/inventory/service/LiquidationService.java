package com.pai.api.inventory.service;

import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Liquidación de la custodia de un vacunador (etapa 4, doc 20).
 *
 * <p>El conteo fija el corte: con todas sus custodias bloqueadas se guarda el saldo del libro y su último
 * movimiento. El vacunador sigue trabajando; lo posterior pertenece al período siguiente, salvo el consumo
 * (o su reversión) de dosis aplicadas antes del corte, que explica la diferencia. El cierre registra los
 * ajustes y fija a qué período pertenece cada movimiento y cada dosis.
 *
 * <p>Orden de bloqueo: liquidación → vacunador (bloqueo consultivo) → custodias por id. El registro de dosis
 * toma el bloqueo del vacunador en modo compartido antes de su custodia, así que una atención con varios
 * lotes nunca se cruza con un conteo o un cierre.
 */
@Service
public class LiquidationService {
  private static final ZoneId BOGOTA = ZoneId.of("America/Bogota");
  public static final Set<String> REASONS = Set.of("BROKEN", "LOST", "COLD_CHAIN", "REGISTRATION_ERROR", "UNEXPLAINED");
  /** Motivos que también admiten un sobrante. */
  private static final Set<String> SURPLUS_REASONS = Set.of("REGISTRATION_ERROR", "UNEXPLAINED");

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;

  public LiquidationService(JdbcTemplate db, PermissionGuard guard, DataScope scope) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
  }

  /** Bloqueo del vacunador: exclusivo para contar o cerrar, compartido para registrar dosis. */
  static void lockVaccinator(JdbcTemplate db, UUID institution, UUID vaccinator, boolean exclusive) {
    db.query("SELECT " + (exclusive ? "pg_advisory_xact_lock" : "pg_advisory_xact_lock_shared")
        + "(hashtextextended(?, 0))", rs -> { }, "custody-liquidation:" + institution + ":" + vaccinator);
  }

  // ------------------------------------------------------------------ hoja de conteo

  /** Lote por contar. No incluye el saldo del libro, para no inducir el conteo. */
  public record SheetLine(UUID custodyId, UUID lotId, String vaccineName, String lotNumber, LocalDate expiresOn,
      int dosesPerVial, boolean multidose, boolean expired, int toReceiveVials) {}

  public record SheetCampaign(UUID id, String name) {}

  /**
   * {@code blockers} no vacío = todavía no se puede contar. {@code campaigns}: jornadas recientes del vacunador,
   * también finalizadas, porque se puede liquidar después.
   */
  public record Sheet(UUID vaccinatorId, UUID openLiquidationId, List<String> blockers, List<SheetLine> lines,
      List<SheetCampaign> campaigns) {}

  @Transactional(readOnly = true)
  public Sheet mySheet(UUID actor, UUID institution) {
    return sheet(authorize(actor, institution, "ATTENTION_CREATE"), actor);
  }

  @Transactional(readOnly = true)
  public Sheet sheetFor(UUID actor, UUID institution, UUID vaccinator) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    requireMember(institutionId, vaccinator);
    return sheet(institutionId, vaccinator);
  }

  private Sheet sheet(UUID institutionId, UUID vaccinator) {
    UUID open = openLiquidation(institutionId, vaccinator);
    var blockers = new ArrayList<>(blockers(institutionId, vaccinator));
    if (open != null) blockers.add("Ya hay un conteo en revisión: el administrador debe cerrarlo o anularlo.");
    LocalDate today = LocalDate.now(BOGOTA);
    var lines = countable(institutionId, vaccinator).stream().map(c -> new SheetLine(c.id(), c.lot(), c.vaccineName(),
        c.lotNumber(), c.expiresOn(), c.dosesPerVial(), c.dosesPerVial() > 1, c.expiresOn().isBefore(today),
        c.toReceive())).toList();
    if (lines.isEmpty()) blockers.add("No hay custodia por liquidar.");
    var campaigns = db.query("SELECT g.id, g.name FROM app.inventory_campaign_participants p JOIN app.inventory_campaigns g "
        + "ON g.institution_id = p.institution_id AND g.id = p.campaign_id WHERE p.institution_id = ? "
        + "AND p.vaccinator_id = ? ORDER BY g.starts_on DESC, g.name LIMIT 20",
        (rs, n) -> new SheetCampaign(rs.getObject(1, UUID.class), rs.getString(2)), institutionId, vaccinator);
    return new Sheet(vaccinator, open, blockers, lines, campaigns);
  }

  private List<String> blockers(UUID institutionId, UUID vaccinator) {
    var blockers = new ArrayList<String>();
    if (!exists("SELECT COUNT(*) FROM app.inventory_consumption_settings WHERE institution_id = ? "
        + "AND enabled_at <= clock_timestamp()", institutionId))
      blockers.add("El consumo de dosis no está activo en la institución: el saldo aún no descuenta lo aplicado.");
    if (exists("SELECT COUNT(*) FROM app.inventory_assignments a WHERE a.institution_id = ? AND a.vaccinator_id = ? "
        + "AND a.custody_mode = 'HISTORICAL' AND NOT EXISTS (SELECT 1 FROM app.inventory_custody_adoptions d "
        + "WHERE d.assignment_id = a.id)", institutionId, vaccinator))
      blockers.add("Hay entregas anteriores sin adoptar: el saldo de la custodia está incompleto.");
    return blockers;
  }

  // ------------------------------------------------------------------ conteo

  public record CountedLine(UUID custodyId, int closedVials, int openVials, int exhaustedVials, int discardedVials,
      int discardedDoses) {}

  /** Conteo del propio vacunador. */
  @Transactional
  public View countMine(UUID actor, UUID institution, UUID id, UUID campaign, String note, List<CountedLine> lines) {
    UUID institutionId = authorize(actor, institution, "ATTENTION_CREATE");
    return count(institutionId, actor, actor, id, campaign, text(note), lines);
  }

  /** Conteo presencial registrado por el administrador; exige una nota. */
  @Transactional
  public View countFor(UUID actor, UUID institution, UUID id, UUID vaccinator, UUID campaign, String note,
      List<CountedLine> lines) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    requireMember(institutionId, vaccinator);
    String detail = text(note);
    if (detail == null) throw new IllegalArgumentException("Explica cómo se hizo el conteo presencial.");
    return count(institutionId, actor, vaccinator, id, campaign, detail, lines);
  }

  private View count(UUID institutionId, UUID actor, UUID vaccinator, UUID id, UUID campaign, String note,
      List<CountedLine> lines) {
    Objects.requireNonNull(id, "id");
    var counted = new HashMap<UUID, CountedLine>();
    for (var line : lines == null ? List.<CountedLine>of() : lines) {
      Objects.requireNonNull(line.custodyId(), "custodyId");
      if (line.closedVials() < 0 || line.openVials() < 0 || line.exhaustedVials() < 0 || line.discardedVials() < 0
          || line.discardedDoses() < 0) throw new IllegalArgumentException("Las cantidades no pueden ser negativas.");
      if (counted.put(line.custodyId(), line) != null) throw new IllegalArgumentException("Hay un lote repetido.");
    }
    lockVaccinator(db, institutionId, vaccinator, true);
    var stored = header(institutionId, id);
    if (stored != null) {
      requireSameCount(stored, actor, vaccinator, campaign, note, counted);
      return view(institutionId, id);
    }
    if (openLiquidation(institutionId, vaccinator) != null)
      throw new IllegalArgumentException("Ya hay un conteo en revisión: debe cerrarse o anularse antes de contar otra vez.");
    var blockers = blockers(institutionId, vaccinator);
    if (!blockers.isEmpty()) throw new IllegalArgumentException(String.join(" ", blockers));
    if (campaign != null && !exists("SELECT COUNT(*) FROM app.inventory_campaign_participants WHERE institution_id = ? "
        + "AND campaign_id = ? AND vaccinator_id = ?", institutionId, campaign, vaccinator))
      throw new IllegalArgumentException("El vacunador no participa en esa jornada.");

    lockCustodies(institutionId, vaccinator);
    var custodies = countable(institutionId, vaccinator);
    if (custodies.isEmpty()) throw new IllegalArgumentException("No hay custodia por liquidar.");
    var previous = single(db.query("SELECT id FROM app.inventory_liquidations WHERE institution_id = ? "
        + "AND vaccinator_id = ? AND status = 'CLOSED' ORDER BY number DESC LIMIT 1",
        (rs, n) -> rs.getObject(1, UUID.class), institutionId, vaccinator));
    // El corte se toma con todas las custodias bloqueadas.
    db.update("INSERT INTO app.inventory_liquidations (id, institution_id, vaccinator_id, previous_id, campaign_id, "
        + "status, cut_at, counted_by, count_note) VALUES (?, ?, ?, ?, ?, 'COUNTED', clock_timestamp(), ?, ?)",
        id, institutionId, vaccinator, previous, campaign, actor, note);
    for (var c : custodies) {
      var line = counted.remove(c.id());
      if (line == null) throw new IllegalArgumentException("Falta contar " + c.vaccineName() + ", lote "
          + c.lotNumber() + ". Actualiza la lista e inténtalo de nuevo.");
      boolean multidose = c.dosesPerVial() > 1;
      if (!multidose && (line.openVials() > 0 || line.exhaustedVials() > 0 || line.discardedVials() > 0
          || line.discardedDoses() > 0))
        throw new IllegalArgumentException("Un lote monodosis solo registra frascos cerrados.");
      db.update("INSERT INTO app.inventory_liquidation_lines (liquidation_id, custody_id, institution_id, vaccinator_id, "
              + "lot_id, multidose, opening_vials, cut_sequence, expected_at_cut, counted_vials, open_vials, "
              + "exhausted_vials, discarded_vials, discarded_doses, returns_in_transit, to_receive) "
              + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
          id, c.id(), institutionId, vaccinator, c.lot(), multidose, c.opening(), c.lastSequence(), c.held(),
          line.closedVials(), line.openVials(), line.exhaustedVials(), line.discardedVials(), line.discardedDoses(),
          c.returnsInTransit(), c.toReceive());
    }
    if (!counted.isEmpty())
      throw new IllegalArgumentException("El conteo incluye un lote que no está en la custodia. Actualiza la lista.");
    return view(institutionId, id);
  }

  private void requireSameCount(Header h, UUID actor, UUID vaccinator, UUID campaign, String note,
      Map<UUID, CountedLine> counted) {
    var lines = new HashMap<UUID, CountedLine>();
    db.query("SELECT custody_id, counted_vials, open_vials, exhausted_vials, discarded_vials, discarded_doses "
        + "FROM app.inventory_liquidation_lines WHERE liquidation_id = ?", rs -> {
          UUID custody = rs.getObject(1, UUID.class);
          lines.put(custody, new CountedLine(custody, rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6)));
        }, h.id());
    if (!h.countedBy().equals(actor) || !h.vaccinator().equals(vaccinator) || !Objects.equals(h.campaign(), campaign)
        || !Objects.equals(h.countNote(), note) || !lines.equals(counted))
      throw new IllegalArgumentException("Identificador de liquidación usado con datos diferentes.");
  }

  private record Countable(UUID id, UUID lot, String vaccineName, String lotNumber, LocalDate expiresOn,
      int dosesPerVial, int held, int opening, long lastSequence, int returnsInTransit, int toReceive) {}

  /** Custodias con saldo o con movimientos aún sin período. */
  private List<Countable> countable(UUID institutionId, UUID vaccinator) {
    return db.query("""
        SELECT c.id, c.lot_id, v.name, l.lot_number, l.expires_on, l.doses_per_vial, c.held_vials,
          COALESCE((SELECT SUM(%s) FROM app.inventory_custody_movements m
            JOIN app.inventory_liquidation_movements x ON x.movement_id = m.id WHERE m.custody_id = c.id), 0),
          COALESCE((SELECT MAX(m.sequence) FROM app.inventory_custody_movements m WHERE m.custody_id = c.id), 0),
          COALESCE((SELECT SUM(e.vial_count) FROM app.inventory_custody_events e
            JOIN app.inventory_assignments a ON a.id = e.assignment_id
            WHERE a.institution_id = c.institution_id AND a.vaccinator_id = c.vaccinator_id
              AND a.lot_id = c.lot_id AND e.status = 'RETURN_PENDING'), 0),
          COALESCE((SELECT SUM(a.vial_count - a.received_vials - a.resolved_vials) FROM app.inventory_assignments a
            WHERE a.institution_id = c.institution_id AND a.vaccinator_id = c.vaccinator_id
              AND a.lot_id = c.lot_id AND a.status IN ('IN_TRANSIT', 'PARTIALLY_RECEIVED')), 0)
        FROM app.inventory_custodies c
        JOIN app.inventory_lots l ON l.institution_id = c.institution_id AND l.id = c.lot_id
        JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE c.institution_id = ? AND c.vaccinator_id = ? AND (c.held_vials > 0 OR EXISTS (
          SELECT 1 FROM app.inventory_custody_movements m WHERE m.custody_id = c.id AND NOT EXISTS (
            SELECT 1 FROM app.inventory_liquidation_movements x WHERE x.movement_id = m.id)))
        ORDER BY v.name, l.expires_on, l.lot_number, c.id
        """.formatted(SIGNED), (rs, n) -> new Countable(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
            rs.getString(3), rs.getString(4), rs.getObject(5, LocalDate.class), rs.getInt(6), rs.getInt(7), rs.getInt(8),
            rs.getLong(9), rs.getInt(10), rs.getInt(11)), institutionId, vaccinator);
  }

  // ------------------------------------------------------------------ cierre y anulación

  /** Parte explicada de la diferencia de un lote; negativa = faltante. */
  public record Adjustment(UUID custodyId, String reason, int signedVials, String note) {}

  private static final Comparator<Adjustment> ADJUSTMENT_ORDER = Comparator.comparing(Adjustment::custodyId)
      .thenComparing(Adjustment::reason).thenComparingInt(Adjustment::signedVials).thenComparing(Adjustment::note);

  /**
   * Cierra la liquidación: exige las incidencias del período decididas y cada diferencia explicada por
   * completo, registra los ajustes y fija la pertenencia de movimientos y dosis. Todo o nada.
   */
  @Transactional
  public View close(UUID actor, UUID institution, UUID id, String note, List<Adjustment> requested) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    var adjustments = normalized(requested);
    String detail = text(note);
    var h = lockedHeader(institutionId, id);
    if (h.status().equals("CLOSED") && h.finishedBy().equals(actor) && Objects.equals(h.finishNote(), detail)
        && storedAdjustments(id).equals(adjustments)) return view(institutionId, id);
    requireCounted(h);
    lockVaccinator(db, institutionId, h.vaccinator(), true);
    lockCustodies(institutionId, h.vaccinator());

    long pending = pendingIncidents(institutionId, h.vaccinator(), h.cutAt());
    if (pending > 0) throw new IllegalArgumentException(pending == 1
        ? "Hay 1 dosis por conciliar anterior al corte: decídela antes de cerrar."
        : "Hay " + pending + " dosis por conciliar anteriores al corte: decídelas antes de cerrar.");

    var known = new HashSet<UUID>();
    for (var line : lines(h)) {
      known.add(line.custodyId());
      var own = adjustments.stream().filter(a -> a.custodyId().equals(line.custodyId())).toList();
      String lot = line.vaccineName() + ", lote " + line.lotNumber();
      if (line.multidose()) {
        if (!own.isEmpty()) throw new IllegalArgumentException("El consumo multidosis no está activo: " + lot
            + " se documenta sin ajustar existencias.");
        continue;
      }
      int explained = own.stream().mapToInt(Adjustment::signedVials).reduce(0, Math::addExact);
      if (line.difference() == 0 && !own.isEmpty()) throw new IllegalArgumentException(lot + " no tiene diferencia.");
      if (explained != line.difference()) throw new IllegalArgumentException("La diferencia de " + lot + " es "
          + line.difference() + " y las explicaciones suman " + explained + ".");
    }
    if (adjustments.stream().anyMatch(a -> !known.contains(a.custodyId())))
      throw new IllegalArgumentException("Un ajuste no corresponde a los lotes de esta liquidación.");

    // Primero se fijan los movimientos del período; cada ajuste se agrega al registrarse.
    db.update("INSERT INTO app.inventory_liquidation_movements (movement_id, liquidation_id, custody_id) "
        + "SELECT m.id, n.liquidation_id, n.custody_id FROM app.inventory_liquidation_lines n "
        + "JOIN app.inventory_custody_movements m ON m.custody_id = n.custody_id "
        + "WHERE n.liquidation_id = ? AND " + OPEN_PERIOD, id, Timestamp.from(h.cutAt()));
    // Sobrantes antes que faltantes: así ningún saldo intermedio es menor que el final.
    adjustments.stream().sorted(Comparator.comparingInt(Adjustment::signedVials).reversed())
        .forEach(a -> post(h, a, actor));
    db.update("INSERT INTO app.inventory_liquidation_doses (dose_id, liquidation_id, lot_id, category) "
        + "SELECT s.dose_id, ?, s.lot_id, s.category FROM (" + OPEN_DOSES + ") s",
        id, institutionId, h.vaccinator(), Timestamp.from(h.cutAt()));
    db.update("UPDATE app.inventory_liquidations SET status = 'CLOSED', finished_by = ?, "
        + "finished_at = clock_timestamp(), finish_note = ? WHERE id = ?", actor, detail, id);
    return view(institutionId, id);
  }

  /** Anula un conteo equivocado. No mueve existencias; se puede contar de nuevo. */
  @Transactional
  public View cancel(UUID actor, UUID institution, UUID id, String reason) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    String detail = text(reason);
    if (detail == null) throw new IllegalArgumentException("El motivo es obligatorio.");
    var h = lockedHeader(institutionId, id);
    if (h.status().equals("CANCELLED") && h.finishedBy().equals(actor) && detail.equals(h.finishNote()))
      return view(institutionId, id);
    requireCounted(h);
    db.update("UPDATE app.inventory_liquidations SET status = 'CANCELLED', finished_by = ?, "
        + "finished_at = clock_timestamp(), finish_note = ? WHERE id = ?", actor, detail, id);
    return view(institutionId, id);
  }

  private static void requireCounted(Header h) {
    if (h.status().equals("CLOSED")) throw new IllegalArgumentException("La liquidación ya está cerrada.");
    if (h.status().equals("CANCELLED")) throw new IllegalArgumentException("La liquidación está anulada.");
  }

  private static List<Adjustment> normalized(List<Adjustment> requested) {
    var result = new ArrayList<Adjustment>();
    for (var a : requested == null ? List.<Adjustment>of() : requested) {
      Objects.requireNonNull(a.custodyId(), "custodyId");
      String note = text(a.note());
      if (note == null) throw new IllegalArgumentException("Cada explicación necesita una nota.");
      if (a.reason() == null || !REASONS.contains(a.reason())) throw new IllegalArgumentException("Motivo desconocido.");
      if (a.signedVials() == 0) throw new IllegalArgumentException("Una explicación no puede ser de cero frascos.");
      requireDirection(a.reason(), a.signedVials());
      result.add(new Adjustment(a.custodyId(), a.reason(), a.signedVials(), note));
    }
    result.sort(ADJUSTMENT_ORDER);
    return result;
  }

  private static void requireDirection(String reason, int signedVials) {
    if (signedVials > 0 && !SURPLUS_REASONS.contains(reason))
      throw new IllegalArgumentException("Ese motivo solo explica faltantes.");
  }

  private List<Adjustment> storedAdjustments(UUID id) {
    var rows = new ArrayList<>(db.query("SELECT custody_id, reason, signed_vials, note "
        + "FROM app.inventory_liquidation_adjustments WHERE liquidation_id = ?",
        (rs, n) -> new Adjustment(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getString(4)), id));
    rows.sort(ADJUSTMENT_ORDER);
    return rows;
  }

  private void post(Header h, Adjustment a, UUID actor) {
    UUID adjustment = UUID.randomUUID();
    db.update("INSERT INTO app.inventory_liquidation_adjustments (id, liquidation_id, custody_id, reason, signed_vials, "
        + "note, recorded_by) VALUES (?, ?, ?, ?, ?, ?, ?)", adjustment, h.id(), a.custodyId(), a.reason(),
        a.signedVials(), a.note(), actor);
    // La diferencia se aplica al saldo actual, no al contado: puede haber movimientos posteriores al corte.
    Integer held = db.queryForObject("SELECT held_vials FROM app.inventory_custodies WHERE id = ?", Integer.class,
        a.custodyId());
    int updated = Math.addExact(held, a.signedVials());
    if (updated < 0) throw new IllegalArgumentException("El ajuste dejaría la custodia en negativo por movimientos "
        + "posteriores al conteo: anula la liquidación y cuenta de nuevo.");
    UUID movement = UUID.nameUUIDFromBytes(("custody-liquidation:adjustment:" + adjustment).getBytes(StandardCharsets.UTF_8));
    db.update("INSERT INTO app.inventory_custody_movements (id, institution_id, lot_id, vaccinator_id, custody_id, "
        + "kind, vial_count, adjustment_id, note, recorded_by) SELECT ?, institution_id, lot_id, vaccinator_id, id, ?, ?, "
        + "?, ?, ? FROM app.inventory_custodies WHERE id = ?", movement,
        a.signedVials() > 0 ? "CUSTODY_ADJUSTMENT_IN" : "CUSTODY_ADJUSTMENT_OUT", Math.abs(a.signedVials()), adjustment,
        a.note(), actor, a.custodyId());
    db.update("UPDATE app.inventory_custodies SET held_vials = ? WHERE id = ?", updated, a.custodyId());
    db.update("INSERT INTO app.inventory_liquidation_movements (movement_id, liquidation_id, custody_id) VALUES (?, ?, ?)",
        movement, h.id(), a.custodyId());
  }

  // ------------------------------------------------------------------ diferencias sin explicar

  /** Ajuste {@code UNEXPLAINED} en seguimiento. */
  public record Unexplained(UUID adjustmentId, UUID liquidationId, long liquidationNumber, String vaccinatorName,
      String vaccineName, String lotNumber, int signedVials, String note, Instant recordedAt) {}

  @Transactional(readOnly = true)
  public List<Unexplained> unexplained(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query("""
        SELECT a.id, q.id, q.number, u.full_name, v.name, l.lot_number, a.signed_vials, a.note, a.recorded_at
        FROM app.inventory_liquidation_adjustments a
        JOIN app.inventory_liquidations q ON q.id = a.liquidation_id
        JOIN app.inventory_custodies c ON c.id = a.custody_id
        JOIN app.inventory_lots l ON l.id = c.lot_id JOIN app.vaccines v ON v.id = l.vaccine_id
        JOIN app.users u ON u.id = q.vaccinator_id
        WHERE q.institution_id = ? AND a.reason = 'UNEXPLAINED'
          AND NOT EXISTS (SELECT 1 FROM app.inventory_adjustment_explanations e WHERE e.adjustment_id = a.id)
        ORDER BY a.recorded_at, a.id
        """, (rs, n) -> new Unexplained(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3),
            rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7), rs.getString(8),
            rs.getTimestamp(9).toInstant()), institutionId);
  }

  /** Explica después un ajuste «sin explicar». No cambia el acta ni las existencias. */
  @Transactional
  public View explain(UUID actor, UUID institution, UUID id, UUID adjustmentId, String reason, String note) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(id, "id");
    String detail = text(note);
    if (detail == null) throw new IllegalArgumentException("La explicación necesita una nota.");
    if (reason == null || !REASONS.contains(reason) || reason.equals("UNEXPLAINED"))
      throw new IllegalArgumentException("Motivo desconocido.");
    record Row(UUID liquidation, String reason, int signed) {}
    var row = single(db.query("SELECT a.liquidation_id, a.reason, a.signed_vials "
        + "FROM app.inventory_liquidation_adjustments a JOIN app.inventory_liquidations q ON q.id = a.liquidation_id "
        + "WHERE q.institution_id = ? AND a.id = ? FOR UPDATE OF a", (rs, n) -> new Row(rs.getObject(1, UUID.class),
            rs.getString(2), rs.getInt(3)), institutionId, adjustmentId));
    if (row == null) throw new IllegalArgumentException("Ajuste no encontrado.");
    if (!row.reason().equals("UNEXPLAINED")) throw new IllegalArgumentException("El ajuste ya tiene un motivo.");
    requireDirection(reason, row.signed());
    var stored = single(db.query("SELECT id, reason, note, recorded_by FROM app.inventory_adjustment_explanations "
        + "WHERE adjustment_id = ?", (rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
        adjustmentId));
    if (stored == null) {
      db.update("INSERT INTO app.inventory_adjustment_explanations (id, adjustment_id, reason, note, recorded_by) "
          + "VALUES (?, ?, ?, ?, ?)", id, adjustmentId, reason, detail, actor);
    } else if (!stored.equals(List.of(id.toString(), reason, detail, actor.toString()))) {
      throw new IllegalArgumentException("La diferencia ya fue explicada.");
    }
    return view(institutionId, row.liquidation());
  }

  // ------------------------------------------------------------------ consultas

  public record Summary(UUID id, long number, UUID vaccinatorId, String vaccinatorName, UUID campaignId,
      String campaignName, String status, Instant cutAt, String countedByName, String finishedByName, Instant finishedAt) {}

  @Transactional(readOnly = true)
  public List<Summary> list(UUID actor, UUID institution, UUID vaccinator, UUID campaign) {
    return summaries(authorize(actor, institution, "INVENTORY_READ"), vaccinator, campaign);
  }

  @Transactional(readOnly = true)
  public List<Summary> listMine(UUID actor, UUID institution) {
    return summaries(authorize(actor, institution, "ATTENTION_CREATE"), actor, null);
  }

  private List<Summary> summaries(UUID institutionId, UUID vaccinator, UUID campaign) {
    var args = new ArrayList<Object>(List.of(institutionId));
    String where = "";
    if (vaccinator != null) { where += " AND q.vaccinator_id = ?"; args.add(vaccinator); }
    if (campaign != null) { where += " AND q.campaign_id = ?"; args.add(campaign); }
    return db.query(HEADER_SQL + where + " ORDER BY q.number DESC LIMIT 300", (rs, n) -> {
      var h = mapHeader(rs);
      return new Summary(h.id(), h.number(), h.vaccinator(), h.vaccinatorName(), h.campaign(), h.campaignName(),
          h.status(), h.cutAt(), h.countedByName(), h.finishedByName(), h.finishedAt());
    }, args.toArray());
  }

  /** Vacunador con custodia y cuándo se liquidó por última vez. */
  public record VaccinatorStatus(UUID vaccinatorId, String vaccinatorName, int heldVials, int lots,
      Instant lastCutAt, UUID openLiquidationId, long pendingIncidents, long unadoptedAssignments) {}

  @Transactional(readOnly = true)
  public List<VaccinatorStatus> vaccinators(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query("""
        SELECT s.*, u.full_name, (SELECT COUNT(*) %s AND r.institution_id = ? AND r.vaccinator_id = s.vaccinator_id) AS pending
        FROM (
          SELECT c.institution_id, c.vaccinator_id, SUM(c.held_vials) AS held, COUNT(*) FILTER (WHERE c.held_vials > 0) AS lots,
            (SELECT MAX(q.cut_at) FROM app.inventory_liquidations q WHERE q.institution_id = c.institution_id
              AND q.vaccinator_id = c.vaccinator_id AND q.status = 'CLOSED') AS last_cut,
            (SELECT q.id FROM app.inventory_liquidations q WHERE q.institution_id = c.institution_id
              AND q.vaccinator_id = c.vaccinator_id AND q.status = 'COUNTED') AS open_id,
            (SELECT COUNT(*) FROM app.inventory_assignments a WHERE a.institution_id = c.institution_id
              AND a.vaccinator_id = c.vaccinator_id AND a.custody_mode = 'HISTORICAL' AND NOT EXISTS (
                SELECT 1 FROM app.inventory_custody_adoptions d WHERE d.assignment_id = a.id)) AS unadopted
          FROM app.inventory_custodies c WHERE c.institution_id = ? GROUP BY c.institution_id, c.vaccinator_id) s
        JOIN app.users u ON u.id = s.vaccinator_id
        ORDER BY s.last_cut NULLS FIRST, u.full_name
        """.formatted(PENDING_INCIDENTS), (rs, n) -> new VaccinatorStatus(rs.getObject("vaccinator_id", UUID.class),
            rs.getString("full_name"), rs.getInt("held"), rs.getInt("lots"), instant(rs.getTimestamp("last_cut")),
            rs.getObject("open_id", UUID.class), rs.getLong("pending"), rs.getLong("unadopted")),
        institutionId, institutionId);
  }

  public record AdjustmentView(UUID id, String reason, int signedVials, String note, String recordedByName,
      String explanationReason, String explanationNote, String explainedByName, Instant explainedAt) {}

  /**
   * Línea del acta en frascos cerrados: {@code opening + received + adopted − returned − incidents −
   * consumed + reversed = expected}. En multidosis {@code difference} es nula y lo contado es evidencia. En un
   * conteo anulado solo se conserva el saldo del corte. {@code lateMovements}: consumos o reversiones de dosis
   * anteriores al corte recibidos después de él. {@code lateDoses}: dosis anteriores al corte recibidas ya
   * cerrada, sin descuento automático. {@code priorCorrections}: consumos o reversiones de este período que
   * corresponden a dosis de un corte anterior.
   */
  public record Line(UUID custodyId, UUID lotId, String vaccineName, String lotNumber, LocalDate expiresOn,
      int dosesPerVial, boolean multidose, boolean expired, int opening, int received, int adopted, int returned,
      int incidents, int consumed, int reversed, int lateMovements, int priorCorrections, int expected, int counted, Integer difference,
      int openVials, int exhaustedVials, int discardedVials, int discardedDoses, int returnsInTransit,
      int toReceive, long lateDoses, List<AdjustmentView> adjustments) {}

  /** Dosis del período por vacuna y lote ({@code null} = sin identificar). Nunca se suman con los frascos. */
  public record DoseTotals(String vaccineName, String lotNumber, long consumed, long documented, long multidosePending,
      long cancelled) {}

  public record View(UUID id, long number, UUID vaccinatorId, String vaccinatorName, UUID campaignId,
      String campaignName, String status, Instant previousCutAt, Instant cutAt, UUID countedBy, String countedByName,
      String countNote, UUID finishedBy, String finishedByName, Instant finishedAt, String finishNote,
      long pendingIncidents, List<Line> lines, List<DoseTotals> doses) {}

  @Transactional(readOnly = true)
  public View get(UUID actor, UUID institution, UUID id) {
    return view(authorize(actor, institution, "INVENTORY_READ"), id);
  }

  @Transactional(readOnly = true)
  public View getMine(UUID actor, UUID institution, UUID id) {
    var view = view(authorize(actor, institution, "ATTENTION_CREATE"), id);
    if (!view.vaccinatorId().equals(actor)) throw new IllegalArgumentException("Liquidación no encontrada.");
    return view;
  }

  private View view(UUID institutionId, UUID id) {
    var h = header(institutionId, id);
    if (h == null) throw new IllegalArgumentException("Liquidación no encontrada.");
    long pending = h.status().equals("COUNTED") ? pendingIncidents(institutionId, h.vaccinator(), h.cutAt()) : 0;
    return new View(h.id(), h.number(), h.vaccinator(), h.vaccinatorName(), h.campaign(), h.campaignName(), h.status(),
        h.previousCutAt(), h.cutAt(), h.countedBy(), h.countedByName(), h.countNote(), h.finishedBy(), h.finishedByName(),
        h.finishedAt(), h.finishNote(), pending, lines(h), doses(h));
  }

  /** Signo de un movimiento {@code m}; replica {@link CustodyLedgerService#sign}. */
  private static final String SIGNED = "CASE WHEN m.kind IN ('RECEIPT_IN', 'HISTORICAL_OPENING', "
      + "'ADOPTION_CORRECTION_IN', 'CONSUMPTION_REVERSAL_IN', 'CUSTODY_ADJUSTMENT_IN') THEN m.vial_count "
      + "ELSE -m.vial_count END";

  /**
   * Movimientos {@code m} de una línea {@code n} sin cerrar: hasta el corte y sin período, o consumos y
   * reversiones posteriores de dosis aplicadas hasta el corte (parámetro).
   */
  private static final String OPEN_PERIOD = "NOT EXISTS (SELECT 1 FROM app.inventory_liquidation_movements x "
      + "WHERE x.movement_id = m.id) AND (m.sequence <= n.cut_sequence OR (m.kind IN ('CONSUMPTION_OPEN', "
      + "'CONSUMPTION_REVERSAL_IN') AND EXISTS (SELECT 1 FROM app.inventory_open_vials o WHERE o.id = m.open_vial_id "
      + "AND o.opened_at <= ?)))";

  /**
   * Dosis hasta el corte que no pertenecen a otro período (institución, vacunador, corte). También cuenta la
   * registrada antes del corte con el reloj del móvil adelantado.
   */
  private static final String OPEN_DOSES = """
      SELECT r.dose_id, COALESCE(r.lot_id, d.inventory_lot_id, p.resolved_lot_id) AS lot_id,
        CASE WHEN d.status = 'CANCELLED' OR t.status = 'CANCELLED' THEN 'CANCELLED'
          WHEN r.outcome = 'MULTIDOSE_PENDING' THEN 'MULTIDOSE_PENDING'
          WHEN r.outcome = 'CONSUMED' OR EXISTS (SELECT 1 FROM app.inventory_dose_resolution_actions a
            WHERE a.dose_id = r.dose_id AND a.action = 'CONSUME_NOW') THEN 'CONSUMED'
          ELSE 'DOCUMENTED' END AS category
      FROM app.inventory_dose_resolutions r
      JOIN app.applied_doses d ON d.id = r.dose_id JOIN app.attentions t ON t.id = d.attention_id
      LEFT JOIN app.clinical_provisional_lots p ON p.id = d.provisional_lot_id
      WHERE r.institution_id = ? AND r.vaccinator_id = ? AND LEAST(r.applied_at, r.recorded_at) <= ?
        AND NOT EXISTS (SELECT 1 FROM app.inventory_liquidation_doses x WHERE x.dose_id = r.dose_id)
      """;

  /** Dosis por decidir: incidencia abierta o consumo de una dosis anulada sin revisar. */
  private static final String PENDING_INCIDENTS = """
      FROM app.inventory_dose_resolutions r
      JOIN app.applied_doses d ON d.id = r.dose_id JOIN app.attentions t ON t.id = d.attention_id
      WHERE ((r.outcome = 'INCIDENT' AND NOT EXISTS (SELECT 1 FROM app.inventory_dose_resolution_actions a
          WHERE a.dose_id = r.dose_id AND a.action IN ('CONSUME_NOW', 'DOCUMENT')))
        OR ((d.status = 'CANCELLED' OR t.status = 'CANCELLED') AND (r.outcome = 'CONSUMED' OR EXISTS (
            SELECT 1 FROM app.inventory_dose_resolution_actions a WHERE a.dose_id = r.dose_id AND a.action = 'CONSUME_NOW'))
          AND NOT EXISTS (SELECT 1 FROM app.inventory_dose_resolution_actions a
            WHERE a.dose_id = r.dose_id AND a.action IN ('REVERSE', 'KEEP'))))
      """;

  private long pendingIncidents(UUID institutionId, UUID vaccinator, Instant cutAt) {
    Long n = db.queryForObject("SELECT COUNT(*) " + PENDING_INCIDENTS + " AND r.institution_id = ? "
        + "AND r.vaccinator_id = ? AND LEAST(r.applied_at, r.recorded_at) <= ?", Long.class, institutionId, vaccinator,
        Timestamp.from(cutAt));
    return n == null ? 0 : n;
  }

  private List<Line> lines(Header h) {
    boolean closed = h.status().equals("CLOSED");
    boolean cancelled = h.status().equals("CANCELLED");
    var adjustments = new HashMap<UUID, List<AdjustmentView>>();
    db.query("""
        SELECT a.custody_id, a.id, a.reason, a.signed_vials, a.note, u.full_name, e.reason, e.note, w.full_name, e.recorded_at
        FROM app.inventory_liquidation_adjustments a JOIN app.users u ON u.id = a.recorded_by
        LEFT JOIN app.inventory_adjustment_explanations e ON e.adjustment_id = a.id
        LEFT JOIN app.users w ON w.id = e.recorded_by
        WHERE a.liquidation_id = ? ORDER BY a.recorded_at, a.id
        """, rs -> {
          adjustments.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(new AdjustmentView(
              rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getString(5), rs.getString(6),
              rs.getString(7), rs.getString(8), rs.getString(9), instant(rs.getTimestamp(10))));
        }, h.id());
    var args = new ArrayList<Object>();
    String membership;
    if (closed) {
      membership = "EXISTS (SELECT 1 FROM app.inventory_liquidation_movements x WHERE x.movement_id = m.id "
          + "AND x.liquidation_id = n.liquidation_id)";
    } else if (cancelled) {
      membership = "false";
    } else {
      membership = OPEN_PERIOD;
      args.add(Timestamp.from(h.cutAt()));
    }
    args.add(h.id());
    LocalDate cutDay = LocalDate.ofInstant(h.cutAt(), BOGOTA);
    return db.query("""
        SELECT n.*, v.name AS vaccine_name, l.lot_number, l.expires_on, l.doses_per_vial, s.*,
          (SELECT COUNT(*) FROM app.inventory_dose_resolutions r WHERE r.liquidation_id = n.liquidation_id
            AND r.lot_id = n.lot_id) AS late_doses
        FROM app.inventory_liquidation_lines n
        JOIN app.inventory_lots l ON l.id = n.lot_id JOIN app.vaccines v ON v.id = l.vaccine_id
        CROSS JOIN LATERAL (
          SELECT COALESCE(SUM(m.vial_count) FILTER (WHERE m.kind = 'RECEIPT_IN'), 0) AS received,
            COALESCE(SUM(%s) FILTER (WHERE m.kind IN ('HISTORICAL_OPENING', 'ADOPTION_CORRECTION_IN',
              'ADOPTION_CORRECTION_OUT')), 0) AS adopted,
            COALESCE(SUM(m.vial_count) FILTER (WHERE m.kind = 'RETURN_OUT'), 0) AS returned,
            COALESCE(SUM(m.vial_count) FILTER (WHERE m.kind = 'INCIDENT_OUT'), 0) AS incidents,
            COALESCE(SUM(m.vial_count) FILTER (WHERE m.kind = 'CONSUMPTION_OPEN'), 0) AS consumed,
            COALESCE(SUM(m.vial_count) FILTER (WHERE m.kind = 'CONSUMPTION_REVERSAL_IN'), 0) AS reversed,
            COUNT(*) FILTER (WHERE m.sequence > n.cut_sequence AND m.adjustment_id IS NULL) AS late,
            COUNT(*) FILTER (WHERE EXISTS (SELECT 1 FROM app.inventory_open_vials o
              JOIN app.inventory_liquidations q ON q.id = n.liquidation_id
              JOIN app.inventory_liquidations p ON p.id = q.previous_id
              WHERE o.id = m.open_vial_id AND o.opened_at <= p.cut_at)) AS prior_corrections
          FROM app.inventory_custody_movements m WHERE m.custody_id = n.custody_id AND %s) s
        WHERE n.liquidation_id = ? ORDER BY v.name, l.expires_on, l.lot_number, n.custody_id
        """.formatted(SIGNED, membership), (rs, i) -> {
          UUID custody = rs.getObject("custody_id", UUID.class);
          boolean multidose = rs.getBoolean("multidose");
          int opening = rs.getInt("opening_vials"), received = rs.getInt("received"), adopted = rs.getInt("adopted");
          int returned = rs.getInt("returned"), incidents = rs.getInt("incidents"), consumed = rs.getInt("consumed");
          int reversed = rs.getInt("reversed"), counted = rs.getInt("counted_vials");
          int expected = cancelled ? rs.getInt("expected_at_cut")
              : opening + received + adopted - returned - incidents - consumed + reversed;
          var expires = rs.getObject("expires_on", LocalDate.class);
          return new Line(custody, rs.getObject("lot_id", UUID.class), rs.getString("vaccine_name"),
              rs.getString("lot_number"), expires, rs.getInt("doses_per_vial"), multidose, expires.isBefore(cutDay), opening,
              received, adopted, returned, incidents, consumed, reversed, rs.getInt("late"),
              rs.getInt("prior_corrections"), expected, counted,
              multidose ? null : counted - expected, rs.getInt("open_vials"),
              rs.getInt("exhausted_vials"), rs.getInt("discarded_vials"), rs.getInt("discarded_doses"),
              rs.getInt("returns_in_transit"), rs.getInt("to_receive"), rs.getLong("late_doses"),
              adjustments.getOrDefault(custody, List.of()));
        }, args.toArray());
  }

  private List<DoseTotals> doses(Header h) {
    if (h.status().equals("CANCELLED")) return List.of();
    boolean closed = h.status().equals("CLOSED");
    String source = closed ? "SELECT dose_id, lot_id, category FROM app.inventory_liquidation_doses WHERE liquidation_id = ?"
        : OPEN_DOSES;
    Object[] args = closed ? new Object[] {h.id()}
        : new Object[] {h.institution(), h.vaccinator(), Timestamp.from(h.cutAt())};
    return db.query("""
        SELECT d.vaccine_name_snapshot, l.lot_number, COUNT(*) FILTER (WHERE s.category = 'CONSUMED'),
          COUNT(*) FILTER (WHERE s.category = 'DOCUMENTED'), COUNT(*) FILTER (WHERE s.category = 'MULTIDOSE_PENDING'),
          COUNT(*) FILTER (WHERE s.category = 'CANCELLED')
        FROM (%s) s JOIN app.applied_doses d ON d.id = s.dose_id LEFT JOIN app.inventory_lots l ON l.id = s.lot_id
        GROUP BY d.vaccine_name_snapshot, s.lot_id, l.lot_number ORDER BY 1, 2 NULLS LAST
        """.formatted(source), (rs, n) -> new DoseTotals(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4),
            rs.getLong(5), rs.getLong(6)), args);
  }

  // ------------------------------------------------------------------ apoyo

  private record Header(UUID id, long number, UUID institution, UUID vaccinator, String vaccinatorName, UUID campaign,
      String campaignName, String status, Instant previousCutAt, Instant cutAt, UUID countedBy, String countedByName,
      String countNote, UUID finishedBy, String finishedByName, Instant finishedAt, String finishNote) {}

  private static final String HEADER_SQL = """
      SELECT q.id, q.number, q.institution_id, q.vaccinator_id, u.full_name AS vaccinator_name, q.campaign_id,
        g.name AS campaign_name, q.status, p.cut_at AS previous_cut_at, q.cut_at, q.counted_by,
        k.full_name AS counted_by_name, q.count_note, q.finished_by, f.full_name AS finished_by_name, q.finished_at,
        q.finish_note
      FROM app.inventory_liquidations q
      JOIN app.users u ON u.id = q.vaccinator_id JOIN app.users k ON k.id = q.counted_by
      LEFT JOIN app.users f ON f.id = q.finished_by
      LEFT JOIN app.inventory_liquidations p ON p.id = q.previous_id
      LEFT JOIN app.inventory_campaigns g ON g.id = q.campaign_id
      WHERE q.institution_id = ?""";

  private Header header(UUID institutionId, UUID id) {
    return single(db.query(HEADER_SQL + " AND q.id = ?", (rs, n) -> mapHeader(rs), institutionId, id));
  }

  private Header lockedHeader(UUID institutionId, UUID id) {
    db.query("SELECT id FROM app.inventory_liquidations WHERE institution_id = ? AND id = ? FOR UPDATE",
        rs -> { }, institutionId, id);
    var h = header(institutionId, id);
    if (h == null) throw new IllegalArgumentException("Liquidación no encontrada.");
    return h;
  }

  private static Header mapHeader(ResultSet rs) throws SQLException {
    return new Header(rs.getObject("id", UUID.class), rs.getLong("number"), rs.getObject("institution_id", UUID.class),
        rs.getObject("vaccinator_id", UUID.class), rs.getString("vaccinator_name"), rs.getObject("campaign_id", UUID.class),
        rs.getString("campaign_name"), rs.getString("status"), instant(rs.getTimestamp("previous_cut_at")),
        instant(rs.getTimestamp("cut_at")), rs.getObject("counted_by", UUID.class), rs.getString("counted_by_name"),
        rs.getString("count_note"), rs.getObject("finished_by", UUID.class), rs.getString("finished_by_name"),
        instant(rs.getTimestamp("finished_at")), rs.getString("finish_note"));
  }

  private void lockCustodies(UUID institutionId, UUID vaccinator) {
    db.query("SELECT id FROM app.inventory_custodies WHERE institution_id = ? AND vaccinator_id = ? "
        + "ORDER BY id FOR UPDATE", rs -> { }, institutionId, vaccinator);
  }

  private UUID openLiquidation(UUID institutionId, UUID vaccinator) {
    return single(db.query("SELECT id FROM app.inventory_liquidations WHERE institution_id = ? AND vaccinator_id = ? "
        + "AND status = 'COUNTED'", (rs, n) -> rs.getObject(1, UUID.class), institutionId, vaccinator));
  }

  /** El vacunador puede estar inactivo: su custodia también se liquida. */
  private void requireMember(UUID institutionId, UUID vaccinator) {
    Objects.requireNonNull(vaccinator, "vaccinatorId");
    if (!exists("SELECT COUNT(*) FROM app.inventory_custodies WHERE institution_id = ? AND vaccinator_id = ?",
        institutionId, vaccinator)) throw new IllegalArgumentException("El vacunador no tiene custodia en la institución.");
  }

  private boolean exists(String sql, Object... args) {
    Long n = db.queryForObject(sql, Long.class, args);
    return n != null && n > 0;
  }

  private UUID authorize(UUID actor, UUID institution, String permission) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, permission), institution);
  }

  private static Instant instant(Timestamp value) {
    return value == null ? null : value.toInstant();
  }

  private static String text(String value) {
    if (value == null || value.isBlank()) return null;
    String text = value.trim();
    if (text.length() > 1000) throw new IllegalArgumentException("El texto admite hasta 1000 caracteres.");
    return text;
  }

  private static <T> T single(List<T> rows) {
    return rows.isEmpty() ? null : rows.getFirst();
  }
}
