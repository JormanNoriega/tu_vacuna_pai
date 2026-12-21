package com.pai.api.inventory.service;

import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Preparación de la jornada: datos, lugares y equipo (etapa 5, doc 21). No mueve inventario.
 *
 * <p>Toda escritura bloquea la jornada, igual que un despacho o el registro de una atención, así que
 * retirar un lugar o una persona nunca se cruza con algo que lo esté usando.
 */
@Service
public class CampaignPlanService {
  private static final int MAX_PLACES = 200;

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;

  public CampaignPlanService(JdbcTemplate db, PermissionGuard guard, DataScope scope) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
  }

  /** {@code location} vacío toma los nombres de los lugares; se conserva para versiones anteriores de la app. */
  public record Plan(String name, String location, LocalDate startsOn, LocalDate endsOn, Integer goalPeople,
      List<UUID> placeIds) {}

  /** Crea la jornada {@code id} o la edita si ya existe y sigue activa. Repetir la llamada no cambia nada. */
  @Transactional
  public void save(UUID actor, UUID institution, UUID id, Plan plan) {
    UUID institutionId = authorize(actor, institution);
    Objects.requireNonNull(id, "id");
    if (plan.startsOn() == null || plan.endsOn() == null || plan.endsOn().isBefore(plan.startsOn()))
      throw new IllegalArgumentException("La fecha final es anterior al inicio.");
    if (plan.name() == null || plan.name().isBlank() || plan.name().trim().length() > 200)
      throw new IllegalArgumentException("Escribe el nombre de la jornada (máximo 200 caracteres).");
    if (plan.goalPeople() != null && plan.goalPeople() <= 0)
      throw new IllegalArgumentException("La meta de personas debe ser mayor que cero.");
    Set<UUID> places = new LinkedHashSet<>(plan.placeIds() == null ? List.of() : plan.placeIds());
    if (places.size() > MAX_PLACES) throw new IllegalArgumentException("Una jornada admite hasta 200 lugares.");

    boolean exists = exists("SELECT COUNT(*) FROM app.inventory_campaigns WHERE institution_id = ? AND id = ?",
        institutionId, id);
    if (exists) CampaignService.lockActive(db, institutionId, id);
    var stored = new LinkedHashSet<>(db.queryForList("SELECT place_id FROM app.inventory_campaign_places "
        + "WHERE institution_id = ? AND campaign_id = ?", UUID.class, institutionId, id));
    var names = new ArrayList<String>();
    for (UUID place : places) {
      var row = db.query("SELECT name, active FROM app.institution_places WHERE institution_id = ? AND id = ? FOR KEY SHARE",
          (rs, n) -> new PlaceRow(rs.getString(1), rs.getBoolean(2)), institutionId, place);
      if (row.isEmpty()) throw new IllegalArgumentException("Lugar no encontrado en la institución.");
      if (!row.getFirst().active() && !stored.contains(place))
        throw new IllegalArgumentException("«" + row.getFirst().name() + "» está desactivado.");
      names.add(row.getFirst().name());
    }
    String location = location(plan.location(), names);
    if (exists) {
      db.update("UPDATE app.inventory_campaigns SET name = ?, location = ?, starts_on = ?, ends_on = ?, goal_people = ? "
          + "WHERE institution_id = ? AND id = ?", plan.name().trim(), location, plan.startsOn(), plan.endsOn(),
          plan.goalPeople(), institutionId, id);
    } else {
      db.update("INSERT INTO app.inventory_campaigns (id, institution_id, name, location, starts_on, ends_on, status, "
          + "created_by, goal_people) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?)", id, institutionId, plan.name().trim(),
          location, plan.startsOn(), plan.endsOn(), actor, plan.goalPeople());
    }
    for (UUID place : stored) {
      if (places.contains(place)) continue;
      if (exists("SELECT COUNT(*) FROM app.attentions WHERE institution_id = ? AND campaign_id = ? "
          + "AND campaign_place_id = ?", institutionId, id, place))
        throw new IllegalArgumentException("No se puede quitar un lugar que ya tiene atenciones en la jornada.");
      db.update("DELETE FROM app.inventory_campaign_places WHERE campaign_id = ? AND place_id = ?", id, place);
    }
    for (UUID place : places) {
      if (!stored.contains(place)) db.update("INSERT INTO app.inventory_campaign_places (institution_id, campaign_id, "
          + "place_id, added_by) VALUES (?, ?, ?, ?)", institutionId, id, place, actor);
    }
  }

  private record PlaceRow(String name, boolean active) {}

  private static String location(String declared, List<String> places) {
    if (declared != null && !declared.isBlank()) {
      if (declared.trim().length() > 200) throw new IllegalArgumentException("El lugar admite hasta 200 caracteres.");
      return declared.trim();
    }
    String text = String.join(", ", places);
    if (text.isEmpty()) throw new IllegalArgumentException("Elige al menos un lugar o escribe dónde será la jornada.");
    return text.length() <= 200 ? text : text.substring(0, 199) + "…";
  }

  /** Incluye al vacunador en el equipo (si falta) y fija exactamente los lugares que cubre. */
  @Transactional
  public void assign(UUID actor, UUID institution, UUID campaignId, UUID vaccinatorId, List<UUID> placeIds) {
    UUID institutionId = authorize(actor, institution);
    Objects.requireNonNull(vaccinatorId, "vaccinatorId");
    CampaignService.lockActive(db, institutionId, campaignId);
    if (!exists("SELECT COUNT(*) FROM app.inventory_campaign_participants WHERE institution_id = ? AND campaign_id = ? "
        + "AND vaccinator_id = ?", institutionId, campaignId, vaccinatorId)) {
      CampaignService.requireVaccinator(db, institutionId, vaccinatorId);
      CampaignService.addParticipantIfAbsent(db, institutionId, campaignId, vaccinatorId, actor);
    }
    var places = new LinkedHashSet<>(placeIds == null ? List.<UUID>of() : placeIds);
    for (UUID place : places) {
      if (!exists("SELECT COUNT(*) FROM app.inventory_campaign_places WHERE institution_id = ? AND campaign_id = ? "
          + "AND place_id = ?", institutionId, campaignId, place))
        throw new IllegalArgumentException("El lugar no pertenece a la jornada.");
    }
    db.update("DELETE FROM app.inventory_campaign_place_assignments WHERE campaign_id = ? AND vaccinator_id = ?",
        campaignId, vaccinatorId);
    for (UUID place : places) db.update("INSERT INTO app.inventory_campaign_place_assignments (campaign_id, place_id, "
        + "vaccinator_id, assigned_by) VALUES (?, ?, ?, ?)", campaignId, place, vaccinatorId, actor);
  }

  /** Solo se retira a quien no tiene entregas, atenciones ni liquidaciones en la jornada. */
  @Transactional
  public void remove(UUID actor, UUID institution, UUID campaignId, UUID vaccinatorId) {
    UUID institutionId = authorize(actor, institution);
    CampaignService.lockActive(db, institutionId, campaignId);
    if (exists("SELECT COUNT(*) FROM app.inventory_assignments WHERE institution_id = ? AND campaign_id = ? "
            + "AND vaccinator_id = ?", institutionId, campaignId, vaccinatorId)
        || exists("SELECT COUNT(*) FROM app.attentions WHERE institution_id = ? AND campaign_id = ? "
            + "AND professional_id = ?", institutionId, campaignId, vaccinatorId)
        || exists("SELECT COUNT(*) FROM app.inventory_liquidations WHERE institution_id = ? AND campaign_id = ? "
            + "AND vaccinator_id = ?", institutionId, campaignId, vaccinatorId))
      throw new IllegalArgumentException("Ya tiene entregas, atenciones o liquidaciones en la jornada: permanece en el equipo.");
    db.update("DELETE FROM app.inventory_campaign_participants WHERE institution_id = ? AND campaign_id = ? "
        + "AND vaccinator_id = ?", institutionId, campaignId, vaccinatorId);
  }

  private boolean exists(String sql, Object... args) {
    Long n = db.queryForObject(sql, Long.class, args);
    return n != null && n > 0;
  }

  private UUID authorize(UUID actor, UUID institution) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, "INVENTORY_WRITE"), institution);
  }
}
