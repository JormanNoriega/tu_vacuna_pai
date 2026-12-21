package com.pai.api.inventory.service;

import com.pai.api.attentions.service.AttentionCampaignPolicy;
import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vínculo de la atención con una jornada (etapa 5, doc 21). No toca datos clínicos ni inventario: la
 * corrección solo cambia la jornada y el lugar, y deja historial.
 *
 * <p>Orden de bloqueo: jornada → atención, igual que al registrar.
 */
@Service
public class AttentionCampaignService implements AttentionCampaignPolicy {
  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;

  public AttentionCampaignService(JdbcTemplate db, PermissionGuard guard, DataScope scope) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
  }

  @Override
  @Transactional
  public Link resolve(UUID institutionId, UUID campaignId, UUID placeId) {
    if (campaignId == null) return new Link(null, null, placeId != null);
    if (!lockCampaign(institutionId, campaignId)) return new Link(null, null, true);
    if (placeId == null) return new Link(campaignId, null, false);
    return hasPlace(institutionId, campaignId, placeId) ? new Link(campaignId, placeId, false)
        : new Link(campaignId, null, true);
  }

  @Override
  @Transactional
  public void recordUnresolved(UUID actorId, UUID institutionId, UUID attentionId, Link link,
      UUID declaredCampaignId, UUID declaredPlaceId) {
    db.update("INSERT INTO app.attention_campaign_changes (id, attention_id, institution_id, kind, campaign_id, "
            + "declared_campaign_id, declared_place_id, note, recorded_by) VALUES (?, ?, ?, 'UNRESOLVED', ?, ?, ?, ?, ?)",
        UUID.randomUUID(), attentionId, institutionId, link.campaignId(), declaredCampaignId, declaredPlaceId,
        link.campaignId() == null ? "La jornada indicada al registrar no existe en la institución."
            : "El lugar indicado al registrar no pertenece a la jornada.", actorId);
  }

  // ------------------------------------------------------------------ corrección administrativa

  /** @param kind {@code CORRECTION} o {@code UNRESOLVED} (lo declarado no existe en la institución) */
  public record Change(UUID id, String kind, String previousCampaignName, String previousPlaceName, String campaignName,
      String placeName, String note, String recordedByName, Instant recordedAt) {}

  public record AttentionLink(UUID attentionId, UUID campaignId, String campaignName, UUID placeId, String placeName,
      List<Change> changes) {}

  @Transactional(readOnly = true)
  public AttentionLink get(UUID actor, UUID institution, UUID attentionId) {
    return view(authorize(actor, institution, "INVENTORY_READ"), attentionId);
  }

  /** {@code campaignId} nulo quita la jornada. Repetir el mismo {@code id} con los mismos datos no hace nada. */
  @Transactional
  public AttentionLink correct(UUID actor, UUID institution, UUID attentionId, UUID id, UUID campaignId, UUID placeId,
      String note) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(id, "id");
    if (note == null || note.isBlank() || note.trim().length() > 1000)
      throw new IllegalArgumentException("Escribe el motivo del cambio (máximo 1000 caracteres).");
    if (campaignId == null && placeId != null) throw new IllegalArgumentException("El lugar necesita una jornada.");
    if (campaignId != null && !lockCampaign(institutionId, campaignId))
      throw new IllegalArgumentException("Jornada no encontrada en la institución.");
    if (placeId != null && !hasPlace(institutionId, campaignId, placeId))
      throw new IllegalArgumentException("El lugar no pertenece a la jornada.");
    var current = db.query("SELECT campaign_id, campaign_place_id FROM app.attentions WHERE institution_id = ? "
            + "AND id = ? FOR UPDATE", (rs, n) -> new Link(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), false),
        institutionId, attentionId);
    if (current.isEmpty()) throw new IllegalArgumentException("Atención no encontrada en la institución.");
    Link before = current.getFirst();
    // Con la atención bloqueada: un reintento simultáneo ya ve el cambio anterior.
    var repeated = db.query("SELECT 1 FROM app.attention_campaign_changes WHERE id = ? AND attention_id = ? "
            + "AND kind = 'CORRECTION' AND campaign_id IS NOT DISTINCT FROM ? AND place_id IS NOT DISTINCT FROM ? "
            + "AND note = ? AND recorded_by = ?", (rs, n) -> 1, id, attentionId, campaignId, placeId, note.trim(), actor);
    if (!repeated.isEmpty()) return view(institutionId, attentionId);
    if (Objects.equals(before.campaignId(), campaignId) && Objects.equals(before.placeId(), placeId))
      throw new IllegalArgumentException("La atención ya tiene esa jornada y ese lugar.");
    db.update("INSERT INTO app.attention_campaign_changes (id, attention_id, institution_id, kind, previous_campaign_id, "
            + "previous_place_id, campaign_id, place_id, note, recorded_by) VALUES (?, ?, ?, 'CORRECTION', ?, ?, ?, ?, ?, ?)",
        id, attentionId, institutionId, before.campaignId(), before.placeId(), campaignId, placeId, note.trim(), actor);
    db.update("UPDATE app.attentions SET campaign_id = ?, campaign_place_id = ? WHERE id = ?", campaignId, placeId,
        attentionId);
    return view(institutionId, attentionId);
  }

  private AttentionLink view(UUID institutionId, UUID attentionId) {
    var rows = db.query("SELECT t.campaign_id, g.name, t.campaign_place_id, p.name FROM app.attentions t "
            + "LEFT JOIN app.inventory_campaigns g ON g.id = t.campaign_id "
            + "LEFT JOIN app.institution_places p ON p.id = t.campaign_place_id WHERE t.institution_id = ? AND t.id = ?",
        (rs, n) -> new AttentionLink(attentionId, rs.getObject(1, UUID.class), rs.getString(2),
            rs.getObject(3, UUID.class), rs.getString(4), changes(attentionId)), institutionId, attentionId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Atención no encontrada en la institución.");
    return rows.getFirst();
  }

  private List<Change> changes(UUID attentionId) {
    return db.query("SELECT c.id, c.kind, gb.name, pb.name, ga.name, pa.name, c.note, u.full_name, c.recorded_at "
            + "FROM app.attention_campaign_changes c JOIN app.users u ON u.id = c.recorded_by "
            + "LEFT JOIN app.inventory_campaigns gb ON gb.id = c.previous_campaign_id "
            + "LEFT JOIN app.institution_places pb ON pb.id = c.previous_place_id "
            + "LEFT JOIN app.inventory_campaigns ga ON ga.id = c.campaign_id "
            + "LEFT JOIN app.institution_places pa ON pa.id = c.place_id WHERE c.attention_id = ? ORDER BY c.sequence",
        (rs, n) -> new Change(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
            rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getTimestamp(9).toInstant()), attentionId);
  }

  private boolean lockCampaign(UUID institutionId, UUID campaignId) {
    return !db.query("SELECT 1 FROM app.inventory_campaigns WHERE institution_id = ? AND id = ? FOR KEY SHARE",
        (rs, n) -> 1, institutionId, campaignId).isEmpty();
  }

  private boolean hasPlace(UUID institutionId, UUID campaignId, UUID placeId) {
    return !db.query("SELECT 1 FROM app.inventory_campaign_places WHERE institution_id = ? AND campaign_id = ? "
        + "AND place_id = ? FOR KEY SHARE", (rs, n) -> 1, institutionId, campaignId, placeId).isEmpty();
  }

  private UUID authorize(UUID actor, UUID institution, String permission) {
    Objects.requireNonNull(institution, "institution");
    return scope.resolveInstitutionId(guard.require(actor, permission), institution);
  }
}
