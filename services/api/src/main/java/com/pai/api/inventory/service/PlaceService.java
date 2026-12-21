package com.pai.api.inventory.service;

import com.pai.api.identity.service.DataScope;
import com.pai.api.shared.security.PermissionGuard;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lugares propios de cada institución sobre el municipio oficial (etapa 5, doc 21 §6). */
@Service
public class PlaceService {
  public static final Set<String> KINDS = Set.of("VEREDA", "CORREGIMIENTO", "BARRIO", "PUESTO", "OTRO");

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final DataScope scope;

  public PlaceService(JdbcTemplate db, PermissionGuard guard, DataScope scope) {
    this.db = db;
    this.guard = guard;
    this.scope = scope;
  }

  /** @param used está en alguna jornada: ya no se puede cambiar su municipio */
  public record Place(UUID id, UUID departmentId, String departmentName, UUID municipalityId, String municipalityName,
      String kind, String name, String officialCode, Double latitude, Double longitude, boolean active, boolean used) {}

  public record Data(UUID municipalityId, String kind, String name, String officialCode, Double latitude,
      Double longitude, boolean active) {}

  @Transactional(readOnly = true)
  public List<Place> list(UUID actor, UUID institution) {
    return query(authorize(actor, institution, "INVENTORY_READ"), null);
  }

  /** Crea el lugar {@code id} o lo actualiza si ya existe en la institución. */
  @Transactional
  public Place save(UUID actor, UUID institution, UUID id, Data data) {
    UUID institutionId = authorize(actor, institution, "INVENTORY_WRITE");
    Objects.requireNonNull(id, "id");
    if (data.kind() == null || !KINDS.contains(data.kind())) throw new IllegalArgumentException("Tipo de lugar no válido.");
    if (data.name() == null || data.name().isBlank() || data.name().trim().length() > 120)
      throw new IllegalArgumentException("Escribe el nombre del lugar (máximo 120 caracteres).");
    if ((data.latitude() == null) != (data.longitude() == null))
      throw new IllegalArgumentException("El punto de referencia necesita latitud y longitud.");
    if (data.latitude() != null && !(Math.abs(data.latitude()) <= 90 && Math.abs(data.longitude()) <= 180))
      throw new IllegalArgumentException("El punto de referencia no es válido.");
    String code = data.officialCode() == null || data.officialCode().isBlank() ? null : data.officialCode().trim();
    if (code != null && code.length() > 30) throw new IllegalArgumentException("El código admite hasta 30 caracteres.");
    if (data.municipalityId() == null || count("SELECT COUNT(*) FROM app.geo_municipalities WHERE id = ?",
        data.municipalityId()) == 0) throw new IllegalArgumentException("Elige un municipio del catálogo.");
    String name = data.name().trim().replaceAll("\\s+", " ");
    String key = key(name);
    if (key.isEmpty()) throw new IllegalArgumentException("El nombre del lugar necesita letras o números.");

    var stored = db.query("SELECT municipality_id FROM app.institution_places WHERE institution_id = ? AND id = ? "
        + "FOR UPDATE", (rs, n) -> rs.getObject(1, UUID.class), institutionId, id);
    if (count("SELECT COUNT(*) FROM app.institution_places WHERE institution_id = ? AND municipality_id = ? "
        + "AND kind = ? AND name_key = ? AND id <> ?", institutionId, data.municipalityId(), data.kind(), key, id) > 0)
      throw new IllegalArgumentException("Ya existe ese lugar en el municipio.");
    if (stored.isEmpty()) {
      db.update("INSERT INTO app.institution_places (id, institution_id, municipality_id, kind, name, name_key, "
              + "official_code, latitude, longitude, active, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
          id, institutionId, data.municipalityId(), data.kind(), name, key, code, data.latitude(), data.longitude(),
          data.active(), actor, actor);
    } else {
      if (!stored.getFirst().equals(data.municipalityId()) && used(institutionId, id))
        throw new IllegalArgumentException("El lugar ya se usó en una jornada: crea otro para el nuevo municipio.");
      db.update("UPDATE app.institution_places SET municipality_id = ?, kind = ?, name = ?, name_key = ?, "
              + "official_code = ?, latitude = ?, longitude = ?, active = ?, updated_by = ?, updated_at = clock_timestamp() "
              + "WHERE institution_id = ? AND id = ?", data.municipalityId(), data.kind(), name, key, code,
          data.latitude(), data.longitude(), data.active(), actor, institutionId, id);
    }
    return query(institutionId, id).getFirst();
  }

  /** Clave de comparación: sin tildes, signos, mayúsculas ni espacios repetidos. */
  static String key(String name) {
    return Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
        .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
  }

  private boolean used(UUID institutionId, UUID id) {
    return count("SELECT COUNT(*) FROM app.inventory_campaign_places WHERE institution_id = ? AND place_id = ?",
        institutionId, id) > 0;
  }

  private List<Place> query(UUID institutionId, UUID id) {
    return db.query("""
        SELECT p.id, d.id AS department_id, d.name AS department_name, m.id AS municipality_id,
          m.name AS municipality_name, p.kind, p.name, p.official_code, p.latitude, p.longitude, p.active,
          EXISTS (SELECT 1 FROM app.inventory_campaign_places c WHERE c.institution_id = p.institution_id
            AND c.place_id = p.id) AS used
        FROM app.institution_places p JOIN app.geo_municipalities m ON m.id = p.municipality_id
        JOIN app.geo_departments d ON d.id = m.department_id
        WHERE p.institution_id = ? AND (?::uuid IS NULL OR p.id = ?)
        ORDER BY p.active DESC, m.name, p.name, p.id""",
        (rs, n) -> new Place(rs.getObject("id", UUID.class), rs.getObject("department_id", UUID.class),
            rs.getString("department_name"), rs.getObject("municipality_id", UUID.class),
            rs.getString("municipality_name"), rs.getString("kind"), rs.getString("name"), rs.getString("official_code"),
            (Double) rs.getObject("latitude"), (Double) rs.getObject("longitude"), rs.getBoolean("active"),
            rs.getBoolean("used")), institutionId, id, id);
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
