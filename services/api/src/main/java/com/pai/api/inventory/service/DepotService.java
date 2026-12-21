package com.pai.api.inventory.service;

import com.pai.api.catalog.service.VaccineStorageConditionService;
import com.pai.api.catalog.service.VaccineStorageConditionService.StorageRange;
import com.pai.api.identity.service.DataScope;
import com.pai.api.inventory.domain.DepotLedger;
import com.pai.api.shared.security.PermissionGuard;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Depósito institucional (etapa 1, docs/trazabilidad-biologicos/17): ingresos documentados,
 * bajas, cuarentena, conteo físico con ajustes, alertas de vencimiento y kardex.
 *
 * <p>Los saldos del lote cambian solo con movimientos del libro: cada operación trae su UUID,
 * bloquea los lotes que toca ({@code FOR UPDATE}, en orden de id) y un reintento con los mismos
 * datos devuelve el resultado ya registrado. Reutilizar un UUID con otros datos se rechaza.
 */
@Service
public class DepotService {
  private static final ZoneId OPERATIONAL_ZONE = ZoneId.of("America/Bogota");
  private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);
  private static final Set<String> SOURCES =
      Set.of("SECRETARIA_SALUD", "MINISTERIO", "COMPRA", "TRASLADO", "DONACION", "OTRO");
  private static final int MAX_INTAKE_LINES = 100;

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;
  private final InventoryService inventory;
  private final Clock clock;
  private final VaccineStorageConditionService storage;
  private final List<Integer> alertDays;

  @Autowired
  public DepotService(JdbcTemplate db, PermissionGuard guard, DataScope scope, InventoryService inventory,
      VaccineStorageConditionService storage,
      @Value("${app.inventory.expiry-alert-days:90,60,30}") List<Integer> alertDays) {
    this(db, guard, scope, inventory, Clock.systemUTC(), storage, alertDays);
  }

  DepotService(JdbcTemplate db, PermissionGuard guard, DataScope scope, InventoryService inventory,
      Clock clock, VaccineStorageConditionService storage, List<Integer> alertDays) {
    if (alertDays.isEmpty() || alertDays.stream().anyMatch(d -> d == null || d <= 0))
      throw new IllegalStateException("Los umbrales de alerta de vencimiento deben ser positivos.");
    this.db = db;
    this.guard = guard;
    this.scope = scope;
    this.inventory = inventory;
    this.clock = clock;
    this.storage = storage;
    this.alertDays = alertDays.stream().sorted(Comparator.reverseOrder()).toList();
  }

  // ---------------------------------------------------------------------------------------------
  // Ingreso documentado
  // ---------------------------------------------------------------------------------------------

  /** Lote nuevo declarado dentro de un ingreso. */
  public record NewLot(UUID id, UUID vaccineId, String manufacturer, String lotNumber,
      LocalDate expiresOn, int dosesPerVial) {}

  /** Línea del ingreso: un lote existente ({@code lotId}) o uno nuevo ({@code newLot}). */
  public record IntakeLine(UUID movementId, UUID lotId, NewLot newLot, int vials) {}

  /** Documento de recepción institucional. */
  public record IntakeCommand(UUID id, String source, String supplier, String documentNumber,
      Instant receivedAt, BigDecimal arrivalTemperature, String temperatureDecision, String note,
      List<IntakeLine> lines) {}

  /** Línea registrada con el saldo al que ingresó. */
  public record IntakeLineView(UUID movementId, UUID lotId, String vaccineName, String manufacturer,
      String lotNumber, LocalDate expiresOn, int dosesPerVial, int vials, String balance) {}

  /** Ingreso registrado; {@code warnings} solo se informa al registrarlo. */
  public record IntakeView(UUID id, String source, String supplier, String documentNumber,
      Instant receivedAt, BigDecimal arrivalTemperature, String temperatureDecision,
      BigDecimal appliedMinCelsius, BigDecimal appliedMaxCelsius, String note,
      UUID recordedBy, Instant recordedAt, int totalVials, List<IntakeLineView> lines,
      List<String> warnings) {}

  /** Resumen de un ingreso para listados. */
  public record IntakeSummary(UUID id, String source, String supplier, String documentNumber,
      Instant receivedAt, BigDecimal arrivalTemperature, String temperatureDecision,
      UUID recordedBy, int lineCount, int totalVials) {}

  /**
   * Registra un ingreso completo en una sola transacción: todas las líneas o ninguna.
   *
   * <p>El rango de temperatura es el de la condición de conservación de los biológicos del
   * ingreso (catálogo): todos deben compartirla, y un biológico especial sin condición definida
   * no se admite. Si la temperatura de llegada está fuera de ese rango se exige decidir:
   * {@code ACCEPTED} (con observación que lo justifique) o {@code QUARANTINED}, que ingresa
   * todos los frascos al saldo en cuarentena.
   */
  @Transactional
  public IntakeView registerIntake(UUID actor, UUID institution, IntakeCommand command) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(command, "command");
    Objects.requireNonNull(command.id(), "id");
    var lines = validateIntakeLines(command.lines());
    var range = storageRange(institutionId, lines);
    var header = validateIntakeHeader(command, range);
    // Serializa ingresos y creación de lotes de la institución, incluidos los reintentos.
    lockInstitution(institutionId);
    var existing = findIntake(institutionId, command.id());
    if (existing != null) {
      requireSameIntake(existing, header, lines, actor);
      return existing;
    }
    LocalDate today = today();
    String balance = "QUARANTINED".equals(header.decision()) ? DepotLedger.QUARANTINE : DepotLedger.AVAILABLE;
    db.update("""
        INSERT INTO app.inventory_intakes (id, institution_id, source, supplier, document_number,
          received_at, arrival_temperature, temperature_decision, note, recorded_by,
          applied_min_celsius, applied_max_celsius)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, command.id(), institutionId, header.source(), header.supplier(), header.documentNumber(),
        Timestamp.from(header.receivedAt()), header.temperature(), header.decision(), header.note(), actor,
        range.min(), range.max());
    var existingLots = lines.stream().map(IntakeLine::lotId).filter(Objects::nonNull)
        .sorted().toList();
    Map<UUID, LotState> locked = new HashMap<>();
    for (UUID lotId : existingLots) locked.put(lotId, lockLot(institutionId, lotId));
    var warnings = new ArrayList<String>();
    for (var line : lines) {
      UUID lotId;
      LocalDate expiresOn;
      String label;
      if (line.newLot() != null) {
        var lot = line.newLot();
        inventory.requireVaccineEnabled(institutionId, lot.vaccineId());
        rejectDuplicateIdentity(institutionId, lot);
        if (inventory.validateOrInsertLot(actor, institutionId, lot.id(), lot.vaccineId(),
            lot.manufacturer(), lot.lotNumber(), lot.expiresOn(), lot.dosesPerVial()))
          throw new IllegalArgumentException("El identificador del lote nuevo ya está registrado.");
        lotId = lot.id();
        expiresOn = lot.expiresOn();
        label = lot.lotNumber().trim();
        locked.put(lotId, new LotState(lotId, lot.vaccineId(), lot.lotNumber().trim(), lot.expiresOn(), 0, 0));
      } else {
        var lot = locked.get(line.lotId());
        inventory.requireVaccineEnabled(institutionId, lot.vaccineId());
        lotId = lot.id();
        expiresOn = lot.expiresOn();
        label = lot.lotNumber();
      }
      if (expiresOn.isBefore(today))
        throw new IllegalArgumentException("El lote " + label + " está vencido y no puede ingresar.");
      long daysLeft = ChronoUnit.DAYS.between(today, expiresOn);
      if (daysLeft <= alertDays.getFirst())
        warnings.add("El lote " + label + " vence en " + daysLeft + " días.");
      insertMovement(institutionId, line.movementId(), lotId, null, "ENTRY", balance, line.vials(),
          header.receivedAt(), actor, intakeMovementNote(header), null, null, command.id(), null, null);
      var state = locked.get(lotId);
      var updated = state.apply(DepotLedger.effect("ENTRY", balance, line.vials()));
      saveBalances(institutionId, updated);
      locked.put(lotId, updated);
      if (line.newLot() != null)
        db.update("INSERT INTO app.inventory_lot_creation_operations (lot_id, institution_id, kind, movement_id, created_by) "
            + "VALUES (?, ?, 'LOT_WITH_ENTRY', ?, ?)", lotId, institutionId, line.movementId(), actor);
    }
    if (header.decision() != null)
      warnings.add("Temperatura de llegada fuera del rango " + range + ".");
    var view = findIntake(institutionId, command.id());
    return new IntakeView(view.id(), view.source(), view.supplier(), view.documentNumber(),
        view.receivedAt(), view.arrivalTemperature(), view.temperatureDecision(),
        view.appliedMinCelsius(), view.appliedMaxCelsius(), view.note(),
        view.recordedBy(), view.recordedAt(), view.totalVials(), view.lines(), List.copyOf(warnings));
  }

  private record IntakeHeader(String source, String supplier, String documentNumber, Instant receivedAt,
      BigDecimal temperature, String decision, String note) {}

  /** Rango común de los biológicos del ingreso; rechaza mezclas y condiciones sin definir. */
  private StorageRange storageRange(UUID institutionId, List<IntakeLine> lines) {
    var ranges = new java.util.LinkedHashSet<StorageRange>();
    for (var line : lines) {
      UUID vaccineId = line.newLot() != null ? line.newLot().vaccineId() : lotVaccine(institutionId, line.lotId());
      ranges.add(storage.rangeFor(vaccineId));
    }
    if (ranges.size() > 1)
      throw new IllegalArgumentException("El ingreso mezcla biológicos con condiciones de conservación distintas ("
          + ranges.stream().map(StorageRange::toString).collect(java.util.stream.Collectors.joining(", "))
          + "): regístralos en ingresos separados.");
    return ranges.iterator().next();
  }

  private UUID lotVaccine(UUID institutionId, UUID lotId) {
    var rows = db.query("SELECT vaccine_id FROM app.inventory_lots WHERE institution_id = ? AND id = ?",
        (rs, n) -> rs.getObject("vaccine_id", UUID.class), institutionId, lotId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Lote no encontrado en la institución.");
    return rows.getFirst();
  }

  private IntakeHeader validateIntakeHeader(IntakeCommand command, StorageRange range) {
    if (command.source() == null || !SOURCES.contains(command.source()))
      throw new IllegalArgumentException("Procedencia del ingreso inválida.");
    String supplier = boundedText(command.supplier(), 200, "La entidad que entrega es obligatoria.");
    String document = optionalText(command.documentNumber(), 100);
    Instant receivedAt = notFuture(command.receivedAt(), "receivedAt");
    String note = optionalText(command.note(), 1000);
    BigDecimal temperature = command.arrivalTemperature() == null ? null
        : command.arrivalTemperature().setScale(1, java.math.RoundingMode.HALF_UP);
    if (temperature != null && (temperature.compareTo(BigDecimal.valueOf(-100)) < 0
        || temperature.compareTo(BigDecimal.valueOf(60)) > 0))
      throw new IllegalArgumentException("La temperatura de llegada no es válida.");
    boolean outOfRange = temperature != null && !range.contains(temperature);
    String decision = null;
    if (outOfRange) {
      decision = command.temperatureDecision();
      if (!"ACCEPTED".equals(decision) && !"QUARANTINED".equals(decision))
        throw new IllegalArgumentException("La temperatura de llegada está fuera del rango " + range
            + ": indica si se acepta o se ingresa a cuarentena.");
      if ("ACCEPTED".equals(decision) && note == null)
        throw new IllegalArgumentException("Para aceptar una llegada fuera de rango, justifícalo en las observaciones.");
    }
    return new IntakeHeader(command.source(), supplier, document, receivedAt, temperature, decision, note);
  }

  private List<IntakeLine> validateIntakeLines(List<IntakeLine> lines) {
    if (lines == null || lines.isEmpty()) throw new IllegalArgumentException("El ingreso necesita al menos una línea.");
    if (lines.size() > MAX_INTAKE_LINES) throw new IllegalArgumentException("El ingreso tiene demasiadas líneas.");
    var movements = new HashSet<UUID>();
    var lots = new HashSet<UUID>();
    for (var line : lines) {
      Objects.requireNonNull(line, "line");
      Objects.requireNonNull(line.movementId(), "movementId");
      positive(line.vials());
      if ((line.lotId() == null) == (line.newLot() == null))
        throw new IllegalArgumentException("Cada línea indica un lote existente o un lote nuevo, no ambos.");
      if (line.newLot() != null) {
        var lot = line.newLot();
        Objects.requireNonNull(lot.id(), "newLot.id");
        Objects.requireNonNull(lot.vaccineId(), "newLot.vaccineId");
        Objects.requireNonNull(lot.expiresOn(), "newLot.expiresOn");
        boundedText(lot.manufacturer(), 200, "El laboratorio es obligatorio.");
        boundedText(lot.lotNumber(), 200, "El número de lote es obligatorio.");
        if (lot.dosesPerVial() <= 0) throw new IllegalArgumentException("Las dosis por frasco deben ser positivas.");
      }
      if (!movements.add(line.movementId()))
        throw new IllegalArgumentException("Hay líneas con el mismo identificador de movimiento.");
      UUID lot = line.lotId() != null ? line.lotId() : line.newLot().id();
      if (!lots.add(lot)) throw new IllegalArgumentException("Registra cada lote en una sola línea del ingreso.");
    }
    return List.copyOf(lines);
  }

  private void requireSameIntake(IntakeView stored, IntakeHeader header, List<IntakeLine> lines, UUID actor) {
    boolean sameHeader = stored.source().equals(header.source()) && stored.supplier().equals(header.supplier())
        && Objects.equals(stored.documentNumber(), header.documentNumber())
        && stored.receivedAt().equals(header.receivedAt())
        && (stored.arrivalTemperature() == null ? header.temperature() == null
            : header.temperature() != null && stored.arrivalTemperature().compareTo(header.temperature()) == 0)
        && Objects.equals(stored.temperatureDecision(), header.decision())
        && Objects.equals(stored.note(), header.note()) && stored.recordedBy().equals(actor);
    var storedLines = new HashSet<String>();
    stored.lines().forEach(l -> storedLines.add(l.movementId() + "|" + l.lotId() + "|" + l.vials()));
    var requested = new HashSet<String>();
    lines.forEach(l -> requested.add(l.movementId() + "|"
        + (l.lotId() != null ? l.lotId() : l.newLot().id()) + "|" + l.vials()));
    if (!sameHeader || !storedLines.equals(requested))
      throw new IllegalArgumentException("Identificador de ingreso usado con datos diferentes.");
  }

  private static String intakeMovementNote(IntakeHeader header) {
    String note = "Ingreso: " + header.supplier()
        + (header.documentNumber() == null ? "" : " · " + header.documentNumber());
    return note.length() > 1000 ? note.substring(0, 1000) : note;
  }

  private void rejectDuplicateIdentity(UUID institutionId, NewLot lot) {
    Integer found = db.queryForObject("""
        SELECT count(*) FROM app.inventory_lots
        WHERE institution_id = ? AND vaccine_id = ? AND lower(btrim(manufacturer)) = lower(btrim(?))
          AND lower(btrim(lot_number)) = lower(btrim(?))
        """, Integer.class, institutionId, lot.vaccineId(), lot.manufacturer(), lot.lotNumber());
    if (found != null && found > 0)
      throw new IllegalArgumentException("El lote " + lot.lotNumber().trim()
          + " ya existe para esa vacuna y laboratorio: selecciónalo como lote existente.");
  }

  /** Lista los ingresos documentados, del más reciente al más antiguo. */
  @Transactional(readOnly = true)
  public List<IntakeSummary> listIntakes(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query("""
        SELECT i.id, i.source, i.supplier, i.document_number, i.received_at, i.arrival_temperature,
          i.temperature_decision, i.recorded_by,
          (SELECT count(*) FROM app.inventory_movements m
            WHERE m.institution_id = i.institution_id AND m.intake_id = i.id) AS line_count,
          (SELECT COALESCE(SUM(m.vial_count), 0) FROM app.inventory_movements m
            WHERE m.institution_id = i.institution_id AND m.intake_id = i.id) AS total_vials
        FROM app.inventory_intakes i
        WHERE i.institution_id = ?
        ORDER BY i.received_at DESC, i.id
        """, (rs, n) -> new IntakeSummary(rs.getObject("id", UUID.class), rs.getString("source"),
            rs.getString("supplier"), rs.getString("document_number"),
            rs.getTimestamp("received_at").toInstant(), rs.getBigDecimal("arrival_temperature"),
            rs.getString("temperature_decision"), rs.getObject("recorded_by", UUID.class),
            rs.getInt("line_count"), rs.getInt("total_vials")), institutionId);
  }

  /** Detalle de un ingreso con sus líneas. */
  @Transactional(readOnly = true)
  public IntakeView getIntake(UUID actor, UUID institution, UUID intakeId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    var intake = findIntake(institutionId, Objects.requireNonNull(intakeId, "intakeId"));
    if (intake == null) throw new IllegalArgumentException("Ingreso no encontrado en la institución.");
    return intake;
  }

  private IntakeView findIntake(UUID institutionId, UUID intakeId) {
    var lines = db.query("""
        SELECT m.id, m.lot_id, v.name AS vaccine_name, l.manufacturer, l.lot_number, l.expires_on,
          l.doses_per_vial, m.vial_count, m.balance
        FROM app.inventory_movements m
        JOIN app.inventory_lots l ON l.id = m.lot_id AND l.institution_id = m.institution_id
        JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE m.institution_id = ? AND m.intake_id = ?
        ORDER BY v.name, l.lot_number, m.id
        """, (rs, n) -> new IntakeLineView(rs.getObject("id", UUID.class), rs.getObject("lot_id", UUID.class),
            rs.getString("vaccine_name"), rs.getString("manufacturer"), rs.getString("lot_number"),
            rs.getObject("expires_on", LocalDate.class), rs.getInt("doses_per_vial"),
            rs.getInt("vial_count"), rs.getString("balance")), institutionId, intakeId);
    var rows = db.query("""
        SELECT id, source, supplier, document_number, received_at, arrival_temperature,
          temperature_decision, applied_min_celsius, applied_max_celsius, note, recorded_by, recorded_at
        FROM app.inventory_intakes WHERE institution_id = ? AND id = ?
        """, (rs, n) -> new IntakeView(rs.getObject("id", UUID.class), rs.getString("source"),
            rs.getString("supplier"), rs.getString("document_number"),
            rs.getTimestamp("received_at").toInstant(), rs.getBigDecimal("arrival_temperature"),
            rs.getString("temperature_decision"), rs.getBigDecimal("applied_min_celsius"),
            rs.getBigDecimal("applied_max_celsius"), rs.getString("note"),
            rs.getObject("recorded_by", UUID.class), rs.getTimestamp("recorded_at").toInstant(),
            lines.stream().mapToInt(IntakeLineView::vials).sum(), List.copyOf(lines), List.of()),
        institutionId, intakeId);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  // ---------------------------------------------------------------------------------------------
  // Bajas y cuarentena
  // ---------------------------------------------------------------------------------------------

  /** Movimiento del libro tal como se registró. */
  public record DepotMovement(UUID id, UUID lotId, String kind, String balance, int vials,
      String reason, String note, String evidence, Instant occurredAt, UUID recordedBy,
      Instant recordedAt, int availableAfter, int quarantinedAfter) {}

  /**
   * Da de baja frascos del saldo disponible o del saldo en cuarentena.
   * {@code EXPIRED} solo se admite si el lote ya venció (fecha de Bogotá).
   */
  @Transactional
  public DepotMovement writeOff(UUID actor, UUID institution, UUID id, UUID lotId, String balance,
      int vials, String reason, String note, String evidence, Instant occurredAt) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    String target = requireBalance(balance);
    if (reason == null || !DepotLedger.WRITE_OFF_REASONS.contains(reason))
      throw new IllegalArgumentException("Motivo de baja inválido.");
    var request = new MovementRequest(id, lotId, null, "WRITE_OFF", target, vials, reason,
        boundedText(note, 1000, "La baja necesita una observación."), optionalText(evidence, 500),
        notFuture(occurredAt, "occurredAt"), null);
    return applyMovement(institutionId, actor, request, lot -> {
      if ("EXPIRED".equals(reason) && !lot.expiresOn().isBefore(today()))
        throw new IllegalArgumentException("El lote no está vencido: elige otro motivo de baja.");
    });
  }

  /** Retiene frascos disponibles; mientras estén en cuarentena no se pueden despachar. */
  @Transactional
  public DepotMovement quarantine(UUID actor, UUID institution, UUID id, UUID lotId, int vials,
      String reason, String note, Instant occurredAt) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    if (reason == null || !DepotLedger.QUARANTINE_REASONS.contains(reason))
      throw new IllegalArgumentException("Motivo de cuarentena inválido.");
    var request = new MovementRequest(id, lotId, null, "QUARANTINE_IN", DepotLedger.AVAILABLE, vials, reason,
        boundedText(note, 1000, "La cuarentena necesita una observación."), null,
        notFuture(occurredAt, "occurredAt"), null);
    return applyMovement(institutionId, actor, request, lot -> {});
  }

  /** Devuelve frascos de cuarentena al saldo disponible. Exige soporte y que el lote no esté vencido. */
  @Transactional
  public DepotMovement releaseQuarantine(UUID actor, UUID institution, UUID id, UUID lotId, int vials,
      String evidence, String note, Instant occurredAt) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    var request = new MovementRequest(id, lotId, null, "QUARANTINE_RELEASE", DepotLedger.AVAILABLE, vials, null,
        boundedText(note, 1000, "La liberación necesita una observación."),
        boundedText(evidence, 500, "La liberación necesita el soporte (concepto técnico o documento)."),
        notFuture(occurredAt, "occurredAt"), null);
    return applyMovement(institutionId, actor, request, lot -> {
      if (lot.expiresOn().isBefore(today()))
        throw new IllegalArgumentException("El lote está vencido: no se puede liberar, solo dar de baja.");
    });
  }

  /**
   * Frascos en cuarentena que todavía no se recibieron en el saldo del depósito. {@code origin}:
   * {@code RETURN} (devolución confirmada como no apta) o {@code FIELD} (cuarentena reportada por el
   * vacunador; {@code confirmed*} son entonces los datos de su reporte).
   */
  public record QuarantinedReturn(UUID eventId, UUID assignmentId, UUID lotId, String vaccineName,
      String lotNumber, LocalDate expiresOn, int vials, UUID confirmedBy, Instant confirmedAt,
      String confirmationNote, String origin) {}

  /** Devoluciones {@code RETURN_QUARANTINED} y novedades {@code INCIDENT_QUARANTINED} sin incorporar. */
  @Transactional(readOnly = true)
  public List<QuarantinedReturn> listPendingQuarantinedReturns(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query("""
        SELECT e.id, e.assignment_id, e.lot_id, v.name AS vaccine_name, l.lot_number, l.expires_on,
          e.vial_count, COALESCE(e.confirmed_by, e.reported_by) AS confirmed_by,
          COALESCE(e.confirmed_at, e.reported_at) AS confirmed_at,
          COALESCE(e.confirmation_note, e.report_note) AS confirmation_note,
          CASE e.status WHEN 'INCIDENT_QUARANTINED' THEN 'FIELD' ELSE 'RETURN' END AS origin
        FROM app.inventory_custody_events e
        JOIN app.inventory_lots l ON l.id = e.lot_id AND l.institution_id = e.institution_id
        JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE e.institution_id = ? AND e.status IN ('RETURN_QUARANTINED', 'INCIDENT_QUARANTINED')
          AND NOT EXISTS (SELECT 1 FROM app.inventory_movements m WHERE m.custody_event_id = e.id)
        ORDER BY COALESCE(e.confirmed_at, e.reported_at), e.id
        """, (rs, n) -> new QuarantinedReturn(rs.getObject("id", UUID.class),
            rs.getObject("assignment_id", UUID.class), rs.getObject("lot_id", UUID.class),
            rs.getString("vaccine_name"), rs.getString("lot_number"),
            rs.getObject("expires_on", LocalDate.class), rs.getInt("vial_count"),
            rs.getObject("confirmed_by", UUID.class), rs.getTimestamp("confirmed_at").toInstant(),
            rs.getString("confirmation_note"), rs.getString("origin")), institutionId);
  }

  /**
   * Incorpora al saldo en cuarentena una devolución confirmada como {@code RETURN_QUARANTINED} o los frascos
   * que el vacunador reportó en cuarentena ({@code INCIDENT_QUARANTINED}); estos ya salieron de su custodia.
   * Cada registro se incorpora una sola vez y por su cantidad completa.
   */
  @Transactional
  public DepotMovement incorporateQuarantinedReturn(UUID actor, UUID institution, UUID id,
      UUID custodyEventId, String note) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(custodyEventId, "custodyEventId");
    var events = db.query("""
        SELECT lot_id, assignment_id, vial_count, status FROM app.inventory_custody_events
        WHERE institution_id = ? AND id = ?
        """, (rs, n) -> new CustodyEvent(rs.getObject("lot_id", UUID.class),
            rs.getObject("assignment_id", UUID.class), rs.getInt("vial_count"), rs.getString("status")),
        institutionId, custodyEventId);
    if (events.isEmpty()) throw new IllegalArgumentException("Devolución no encontrada en la institución.");
    var event = events.getFirst();
    if (!"RETURN_QUARANTINED".equals(event.status()) && !"INCIDENT_QUARANTINED".equals(event.status()))
      throw new IllegalArgumentException("Solo se incorporan frascos registrados en cuarentena.");
    var request = new MovementRequest(id, event.lotId(), event.assignmentId(), "QUARANTINE_RETURN",
        DepotLedger.AVAILABLE, event.vials(), null,
        boundedText(note, 1000, "La incorporación necesita una observación."), null, now(), custodyEventId);
    return applyMovement(institutionId, actor, request, lot -> {
      Integer used = db.queryForObject("SELECT count(*) FROM app.inventory_movements WHERE custody_event_id = ?",
          Integer.class, custodyEventId);
      if (used != null && used > 0)
        throw new IllegalArgumentException("La devolución ya fue incorporada al depósito.");
    });
  }

  private record CustodyEvent(UUID lotId, UUID assignmentId, int vials, String status) {}

  private record MovementRequest(UUID id, UUID lotId, UUID assignmentId, String kind, String balance,
      int vials, String reason, String note, String evidence, Instant occurredAt, UUID custodyEventId) {}

  private DepotMovement applyMovement(UUID institutionId, UUID actor, MovementRequest request,
      java.util.function.Consumer<LotState> rule) {
    Objects.requireNonNull(request.id(), "id");
    Objects.requireNonNull(request.lotId(), "lotId");
    positive(request.vials());
    var lot = lockLot(institutionId, request.lotId());
    var stored = findMovement(institutionId, request.id());
    if (stored != null) {
      boolean same = stored.kind().equals(request.kind()) && stored.lotId().equals(request.lotId())
          && stored.balance().equals(request.balance()) && stored.vials() == request.vials()
          && Objects.equals(stored.reason(), request.reason()) && stored.note().equals(request.note())
          && Objects.equals(stored.evidence(), request.evidence()) && stored.recordedBy().equals(actor)
          && (request.custodyEventId() != null
              || stored.occurredAt().equals(request.occurredAt().truncatedTo(ChronoUnit.MICROS)));
      if (!same) throw new IllegalArgumentException("Identificador de movimiento usado con datos diferentes.");
      return stored;
    }
    rule.accept(lot);
    var updated = lot.apply(DepotLedger.effect(request.kind(), request.balance(), request.vials()));
    if (updated.available() < 0 || updated.quarantined() < 0)
      throw new IllegalArgumentException(DepotLedger.QUARANTINE.equals(request.balance())
          || "QUARANTINE_RELEASE".equals(request.kind())
          ? "La cantidad supera los frascos en cuarentena del lote."
          : "La cantidad supera los frascos disponibles del lote.");
    insertMovement(institutionId, request.id(), request.lotId(), request.assignmentId(), request.kind(),
        request.balance(), request.vials(), request.occurredAt(), actor, request.note(), request.reason(),
        request.evidence(), null, null, request.custodyEventId());
    saveBalances(institutionId, updated);
    return findMovement(institutionId, request.id());
  }

  // ---------------------------------------------------------------------------------------------
  // Conteo físico y ajustes
  // ---------------------------------------------------------------------------------------------

  /** Línea del conteo: el saldo esperado se fija al registrar lo contado. */
  public record CountLine(UUID lotId, String vaccineName, String manufacturer, String lotNumber,
      LocalDate expiresOn, int currentAvailable, int currentQuarantined, Integer expectedAvailable,
      Integer expectedQuarantined, Integer countedAvailable, Integer countedQuarantined,
      UUID countedBy, Instant countedAt, boolean stale) {}

  /** Conteo con sus líneas. */
  public record CountView(UUID id, UUID vaccineId, String status, String note, UUID startedBy,
      Instant startedAt, UUID finishedBy, Instant finishedAt, List<CountLine> lines,
      List<DepotMovement> adjustments) {}

  /** Resumen de conteo para listados. */
  public record CountSummary(UUID id, UUID vaccineId, String status, UUID startedBy, Instant startedAt,
      UUID finishedBy, Instant finishedAt, int lineCount, int countedLines, int adjustmentCount) {}

  /** Motivo de un ajuste al cerrar el conteo. */
  public record CountDecision(UUID lotId, String reason, String note) {}

  /**
   * Abre un conteo con los lotes que tienen saldo o que aún no vencen. Solo puede haber
   * un conteo abierto por institución; reintentar con el mismo id devuelve el conteo.
   */
  @Transactional
  public CountView startCount(UUID actor, UUID institution, UUID id, UUID vaccineId, String note) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(id, "id");
    String detail = optionalText(note, 1000);
    lockInstitution(institutionId);
    var existing = db.query("SELECT vaccine_id, note, started_by FROM app.inventory_counts WHERE institution_id = ? AND id = ?",
        (rs, n) -> new Object[] {rs.getObject("vaccine_id", UUID.class), rs.getString("note"),
            rs.getObject("started_by", UUID.class)}, institutionId, id);
    if (!existing.isEmpty()) {
      var row = existing.getFirst();
      if (!Objects.equals(row[0], vaccineId) || !Objects.equals(row[1], detail) || !Objects.equals(row[2], actor))
        throw new IllegalArgumentException("Identificador de conteo usado con datos diferentes.");
      return countView(institutionId, id);
    }
    Integer open = db.queryForObject("SELECT count(*) FROM app.inventory_counts WHERE institution_id = ? AND status = 'OPEN'",
        Integer.class, institutionId);
    if (open != null && open > 0)
      throw new IllegalArgumentException("Ya hay un conteo abierto: ciérralo o cancélalo antes de iniciar otro.");
    db.update("INSERT INTO app.inventory_counts (id, institution_id, vaccine_id, status, note, started_by) "
        + "VALUES (?, ?, ?, 'OPEN', ?, ?)", id, institutionId, vaccineId, detail, actor);
    int lines = db.update("""
        INSERT INTO app.inventory_count_lines (institution_id, count_id, lot_id)
        SELECT l.institution_id, ?, l.id FROM app.inventory_lots l
        WHERE l.institution_id = ? AND (CAST(? AS UUID) IS NULL OR l.vaccine_id = ?)
          AND (l.available_vials + l.quarantined_vials > 0 OR l.expires_on >= ?)
        """, id, institutionId, vaccineId, vaccineId, today());
    if (lines == 0) throw new IllegalArgumentException("No hay lotes para contar con ese filtro.");
    return countView(institutionId, id);
  }

  /** Registra lo contado de un lote; se puede corregir mientras el conteo esté abierto. */
  @Transactional
  public CountView recordCount(UUID actor, UUID institution, UUID countId, UUID lotId,
      int countedAvailable, int countedQuarantined) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    if (countedAvailable < 0 || countedQuarantined < 0)
      throw new IllegalArgumentException("El conteo no puede ser negativo.");
    requireOpenCount(institutionId, countId);
    var lot = lockLot(institutionId, lotId);
    int updated = db.update("""
        UPDATE app.inventory_count_lines SET expected_available = ?, expected_quarantined = ?,
          counted_available = ?, counted_quarantined = ?, counted_by = ?, counted_at = CURRENT_TIMESTAMP
        WHERE institution_id = ? AND count_id = ? AND lot_id = ?
        """, lot.available(), lot.quarantined(), countedAvailable, countedQuarantined, actor,
        institutionId, countId, lotId);
    if (updated == 0) throw new IllegalArgumentException("El lote no forma parte de este conteo.");
    return countView(institutionId, countId);
  }

  /**
   * Cierra el conteo y genera un ajuste por cada diferencia. Si un lote tuvo movimientos
   * después de contarlo, se rechaza el cierre y se pide recontarlo.
   */
  @Transactional
  public CountView closeCount(UUID actor, UUID institution, UUID countId, List<CountDecision> decisions) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    String status = lockCount(institutionId, countId);
    if ("CLOSED".equals(status)) return countView(institutionId, countId);
    if (!"OPEN".equals(status)) throw new IllegalArgumentException("El conteo fue cancelado.");
    Map<UUID, CountDecision> byLot = new HashMap<>();
    for (var decision : decisions == null ? List.<CountDecision>of() : decisions) {
      Objects.requireNonNull(decision.lotId(), "lotId");
      if (byLot.put(decision.lotId(), decision) != null)
        throw new IllegalArgumentException("Hay motivos repetidos para un mismo lote.");
    }
    var lines = db.query("""
        SELECT lot_id, expected_available, expected_quarantined, counted_available, counted_quarantined
        FROM app.inventory_count_lines
        WHERE institution_id = ? AND count_id = ? AND counted_available IS NOT NULL
        ORDER BY lot_id
        """, (rs, n) -> new CountedLine(rs.getObject("lot_id", UUID.class), rs.getInt("expected_available"),
            rs.getInt("expected_quarantined"), rs.getInt("counted_available"),
            rs.getInt("counted_quarantined")), institutionId, countId);
    if (lines.isEmpty()) throw new IllegalArgumentException("Registra al menos un lote o cancela el conteo.");
    var stale = new TreeSet<String>();
    var states = new HashMap<UUID, LotState>();
    for (var line : lines) {
      var lot = lockLot(institutionId, line.lotId());
      states.put(line.lotId(), lot);
      if (lot.available() != line.expectedAvailable() || lot.quarantined() != line.expectedQuarantined())
        stale.add(lot.lotNumber());
    }
    if (!stale.isEmpty())
      throw new IllegalArgumentException("Hubo movimientos después de contar estos lotes; recuéntalos: "
          + String.join(", ", stale) + ".");
    Instant at = now();
    for (var line : lines) {
      var lot = states.get(line.lotId());
      int diffAvailable = line.countedAvailable() - lot.available();
      int diffQuarantined = line.countedQuarantined() - lot.quarantined();
      if (diffAvailable == 0 && diffQuarantined == 0) continue;
      var decision = byLot.get(line.lotId());
      if (decision == null || decision.reason() == null || !DepotLedger.ADJUSTMENT_REASONS.contains(decision.reason()))
        throw new IllegalArgumentException("Indica el motivo de la diferencia del lote " + lot.lotNumber() + ".");
      String note = boundedText(decision.note(), 1000,
          "Explica la diferencia del lote " + lot.lotNumber() + ".");
      lot = adjust(institutionId, actor, countId, lot, DepotLedger.AVAILABLE, diffAvailable, decision.reason(), note, at);
      lot = adjust(institutionId, actor, countId, lot, DepotLedger.QUARANTINE, diffQuarantined, decision.reason(), note, at);
      saveBalances(institutionId, lot);
    }
    db.update("UPDATE app.inventory_counts SET status = 'CLOSED', finished_by = ?, finished_at = CURRENT_TIMESTAMP "
        + "WHERE institution_id = ? AND id = ?", actor, institutionId, countId);
    return countView(institutionId, countId);
  }

  private LotState adjust(UUID institutionId, UUID actor, UUID countId, LotState lot, String balance,
      int difference, String reason, String note, Instant at) {
    if (difference == 0) return lot;
    String kind = difference > 0 ? "ADJUSTMENT_IN" : "ADJUSTMENT_OUT";
    int vials = Math.abs(difference);
    // Identificador determinista: un cierre repetido no puede duplicar el ajuste.
    UUID id = UUID.nameUUIDFromBytes(("inventory-count:" + countId + ":" + lot.id() + ":" + balance)
        .getBytes(StandardCharsets.UTF_8));
    insertMovement(institutionId, id, lot.id(), null, kind, balance, vials, at, actor, note, reason,
        null, null, countId, null);
    return lot.apply(DepotLedger.effect(kind, balance, vials));
  }

  /** Cancela un conteo abierto sin generar movimientos. */
  @Transactional
  public CountView cancelCount(UUID actor, UUID institution, UUID countId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    String status = lockCount(institutionId, countId);
    if ("CANCELLED".equals(status)) return countView(institutionId, countId);
    if (!"OPEN".equals(status)) throw new IllegalArgumentException("El conteo ya está cerrado.");
    db.update("UPDATE app.inventory_counts SET status = 'CANCELLED', finished_by = ?, finished_at = CURRENT_TIMESTAMP "
        + "WHERE institution_id = ? AND id = ?", actor, institutionId, countId);
    return countView(institutionId, countId);
  }

  /** Conteos de la institución, del más reciente al más antiguo. */
  @Transactional(readOnly = true)
  public List<CountSummary> listCounts(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query("""
        SELECT c.id, c.vaccine_id, c.status, c.started_by, c.started_at, c.finished_by, c.finished_at,
          (SELECT count(*) FROM app.inventory_count_lines x WHERE x.institution_id = c.institution_id AND x.count_id = c.id) AS line_count,
          (SELECT count(*) FROM app.inventory_count_lines x WHERE x.institution_id = c.institution_id AND x.count_id = c.id
            AND x.counted_available IS NOT NULL) AS counted_lines,
          (SELECT count(*) FROM app.inventory_movements m WHERE m.institution_id = c.institution_id AND m.count_id = c.id) AS adjustments
        FROM app.inventory_counts c WHERE c.institution_id = ?
        ORDER BY c.started_at DESC, c.id
        """, (rs, n) -> new CountSummary(rs.getObject("id", UUID.class), rs.getObject("vaccine_id", UUID.class),
            rs.getString("status"), rs.getObject("started_by", UUID.class),
            rs.getTimestamp("started_at").toInstant(), rs.getObject("finished_by", UUID.class),
            instantOrNull(rs.getTimestamp("finished_at")), rs.getInt("line_count"),
            rs.getInt("counted_lines"), rs.getInt("adjustments")), institutionId);
  }

  /** Detalle del conteo con el saldo actual de cada lote. */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public CountView getCount(UUID actor, UUID institution, UUID countId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return countView(institutionId, countId);
  }

  private record CountedLine(UUID lotId, int expectedAvailable, int expectedQuarantined,
      int countedAvailable, int countedQuarantined) {}

  private void requireOpenCount(UUID institutionId, UUID countId) {
    var rows = db.query("SELECT status FROM app.inventory_counts WHERE institution_id = ? AND id = ? FOR SHARE",
        (rs, n) -> rs.getString("status"), institutionId, Objects.requireNonNull(countId, "countId"));
    if (rows.isEmpty()) throw new IllegalArgumentException("Conteo no encontrado en la institución.");
    if (!"OPEN".equals(rows.getFirst())) throw new IllegalArgumentException("El conteo ya no está abierto.");
  }

  private String lockCount(UUID institutionId, UUID countId) {
    var rows = db.query("SELECT status FROM app.inventory_counts WHERE institution_id = ? AND id = ? FOR UPDATE",
        (rs, n) -> rs.getString("status"), institutionId, Objects.requireNonNull(countId, "countId"));
    if (rows.isEmpty()) throw new IllegalArgumentException("Conteo no encontrado en la institución.");
    return rows.getFirst();
  }

  private CountView countView(UUID institutionId, UUID countId) {
    var lines = db.query("""
        SELECT x.lot_id, v.name AS vaccine_name, l.manufacturer, l.lot_number, l.expires_on,
          l.available_vials, l.quarantined_vials, x.expected_available, x.expected_quarantined,
          x.counted_available, x.counted_quarantined, x.counted_by, x.counted_at
        FROM app.inventory_count_lines x
        JOIN app.inventory_lots l ON l.id = x.lot_id AND l.institution_id = x.institution_id
        JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE x.institution_id = ? AND x.count_id = ?
        ORDER BY v.name, l.expires_on, l.lot_number
        """, (rs, n) -> {
          Integer expectedAvailable = (Integer) rs.getObject("expected_available");
          Integer expectedQuarantined = (Integer) rs.getObject("expected_quarantined");
          int available = rs.getInt("available_vials");
          int quarantined = rs.getInt("quarantined_vials");
          return new CountLine(rs.getObject("lot_id", UUID.class), rs.getString("vaccine_name"),
              rs.getString("manufacturer"), rs.getString("lot_number"),
              rs.getObject("expires_on", LocalDate.class), available, quarantined, expectedAvailable,
              expectedQuarantined, (Integer) rs.getObject("counted_available"),
              (Integer) rs.getObject("counted_quarantined"), rs.getObject("counted_by", UUID.class),
              instantOrNull(rs.getTimestamp("counted_at")),
              expectedAvailable != null && (expectedAvailable != available || expectedQuarantined != quarantined));
        }, institutionId, countId);
    var adjustments = db.query(movementSelect() + " WHERE m.institution_id = ? AND m.count_id = ? ORDER BY m.recorded_at, m.id",
        (rs, n) -> mapMovement(rs, 0, 0), institutionId, countId);
    var rows = db.query("""
        SELECT id, vaccine_id, status, note, started_by, started_at, finished_by, finished_at
        FROM app.inventory_counts WHERE institution_id = ? AND id = ?
        """, (rs, n) -> new CountView(rs.getObject("id", UUID.class), rs.getObject("vaccine_id", UUID.class),
            rs.getString("status"), rs.getString("note"), rs.getObject("started_by", UUID.class),
            rs.getTimestamp("started_at").toInstant(), rs.getObject("finished_by", UUID.class),
            instantOrNull(rs.getTimestamp("finished_at")), List.copyOf(lines), List.copyOf(adjustments)),
        institutionId, countId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Conteo no encontrado en la institución.");
    return rows.getFirst();
  }

  // ---------------------------------------------------------------------------------------------
  // Vista del depósito, kardex y alertas
  // ---------------------------------------------------------------------------------------------

  /**
   * Saldos de un lote. {@code inTransitVials} son frascos despachados sin recepción ni diferencia
   * resuelta; {@code inCustodyVials} es la suma de los saldos de custodia (doc 18), que todavía no
   * descuenta el consumo clínico (etapa 3). {@code returnsInTransitVials} son devoluciones declaradas
   * aún no confirmadas en depósito. {@code unadoptedAssignments} cuenta entregas históricas sin adoptar:
   * si es mayor que cero, la custodia del lote es incompleta, no cero.
   */
  public record DepotLot(UUID id, UUID vaccineId, String vaccineName, String manufacturer,
      String lotNumber, LocalDate expiresOn, int dosesPerVial, int availableVials,
      int quarantinedVials, int inTransitVials, int inCustodyVials, long daysToExpiry,
      String expiryLevel, int returnsInTransitVials, int unadoptedAssignments) {}

  /** Lotes del depósito con sus saldos y nivel de alerta de vencimiento. */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<DepotLot> listDepotLots(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    LocalDate today = today();
    return db.query("""
        SELECT l.id, l.vaccine_id, v.name AS vaccine_name, l.manufacturer, l.lot_number, l.expires_on,
          l.doses_per_vial, l.available_vials, l.quarantined_vials,
          COALESCE((SELECT SUM(a.vial_count - a.received_vials - a.resolved_vials)
            FROM app.inventory_assignments a
            WHERE a.institution_id = l.institution_id AND a.lot_id = l.id
              AND a.status IN ('IN_TRANSIT', 'PARTIALLY_RECEIVED')), 0) AS in_transit,
          COALESCE((SELECT SUM(c.held_vials) FROM app.inventory_custodies c
            WHERE c.institution_id = l.institution_id AND c.lot_id = l.id), 0) AS in_custody,
          COALESCE((SELECT SUM(e.vial_count) FROM app.inventory_custody_events e
            WHERE e.institution_id = l.institution_id AND e.lot_id = l.id
              AND e.status = 'RETURN_PENDING'), 0) AS returns_in_transit,
          (SELECT COUNT(*) FROM app.inventory_assignments a
            WHERE a.institution_id = l.institution_id AND a.lot_id = l.id AND a.custody_mode = 'HISTORICAL'
              AND NOT EXISTS (SELECT 1 FROM app.inventory_custody_adoptions d
                WHERE d.assignment_id = a.id)) AS unadopted
        FROM app.inventory_lots l JOIN app.vaccines v ON v.id = l.vaccine_id
        WHERE l.institution_id = ?
        ORDER BY v.name, l.expires_on, l.lot_number
        """, (rs, n) -> {
          LocalDate expiresOn = rs.getObject("expires_on", LocalDate.class);
          long days = ChronoUnit.DAYS.between(today, expiresOn);
          return new DepotLot(rs.getObject("id", UUID.class), rs.getObject("vaccine_id", UUID.class),
              rs.getString("vaccine_name"), rs.getString("manufacturer"), rs.getString("lot_number"),
              expiresOn, rs.getInt("doses_per_vial"), rs.getInt("available_vials"),
              rs.getInt("quarantined_vials"), rs.getInt("in_transit"), rs.getInt("in_custody"), days,
              expiryLevel(days), rs.getInt("returns_in_transit"), rs.getInt("unadopted"));
        }, institutionId);
  }

  /**
   * Lotes vencidos o que vencen dentro del umbral mayor y que aún tienen frascos en depósito,
   * cuarentena, tránsito o custodia. Ordenados por vencimiento.
   */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<DepotLot> listExpiryAlerts(UUID actor, UUID institution) {
    return listDepotLots(actor, institution).stream()
        .filter(l -> l.expiryLevel() != null)
        .filter(l -> l.availableVials() + l.quarantinedVials() + l.inTransitVials() + l.inCustodyVials()
            + l.returnsInTransitVials() > 0 || l.unadoptedAssignments() > 0)
        .sorted(Comparator.comparing(DepotLot::expiresOn).thenComparing(DepotLot::lotNumber))
        .toList();
  }

  /** Umbrales vigentes de alerta, de mayor a menor. */
  public List<Integer> alertDays() {
    return alertDays;
  }

  /** Kardex del lote: movimientos en orden de registro con el saldo corrido de ambos saldos. */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<DepotMovement> kardex(UUID actor, UUID institution, UUID lotId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    Objects.requireNonNull(lotId, "lotId");
    Integer exists = db.queryForObject("SELECT count(*) FROM app.inventory_lots WHERE institution_id = ? AND id = ?",
        Integer.class, institutionId, lotId);
    if (exists == null || exists == 0) throw new IllegalArgumentException("Lote no encontrado en la institución.");
    var raw = db.query(movementSelect() + " WHERE m.institution_id = ? AND m.lot_id = ? ORDER BY m.recorded_at, m.id",
        (rs, n) -> mapMovement(rs, 0, 0), institutionId, lotId);
    var result = new ArrayList<DepotMovement>(raw.size());
    int available = 0;
    int quarantined = 0;
    for (var m : raw) {
      var effect = DepotLedger.effect(m.kind(), m.balance(), m.vials());
      available += effect.available();
      quarantined += effect.quarantined();
      result.add(new DepotMovement(m.id(), m.lotId(), m.kind(), m.balance(), m.vials(), m.reason(), m.note(),
          m.evidence(), m.occurredAt(), m.recordedBy(), m.recordedAt(), available, quarantined));
    }
    return List.copyOf(result);
  }

  private String expiryLevel(long daysToExpiry) {
    if (daysToExpiry < 0) return "EXPIRED";
    String level = null;
    for (int threshold : alertDays) if (daysToExpiry <= threshold) level = "WITHIN_" + threshold;
    return level;
  }

  // ---------------------------------------------------------------------------------------------
  // Utilidades
  // ---------------------------------------------------------------------------------------------

  /** Estado bloqueado de un lote. */
  private record LotState(UUID id, UUID vaccineId, String lotNumber, LocalDate expiresOn,
      int available, int quarantined) {
    LotState apply(DepotLedger.Effect effect) {
      return new LotState(id, vaccineId, lotNumber, expiresOn, available + effect.available(),
          quarantined + effect.quarantined());
    }
  }

  private LotState lockLot(UUID institutionId, UUID lotId) {
    Objects.requireNonNull(lotId, "lotId");
    var rows = db.query("""
        SELECT id, vaccine_id, lot_number, expires_on, available_vials, quarantined_vials
        FROM app.inventory_lots WHERE institution_id = ? AND id = ? FOR UPDATE
        """, (rs, n) -> new LotState(rs.getObject("id", UUID.class), rs.getObject("vaccine_id", UUID.class),
            rs.getString("lot_number"), rs.getObject("expires_on", LocalDate.class),
            rs.getInt("available_vials"), rs.getInt("quarantined_vials")), institutionId, lotId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Lote no encontrado en la institución.");
    return rows.getFirst();
  }

  private void saveBalances(UUID institutionId, LotState lot) {
    if (lot.available() < 0 || lot.quarantined() < 0)
      throw new IllegalStateException("Saldo negativo calculado para el lote " + lot.lotNumber() + ".");
    db.update("UPDATE app.inventory_lots SET available_vials = ?, quarantined_vials = ? WHERE institution_id = ? AND id = ?",
        lot.available(), lot.quarantined(), institutionId, lot.id());
  }

  private void insertMovement(UUID institutionId, UUID id, UUID lotId, UUID assignmentId, String kind,
      String balance, int vials, Instant occurredAt, UUID actor, String note, String reason,
      String evidence, UUID intakeId, UUID countId, UUID custodyEventId) {
    Objects.requireNonNull(id, "movementId");
    db.update("""
        INSERT INTO app.inventory_movements (id, institution_id, lot_id, assignment_id, kind, balance,
          vial_count, occurred_at, recorded_by, note, reason, evidence, intake_id, count_id, custody_event_id)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, id, institutionId, lotId, assignmentId, kind, balance, vials,
        Timestamp.from(occurredAt.truncatedTo(ChronoUnit.MICROS)), actor, note, reason, evidence,
        intakeId, countId, custodyEventId);
  }

  private DepotMovement findMovement(UUID institutionId, UUID id) {
    var rows = db.query(movementSelect() + " WHERE m.institution_id = ? AND m.id = ?",
        (rs, n) -> mapMovement(rs, 0, 0), institutionId, id);
    if (rows.isEmpty()) return null;
    var m = rows.getFirst();
    var lot = db.queryForObject("SELECT available_vials, quarantined_vials FROM app.inventory_lots WHERE institution_id = ? AND id = ?",
        (rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}, institutionId, m.lotId());
    return new DepotMovement(m.id(), m.lotId(), m.kind(), m.balance(), m.vials(), m.reason(), m.note(),
        m.evidence(), m.occurredAt(), m.recordedBy(), m.recordedAt(), lot[0], lot[1]);
  }

  private static String movementSelect() {
    return "SELECT m.id, m.lot_id, m.kind, m.balance, m.vial_count, m.reason, m.note, m.evidence, "
        + "m.occurred_at, m.recorded_by, m.recorded_at FROM app.inventory_movements m";
  }

  private static DepotMovement mapMovement(java.sql.ResultSet rs, int available, int quarantined)
      throws java.sql.SQLException {
    return new DepotMovement(rs.getObject("id", UUID.class), rs.getObject("lot_id", UUID.class),
        rs.getString("kind"), rs.getString("balance"), rs.getInt("vial_count"), rs.getString("reason"),
        rs.getString("note"), rs.getString("evidence"), rs.getTimestamp("occurred_at").toInstant(),
        rs.getObject("recorded_by", UUID.class), rs.getTimestamp("recorded_at").toInstant(),
        available, quarantined);
  }

  private UUID authorize(UUID actor, UUID institution, String permission) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, permission), institution);
  }

  private void lockInstitution(UUID institutionId) {
    var rows = db.query("SELECT id FROM app.institutions WHERE id = ? FOR UPDATE",
        (rs, n) -> rs.getObject("id", UUID.class), institutionId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Institución no encontrada.");
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(OPERATIONAL_ZONE));
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }

  private Instant notFuture(Instant value, String name) {
    Objects.requireNonNull(value, name);
    if (value.isAfter(clock.instant().plus(CLOCK_SKEW)))
      throw new IllegalArgumentException("La fecha no puede estar en el futuro.");
    return value.truncatedTo(ChronoUnit.MICROS);
  }

  private static String requireBalance(String balance) {
    if (!DepotLedger.AVAILABLE.equals(balance) && !DepotLedger.QUARANTINE.equals(balance))
      throw new IllegalArgumentException("Saldo inválido: usa AVAILABLE o QUARANTINE.");
    return balance;
  }

  private static void positive(int value) {
    if (value <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
  }

  private static String boundedText(String text, int max, String missing) {
    if (text == null || text.isBlank()) throw new IllegalArgumentException(missing);
    String value = text.trim();
    if (value.length() > max) throw new IllegalArgumentException("El texto supera " + max + " caracteres.");
    return value;
  }

  private static String optionalText(String text, int max) {
    if (text == null || text.isBlank()) return null;
    String value = text.trim();
    if (value.length() > max) throw new IllegalArgumentException("El texto supera " + max + " caracteres.");
    return value;
  }

  private static Instant instantOrNull(Timestamp value) {
    return value == null ? null : value.toInstant();
  }
}
