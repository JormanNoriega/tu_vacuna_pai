package com.pai.api.inventory.service;

import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consultas de la jornada: progreso, avisos y estado de las cuentas (etapa 5, doc 21 §7 y §9).
 *
 * <p>Frascos y dosis van por separado y no se calcula un sobrante: la custodia del vacunador no pertenece a
 * la jornada. Solo cuentan atenciones finalizadas y dosis vigentes.
 */
@Service
public class CampaignProgressService {
  private static final int MAX_NOTICES = 200;
  private static final String DAY = "(t.attention_date AT TIME ZONE 'America/Bogota')::date";

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;

  public CampaignProgressService(JdbcTemplate db, PermissionGuard guard, DataScope scope) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
  }

  // ------------------------------------------------------------------ administración

  public record PlaceProgress(UUID id, String name, String kind, String municipalityName, String departmentName,
      Double latitude, Double longitude, boolean active, List<UUID> vaccinatorIds, long attentions, long people, long doses) {}

  /**
   * @param inTeam falso si registró atenciones sin pertenecer al equipo
   * @param accounts {@code NOT_NEEDED} (no movió vacunas), {@code PENDING}, {@code REVIEWED} u {@code OUTDATED}
   *     (liquidó, pero hay registros o recepciones posteriores)
   */
  public record Member(UUID vaccinatorId, String name, boolean inTeam, List<UUID> placeIds, long attentions, long people,
      long doses, Instant lastRecordAt, int deliveredVials, int receivedVials, boolean pendingReceipt,
      Long liquidationNumber, UUID liquidationId, String accounts, boolean removable) {}

  /** {@code consumedVials} nulo: el consumo no está activo en la institución, no hay dato. */
  public record Totals(long attentions, long people, long doses, int deliveredVials, int receivedVials,
      Long consumedVials, long pendingIncidents, long dosesWithoutEffect, long multidosePending) {}

  public record Day(LocalDate day, long attentions, long doses) {}

  public record VaccineDoses(String vaccineName, long doses) {}

  /** {@code kind}: LATE, OUT_OF_DATES, NOT_IN_TEAM, UNKNOWN_PLACE o UNKNOWN_CAMPAIGN. */
  public record Notice(UUID attentionId, Long consecutive, Instant attentionDate, String vaccinatorName, String kind) {}

  /** {@code accounts}: OPEN (sin finalizar), PENDING, REVIEWED u OUTDATED. */
  public record Detail(UUID id, String name, String location, LocalDate startsOn, LocalDate endsOn, String status,
      Integer goalPeople, Instant finishedAt, String finishedByName, String accounts, Instant lastRecordAt, Totals totals,
      List<PlaceProgress> places, List<Member> team, List<Day> days, List<VaccineDoses> vaccines, long noticeCount,
      List<Notice> notices) {}

  private record Header(String name, String location, LocalDate startsOn, LocalDate endsOn, String status,
      Integer goalPeople, Instant finishedAt, String finishedByName) {}

  @Transactional(readOnly = true)
  public Detail detail(UUID actor, UUID institution, UUID campaignId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    var rows = db.query("SELECT g.*, u.full_name FROM app.inventory_campaigns g LEFT JOIN app.users u ON u.id = g.finished_by "
        + "WHERE g.institution_id = ? AND g.id = ?", (rs, n) -> new Header(rs.getString("name"), rs.getString("location"),
            rs.getObject("starts_on", LocalDate.class), rs.getObject("ends_on", LocalDate.class), rs.getString("status"),
            (Integer) rs.getObject("goal_people"), instant(rs, "finished_at"), rs.getString("full_name")),
        institutionId, campaignId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Jornada no encontrada en la institución.");
    Header h = rows.getFirst();
    var team = team(institutionId, campaignId);
    return new Detail(campaignId, h.name(), h.location(), h.startsOn(), h.endsOn(), h.status(), h.goalPeople(),
        h.finishedAt(), h.finishedByName(), accounts(h.status(), team), lastRecord(institutionId, campaignId),
        totals(institutionId, campaignId, team), places(institutionId, campaignId), team, days(institutionId, campaignId),
        vaccines(institutionId, campaignId), noticeCount(institutionId, campaignId), notices(institutionId, campaignId));
  }

  static String accounts(String status, List<Member> team) {
    if (!status.equals("FINISHED")) return "OPEN";
    var states = team.stream().map(Member::accounts).collect(Collectors.toSet());
    if (states.contains("OUTDATED")) return "OUTDATED";
    return states.contains("PENDING") ? "PENDING" : "REVIEWED";
  }

  /**
   * Corte válido: liquidación cerrada y asociada a la jornada, posterior a la última recepción y a la última
   * atención de la persona en ella. Como en la etapa 4, un teléfono adelantado no mueve la fecha más allá del
   * momento en que se recibió el registro. Una dosis tardía sin decidir (AFTER_LIQUIDATION) también la reabre.
   */
  private List<Member> team(UUID institutionId, UUID campaignId) {
    return db.query("""
        WITH g AS (SELECT ?::uuid AS institution_id, ?::uuid AS campaign_id),
        att AS (
          SELECT t.professional_id AS vaccinator_id, MAX(t.created_at) AS last_record,
            MAX(LEAST(t.attention_date, t.created_at)) FILTER (WHERE t.status <> 'CANCELLED') AS last_activity,
            COUNT(*) FILTER (WHERE t.status = 'COMPLETED') AS attentions,
            COUNT(DISTINCT t.patient_id) FILTER (WHERE t.status = 'COMPLETED') AS people
          FROM app.attentions t JOIN g USING (institution_id, campaign_id) GROUP BY 1),
        dos AS (
          SELECT t.professional_id AS vaccinator_id,
            COUNT(*) FILTER (WHERE d.status = 'REGISTERED' AND t.status = 'COMPLETED') AS doses,
            MAX(LEAST(d.application_date, d.created_at)) AS last_dose,
            BOOL_OR(r.reason = 'AFTER_LIQUIDATION' AND NOT EXISTS (
              SELECT 1 FROM app.inventory_dose_resolution_actions a WHERE a.dose_id = d.id
                AND a.action IN ('CONSUME_NOW', 'DOCUMENT'))) AS late_pending
          FROM app.attentions t JOIN g USING (institution_id, campaign_id) JOIN app.applied_doses d ON d.attention_id = t.id
          LEFT JOIN app.inventory_dose_resolutions r ON r.dose_id = d.id GROUP BY 1),
        dlv AS (
          SELECT a.vaccinator_id, SUM(a.vial_count) AS delivered, SUM(a.received_vials) AS received,
            BOOL_OR(a.status = 'IN_TRANSIT') AS pending_receipt,
            MAX(COALESCE((SELECT MAX(i.received_at) FROM app.inventory_receipts i
              WHERE i.institution_id = a.institution_id AND i.assignment_id = a.id), a.received_at)) AS last_receipt
          FROM app.inventory_assignments a JOIN g USING (institution_id, campaign_id) GROUP BY 1),
        liq AS (
          SELECT DISTINCT ON (q.vaccinator_id) q.vaccinator_id, q.id, q.number, q.cut_at
          FROM app.inventory_liquidations q JOIN g USING (institution_id, campaign_id) WHERE q.status = 'CLOSED'
          ORDER BY q.vaccinator_id, q.number DESC),
        team AS (
          SELECT p.vaccinator_id FROM app.inventory_campaign_participants p JOIN g USING (institution_id, campaign_id)),
        everyone AS (SELECT vaccinator_id FROM team UNION SELECT vaccinator_id FROM att UNION SELECT vaccinator_id FROM dlv)
        SELECT u.id, u.full_name, team.vaccinator_id IS NOT NULL AS in_team,
          ARRAY(SELECT s.place_id FROM app.inventory_campaign_place_assignments s JOIN g USING (campaign_id)
            WHERE s.vaccinator_id = u.id ORDER BY s.place_id) AS places,
          COALESCE(att.attentions, 0) AS attentions, COALESCE(att.people, 0) AS people, COALESCE(dos.doses, 0) AS doses,
          att.last_record, COALESCE(dlv.delivered, 0) AS delivered, COALESCE(dlv.received, 0) AS received,
          COALESCE(dlv.pending_receipt, false) AS pending_receipt, liq.id AS liquidation_id, liq.number AS liquidation_number,
          CASE
            WHEN att.vaccinator_id IS NULL AND dlv.vaccinator_id IS NULL THEN 'NOT_NEEDED'
            WHEN liq.id IS NULL THEN 'PENDING'
            WHEN COALESCE(dos.late_pending, false) OR COALESCE(dlv.pending_receipt, false)
              OR liq.cut_at < GREATEST(att.last_activity, dos.last_dose, dlv.last_receipt) THEN 'OUTDATED'
            ELSE 'REVIEWED' END AS accounts,
          team.vaccinator_id IS NOT NULL AND att.vaccinator_id IS NULL AND dlv.vaccinator_id IS NULL
            AND NOT EXISTS (SELECT 1 FROM app.inventory_liquidations q JOIN g USING (institution_id, campaign_id)
              WHERE q.vaccinator_id = u.id) AS removable
        FROM everyone e JOIN app.users u ON u.id = e.vaccinator_id
        LEFT JOIN team ON team.vaccinator_id = u.id
        LEFT JOIN att ON att.vaccinator_id = u.id LEFT JOIN dos ON dos.vaccinator_id = u.id
        LEFT JOIN dlv ON dlv.vaccinator_id = u.id LEFT JOIN liq ON liq.vaccinator_id = u.id
        ORDER BY u.full_name, u.id""",
        (rs, n) -> new Member(rs.getObject("id", UUID.class), rs.getString("full_name"), rs.getBoolean("in_team"),
            uuids(rs, "places"), rs.getLong("attentions"), rs.getLong("people"), rs.getLong("doses"),
            instant(rs, "last_record"), rs.getInt("delivered"), rs.getInt("received"), rs.getBoolean("pending_receipt"),
            (Long) rs.getObject("liquidation_number"), rs.getObject("liquidation_id", UUID.class), rs.getString("accounts"),
            rs.getBoolean("removable")), institutionId, campaignId);
  }

  private Totals totals(UUID institutionId, UUID campaignId, List<Member> team) {
    boolean active = count("SELECT COUNT(*) FROM app.inventory_consumption_settings WHERE institution_id = ? "
        + "AND enabled_at <= clock_timestamp()", institutionId) > 0;
    long people = count("SELECT COUNT(DISTINCT patient_id) FROM app.attentions WHERE institution_id = ? "
        + "AND campaign_id = ? AND status = 'COMPLETED'", institutionId, campaignId);
    // Un frasco cuenta una sola vez: lo abre la resolución o, si fue incidencia, la acción que lo consumió.
    Long consumed = !active ? null : (Long) count("""
        SELECT COUNT(DISTINCT v.id) FROM app.attentions t JOIN app.applied_doses d ON d.attention_id = t.id
        JOIN app.inventory_dose_resolutions r ON r.dose_id = d.id
        LEFT JOIN app.inventory_dose_resolution_actions a ON a.dose_id = d.id AND a.action = 'CONSUME_NOW'
        JOIN app.inventory_open_vials v ON v.id IN (r.open_vial_id, a.open_vial_id) AND v.status <> 'REVERSED'
        WHERE t.institution_id = ? AND t.campaign_id = ?""", institutionId, campaignId);
    return db.queryForObject("""
        SELECT COUNT(*) FILTER (WHERE x.state = 'PENDING'), COUNT(*) FILTER (WHERE x.state = 'NO_EFFECT'),
          COUNT(*) FILTER (WHERE x.state = 'MULTIDOSE')
        FROM (SELECT CASE
            WHEN r.outcome = 'INCIDENT' AND NOT EXISTS (SELECT 1 FROM app.inventory_dose_resolution_actions a
              WHERE a.dose_id = d.id AND a.action IN ('CONSUME_NOW', 'DOCUMENT')) THEN 'PENDING'
            WHEN d.status = 'CANCELLED' OR t.status <> 'COMPLETED' THEN NULL
            WHEN r.outcome = 'MULTIDOSE_PENDING' THEN 'MULTIDOSE'
            WHEN r.dose_id IS NULL OR EXISTS (SELECT 1 FROM app.inventory_dose_resolution_actions a
              WHERE a.dose_id = d.id AND a.action = 'DOCUMENT') THEN 'NO_EFFECT' END AS state
          FROM app.attentions t JOIN app.applied_doses d ON d.attention_id = t.id
          LEFT JOIN app.inventory_dose_resolutions r ON r.dose_id = d.id
          WHERE t.institution_id = ? AND t.campaign_id = ?) x""",
        (rs, n) -> new Totals(team.stream().mapToLong(Member::attentions).sum(), people,
            team.stream().mapToLong(Member::doses).sum(), team.stream().mapToInt(Member::deliveredVials).sum(),
            team.stream().mapToInt(Member::receivedVials).sum(), consumed, rs.getLong(1), rs.getLong(2), rs.getLong(3)),
        institutionId, campaignId);
  }

  private List<PlaceProgress> places(UUID institutionId, UUID campaignId) {
    return db.query("""
        SELECT p.id, p.name, p.kind, m.name AS municipality_name, dp.name AS department_name, p.latitude, p.longitude,
          p.active, ARRAY(SELECT s.vaccinator_id FROM app.inventory_campaign_place_assignments s
            WHERE s.campaign_id = c.campaign_id AND s.place_id = p.id ORDER BY s.vaccinator_id) AS vaccinators,
          COUNT(DISTINCT t.id) AS attentions, COUNT(DISTINCT t.patient_id) AS people, COUNT(d.id) AS doses
        FROM app.inventory_campaign_places c JOIN app.institution_places p ON p.id = c.place_id
        JOIN app.geo_municipalities m ON m.id = p.municipality_id JOIN app.geo_departments dp ON dp.id = m.department_id
        LEFT JOIN app.attentions t ON t.institution_id = c.institution_id AND t.campaign_id = c.campaign_id
          AND t.campaign_place_id = p.id AND t.status = 'COMPLETED'
        LEFT JOIN app.applied_doses d ON d.attention_id = t.id AND d.status = 'REGISTERED'
        WHERE c.institution_id = ? AND c.campaign_id = ?
        GROUP BY c.campaign_id, p.id, m.id, dp.id ORDER BY m.name, p.name, p.id""",
        (rs, n) -> new PlaceProgress(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("kind"),
            rs.getString("municipality_name"), rs.getString("department_name"), (Double) rs.getObject("latitude"),
            (Double) rs.getObject("longitude"), rs.getBoolean("active"), uuids(rs, "vaccinators"),
            rs.getLong("attentions"), rs.getLong("people"), rs.getLong("doses")), institutionId, campaignId);
  }

  private List<Day> days(UUID institutionId, UUID campaignId) {
    return db.query("SELECT " + DAY + ", COUNT(DISTINCT t.id), COUNT(d.id) FROM app.attentions t "
        + "LEFT JOIN app.applied_doses d ON d.attention_id = t.id AND d.status = 'REGISTERED' WHERE t.institution_id = ? "
        + "AND t.campaign_id = ? AND t.status = 'COMPLETED' GROUP BY 1 ORDER BY 1",
        (rs, n) -> new Day(rs.getObject(1, LocalDate.class), rs.getLong(2), rs.getLong(3)), institutionId, campaignId);
  }

  private List<VaccineDoses> vaccines(UUID institutionId, UUID campaignId) {
    return db.query("SELECT MIN(d.vaccine_name_snapshot), COUNT(*) FROM app.attentions t JOIN app.applied_doses d "
        + "ON d.attention_id = t.id WHERE t.institution_id = ? AND t.campaign_id = ? AND t.status = 'COMPLETED' "
        + "AND d.status = 'REGISTERED' GROUP BY d.vaccine_id ORDER BY 2 DESC, 1",
        (rs, n) -> new VaccineDoses(rs.getString(1), rs.getLong(2)), institutionId, campaignId);
  }

  private Instant lastRecord(UUID institutionId, UUID campaignId) {
    var last = db.queryForObject("SELECT MAX(created_at) FROM app.attentions WHERE institution_id = ? AND campaign_id = ?",
        Timestamp.class, institutionId, campaignId);
    return last == null ? null : last.toInstant();
  }

  /** El lugar desconocido deja de avisarse al ponerle un lugar o cambiar la jornada. */
  private static final String NOTICES = """
      FROM app.attentions t JOIN app.inventory_campaigns g ON g.institution_id = t.institution_id AND g.id = t.campaign_id
      JOIN app.users u ON u.id = t.professional_id
      CROSS JOIN LATERAL (VALUES
        ('LATE', g.finished_at IS NOT NULL AND t.created_at > g.finished_at),
        ('OUT_OF_DATES', (t.attention_date AT TIME ZONE 'America/Bogota')::date NOT BETWEEN g.starts_on AND g.ends_on),
        ('NOT_IN_TEAM', NOT EXISTS (SELECT 1 FROM app.inventory_campaign_participants p
          WHERE p.campaign_id = g.id AND p.vaccinator_id = t.professional_id)),
        ('UNKNOWN_PLACE', t.campaign_place_id IS NULL AND EXISTS (SELECT 1 FROM app.attention_campaign_changes c
          WHERE c.attention_id = t.id AND c.kind = 'UNRESOLVED' AND c.campaign_id = g.id))
      ) AS n(kind, applies)
      WHERE n.applies AND t.status <> 'CANCELLED' AND t.institution_id = ? AND t.campaign_id = ?""";

  private long noticeCount(UUID institutionId, UUID campaignId) {
    return count("SELECT COUNT(*) " + NOTICES, institutionId, campaignId);
  }

  private List<Notice> notices(UUID institutionId, UUID campaignId) {
    return db.query("SELECT t.id, t.consecutive, t.attention_date, u.full_name, n.kind " + NOTICES
        + " ORDER BY t.created_at DESC, t.id, n.kind LIMIT " + MAX_NOTICES, CampaignProgressService::notice,
        institutionId, campaignId);
  }

  /** Atenciones guardadas sin jornada porque la declarada no existe en la institución. */
  @Transactional(readOnly = true)
  public List<Notice> unresolved(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query("SELECT t.id, t.consecutive, t.attention_date, u.full_name, 'UNKNOWN_CAMPAIGN' FROM app.attentions t "
        + "JOIN app.users u ON u.id = t.professional_id WHERE t.institution_id = ? AND t.campaign_id IS NULL "
        + "AND t.status <> 'CANCELLED' AND EXISTS (SELECT 1 FROM app.attention_campaign_changes c WHERE c.attention_id = t.id "
        + "AND c.kind = 'UNRESOLVED') AND NOT EXISTS (SELECT 1 FROM app.attention_campaign_changes c "
        + "WHERE c.attention_id = t.id AND c.kind = 'CORRECTION') ORDER BY t.created_at DESC, t.id LIMIT " + MAX_NOTICES,
        CampaignProgressService::notice, institutionId);
  }

  private static Notice notice(ResultSet rs, int n) throws SQLException {
    return new Notice(rs.getObject(1, UUID.class), (Long) rs.getObject(2), rs.getTimestamp(3).toInstant(),
        rs.getString(4), rs.getString(5));
  }

  /** Atención vinculada a la jornada, para revisarla o corregirla. */
  public record AttentionRow(UUID id, Long consecutive, Instant attentionDate, Instant recordedAt, UUID vaccinatorId,
      String vaccinatorName, UUID placeId, String placeName, long doses, String status) {}

  @Transactional(readOnly = true)
  public List<AttentionRow> attentions(UUID actor, UUID institution, UUID campaignId) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_READ");
    return db.query("SELECT t.id, t.consecutive, t.attention_date, t.created_at, t.professional_id, u.full_name, "
        + "t.campaign_place_id, p.name, (SELECT COUNT(*) FROM app.applied_doses d WHERE d.attention_id = t.id "
        + "AND d.status = 'REGISTERED'), t.status FROM app.attentions t JOIN app.users u ON u.id = t.professional_id "
        + "LEFT JOIN app.institution_places p ON p.id = t.campaign_place_id WHERE t.institution_id = ? AND t.campaign_id = ? "
        + "ORDER BY t.attention_date DESC, t.id LIMIT 500", (rs, n) -> new AttentionRow(rs.getObject(1, UUID.class),
            (Long) rs.getObject(2), rs.getTimestamp(3).toInstant(), rs.getTimestamp(4).toInstant(),
            rs.getObject(5, UUID.class), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8), rs.getLong(9),
            rs.getString(10)), institutionId, campaignId);
  }

  // ------------------------------------------------------------------ vacunador

  public record MyPlace(UUID id, String name, String kind, String municipalityName, boolean mine) {}

  /** Jornada del vacunador con sus propias cifras. Solo las {@code ACTIVE} se ofrecen al atender. */
  public record MyCampaign(UUID id, String name, LocalDate startsOn, LocalDate endsOn, String status, List<MyPlace> places,
      long attentions, long people, long doses) {}

  @Transactional(readOnly = true)
  public List<MyCampaign> mine(UUID actor, UUID institution) {
    UUID institutionId = authorize(actor, institution, "ATTENTION_CREATE");
    return db.query("""
        SELECT g.id, g.name, g.starts_on, g.ends_on, g.status, COUNT(DISTINCT t.id) AS attentions,
          COUNT(DISTINCT t.patient_id) AS people, COUNT(d.id) AS doses
        FROM app.inventory_campaign_participants p
        JOIN app.inventory_campaigns g ON g.institution_id = p.institution_id AND g.id = p.campaign_id
        LEFT JOIN app.attentions t ON t.institution_id = g.institution_id AND t.campaign_id = g.id
          AND t.professional_id = p.vaccinator_id AND t.status = 'COMPLETED'
        LEFT JOIN app.applied_doses d ON d.attention_id = t.id AND d.status = 'REGISTERED'
        WHERE p.institution_id = ? AND p.vaccinator_id = ?
          AND (g.status = 'ACTIVE' OR g.finished_at > clock_timestamp() - interval '30 days')
        GROUP BY g.id ORDER BY g.starts_on DESC, g.name, g.id LIMIT 100""",
        (rs, n) -> {
          UUID id = rs.getObject("id", UUID.class);
          return new MyCampaign(id, rs.getString("name"), rs.getObject("starts_on", LocalDate.class),
              rs.getObject("ends_on", LocalDate.class), rs.getString("status"), myPlaces(id, actor),
              rs.getLong("attentions"), rs.getLong("people"), rs.getLong("doses"));
        }, institutionId, actor);
  }

  private List<MyPlace> myPlaces(UUID campaignId, UUID vaccinator) {
    return db.query("SELECT p.id, p.name, p.kind, m.name, s.vaccinator_id IS NOT NULL FROM app.inventory_campaign_places c "
        + "JOIN app.institution_places p ON p.id = c.place_id JOIN app.geo_municipalities m ON m.id = p.municipality_id "
        + "LEFT JOIN app.inventory_campaign_place_assignments s ON s.campaign_id = c.campaign_id AND s.place_id = c.place_id "
        + "AND s.vaccinator_id = ? WHERE c.campaign_id = ? ORDER BY 5 DESC, p.name, p.id",
        (rs, n) -> new MyPlace(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
            rs.getBoolean(5)), vaccinator, campaignId);
  }

  // ------------------------------------------------------------------ apoyo

  private static List<UUID> uuids(ResultSet rs, String column) throws SQLException {
    return List.of((UUID[]) rs.getArray(column).getArray());
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    var value = rs.getTimestamp(column);
    return value == null ? null : value.toInstant();
  }

  private long count(String sql, Object... args) {
    Long n = db.queryForObject(sql, Long.class, args);
    return n == null ? 0 : n;
  }

  private UUID authorize(UUID actor, UUID institution, String permission) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, permission), institution);
  }
}
