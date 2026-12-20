package com.pai.api.catalog.service;

import com.pai.api.shared.security.PermissionGuard;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Condición de conservación de cada biológico del catálogo global.
 *
 * <p>Un biológico sin condición registrada es del PAI ordinario y usa el rango predeterminado
 * del depósito (2–8 °C). Un biológico especial (congelación, ultracongelación o rango propio
 * del fabricante) debe tener su rango definido, con la fuente que lo respalda, antes de admitir
 * ingresos: el sistema no asume que le sirve el rango general.
 */
@Service
public class VaccineStorageConditionService {
  /** Biológico del PAI ordinario: rango predeterminado del depósito. */
  public static final String STANDARD = "STANDARD";
  /** Biológico con condición propia. */
  public static final String SPECIAL = "SPECIAL";
  private static final BigDecimal LOWEST = BigDecimal.valueOf(-100);
  private static final BigDecimal HIGHEST = BigDecimal.valueOf(60);

  private final JdbcTemplate db;
  private final PermissionGuard guard;
  private final StorageRange defaultRange;

  @Autowired
  public VaccineStorageConditionService(JdbcTemplate db, PermissionGuard guard,
      @Value("${app.inventory.intake.temperature-min:2.0}") BigDecimal defaultMin,
      @Value("${app.inventory.intake.temperature-max:8.0}") BigDecimal defaultMax) {
    if (defaultMin.compareTo(defaultMax) > 0)
      throw new IllegalStateException("El rango predeterminado de conservación es inválido.");
    this.db = db;
    this.guard = guard;
    this.defaultRange = new StorageRange(scale(defaultMin), scale(defaultMax));
  }

  /** Rango de temperatura en °C, ambos extremos incluidos. */
  public record StorageRange(BigDecimal min, BigDecimal max) {
    /** Indica si la temperatura cae dentro del rango. */
    public boolean contains(BigDecimal celsius) {
      return celsius.compareTo(min) >= 0 && celsius.compareTo(max) <= 0;
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof StorageRange r && min.compareTo(r.min) == 0 && max.compareTo(r.max) == 0;
    }

    @Override
    public int hashCode() {
      return Objects.hash(min.stripTrailingZeros(), max.stripTrailingZeros());
    }

    @Override
    public String toString() {
      return min.toPlainString() + " a " + max.toPlainString() + " °C";
    }
  }

  /** Condición de un biológico activo; {@code defined} es falso si es especial sin rango. */
  public record Condition(UUID vaccineId, String vaccineName, String mode, BigDecimal minCelsius,
      BigDecimal maxCelsius, String source, boolean defined, UUID updatedBy, Instant updatedAt) {}

  /** Condiciones del catálogo con el rango predeterminado vigente. */
  public record Conditions(BigDecimal defaultMinCelsius, BigDecimal defaultMaxCelsius, List<Condition> vaccines) {}

  /** Lista la condición de todos los biológicos activos. */
  @Transactional(readOnly = true)
  public Conditions list(UUID actor) {
    guard.require(actor, "CATALOG_GLOBAL_READ");
    var rows = db.query("""
        SELECT v.id, v.name, c.vaccine_id IS NOT NULL AS special, c.min_celsius, c.max_celsius, c.source,
          c.updated_by, c.updated_at
        FROM app.vaccines v
        LEFT JOIN app.vaccine_storage_conditions c ON c.vaccine_id = v.id
        WHERE v.is_active
        ORDER BY v.name
        """, (rs, n) -> {
          boolean special = rs.getBoolean("special");
          BigDecimal min = rs.getBigDecimal("min_celsius");
          var updatedAt = rs.getTimestamp("updated_at");
          return new Condition(rs.getObject("id", UUID.class), rs.getString("name"),
              special ? SPECIAL : STANDARD, special ? min : defaultRange.min(),
              special ? rs.getBigDecimal("max_celsius") : defaultRange.max(), rs.getString("source"),
              !special || min != null, rs.getObject("updated_by", UUID.class),
              updatedAt == null ? null : updatedAt.toInstant());
        });
    return new Conditions(defaultRange.min(), defaultRange.max(), List.copyOf(rows));
  }

  /**
   * Define la condición de un biológico. {@code STANDARD} vuelve al rango predeterminado;
   * {@code SPECIAL} sin rango lo marca como pendiente de definir (bloquea ingresos), y con
   * rango exige la fuente (ficha técnica, lineamiento o circular).
   */
  @Transactional
  public Condition update(UUID actor, UUID vaccineId, String mode, BigDecimal min, BigDecimal max, String source) {
    guard.require(actor, "CATALOG_GLOBAL_WRITE");
    Objects.requireNonNull(vaccineId, "vaccineId");
    Integer exists = db.queryForObject("SELECT count(*) FROM app.vaccines WHERE id = ? AND is_active",
        Integer.class, vaccineId);
    if (exists == null || exists == 0) throw new IllegalArgumentException("Vacuna no encontrada o inactiva.");
    String text = source == null || source.isBlank() ? null : source.trim();
    if (text != null && text.length() > 500) throw new IllegalArgumentException("La fuente supera 500 caracteres.");
    if (STANDARD.equals(mode)) {
      if (min != null || max != null)
        throw new IllegalArgumentException("Un biológico ordinario usa el rango predeterminado; no envíes rango.");
      db.update("DELETE FROM app.vaccine_storage_conditions WHERE vaccine_id = ?", vaccineId);
      recordChange(vaccineId, STANDARD, null, null, null, actor);
    } else if (SPECIAL.equals(mode)) {
      if ((min == null) != (max == null))
        throw new IllegalArgumentException("Indica ambos extremos del rango o ninguno.");
      BigDecimal low = min == null ? null : scale(min);
      BigDecimal high = max == null ? null : scale(max);
      if (low != null) {
        if (low.compareTo(high) > 0) throw new IllegalArgumentException("El mínimo no puede superar el máximo.");
        if (low.compareTo(LOWEST) < 0 || high.compareTo(HIGHEST) > 0)
          throw new IllegalArgumentException("El rango debe estar entre −100 y 60 °C.");
        if (text == null)
          throw new IllegalArgumentException("Indica la fuente del rango (ficha técnica, lineamiento o circular).");
      }
      db.update("""
          INSERT INTO app.vaccine_storage_conditions (vaccine_id, min_celsius, max_celsius, source, updated_by)
          VALUES (?, ?, ?, ?, ?)
          ON CONFLICT (vaccine_id) DO UPDATE SET min_celsius = EXCLUDED.min_celsius,
            max_celsius = EXCLUDED.max_celsius, source = EXCLUDED.source,
            updated_by = EXCLUDED.updated_by, updated_at = now()
          """, vaccineId, low, high, text, actor);
      recordChange(vaccineId, SPECIAL, low, high, text, actor);
    } else {
      throw new IllegalArgumentException("Modo inválido: usa STANDARD o SPECIAL.");
    }
    return list(actor).vaccines().stream().filter(c -> c.vaccineId().equals(vaccineId)).findFirst()
        .orElseThrow();
  }

  /**
   * Rango que se aplica al ingresar un biológico. No autoriza: lo usa el depósito.
   *
   * @throws IllegalArgumentException si el biológico es especial y su condición no está definida
   */
  @Transactional(readOnly = true)
  public StorageRange rangeFor(UUID vaccineId) {
    var rows = db.query("""
        SELECT v.name, c.vaccine_id IS NOT NULL AS special, c.min_celsius, c.max_celsius
        FROM app.vaccines v LEFT JOIN app.vaccine_storage_conditions c ON c.vaccine_id = v.id
        WHERE v.id = ?
        """, (rs, n) -> new Object[] {rs.getString("name"), rs.getBoolean("special"),
            rs.getBigDecimal("min_celsius"), rs.getBigDecimal("max_celsius")}, vaccineId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Vacuna no encontrada.");
    var row = rows.getFirst();
    if (!(Boolean) row[1]) return defaultRange;
    if (row[2] == null)
      throw new IllegalArgumentException("La vacuna " + row[0] + " requiere una condición de conservación especial "
          + "que aún no está definida en el catálogo; pide al superadministrador que la registre.");
    return new StorageRange(scale((BigDecimal) row[2]), scale((BigDecimal) row[3]));
  }

  /** Rango del depósito para biológicos del PAI ordinario. */
  public StorageRange defaultRange() {
    return defaultRange;
  }

  private void recordChange(UUID vaccineId, String mode, BigDecimal min, BigDecimal max, String source, UUID actor) {
    db.update("INSERT INTO app.vaccine_storage_condition_changes (vaccine_id, mode, min_celsius, max_celsius, "
        + "source, changed_by) VALUES (?, ?, ?, ?, ?, ?)", vaccineId, mode, min, max, source, actor);
  }

  private static BigDecimal scale(BigDecimal value) {
    return value.setScale(1, RoundingMode.HALF_UP);
  }
}
