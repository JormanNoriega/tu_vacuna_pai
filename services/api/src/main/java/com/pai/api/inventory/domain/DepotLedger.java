package com.pai.api.inventory.domain;

import java.util.Set;

/**
 * Efecto de cada tipo de movimiento del libro sobre los dos saldos del lote.
 *
 * <p>Es la única definición del efecto en el código: el kardex la usa para el saldo
 * corrido y la consulta {@code inventory/ledger_balance_check.sql} la replica en SQL.
 */
public final class DepotLedger {
  /** Saldo disponible para despachar. */
  public static final String AVAILABLE = "AVAILABLE";
  /** Saldo retenido: no se despacha hasta liberarlo o darlo de baja. */
  public static final String QUARANTINE = "QUARANTINE";

  /** Motivos de baja del depósito. */
  public static final Set<String> WRITE_OFF_REASONS =
      Set.of("EXPIRED", "BROKEN", "COLD_CHAIN", "LOST", "OTHER");
  /** Motivos para retener frascos disponibles. */
  public static final Set<String> QUARANTINE_REASONS =
      Set.of("COLD_CHAIN", "DAMAGE", "QUALITY_ALERT", "OTHER");
  /** Motivos de ajuste por conteo físico. */
  public static final Set<String> ADJUSTMENT_REASONS =
      Set.of("RECORDING_ERROR", "UNRECORDED_LOSS", "UNRECORDED_ENTRY", "OTHER");

  private DepotLedger() {}

  /** Variación de los saldos disponible y en cuarentena. */
  public record Effect(int available, int quarantined) {}

  /**
   * Calcula la variación que produce un movimiento.
   *
   * @param kind tipo de movimiento
   * @param balance saldo afectado ({@link #AVAILABLE} o {@link #QUARANTINE})
   * @param vials frascos del movimiento, siempre positivos
   * @return variación de cada saldo
   * @throws IllegalArgumentException si el tipo no se conoce
   */
  public static Effect effect(String kind, String balance, int vials) {
    boolean quarantine = QUARANTINE.equals(balance);
    return switch (kind) {
      case "ENTRY", "ADJUSTMENT_IN" -> quarantine ? new Effect(0, vials) : new Effect(vials, 0);
      case "WRITE_OFF", "ADJUSTMENT_OUT" -> quarantine ? new Effect(0, -vials) : new Effect(-vials, 0);
      case "DISPATCH" -> new Effect(-vials, 0);
      case "RETURN", "DEPOT_CORRECTION" -> new Effect(vials, 0);
      case "QUARANTINE_IN" -> new Effect(-vials, vials);
      case "QUARANTINE_RELEASE" -> new Effect(vials, -vials);
      case "QUARANTINE_RETURN" -> new Effect(0, vials);
      default -> throw new IllegalArgumentException("Tipo de movimiento desconocido: " + kind);
    };
  }
}
