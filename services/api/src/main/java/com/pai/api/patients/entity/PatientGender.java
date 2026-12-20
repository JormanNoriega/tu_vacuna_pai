package com.pai.api.patients.entity;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Genero demografico del paciente ({@code patient_demographics.gender}).
 * Vocabulario distinto de {@link PatientEntity.Sex} (sexo biologico).
 *
 * <p>Los codigos persistidos son los del catalogo de referencia {@code gender}
 * (los que usa el registro diario PAI). Se aceptan alias en ingles que enviaban
 * clientes anteriores; {@code OTHER} se trata como {@code TRANSGENERO}, igual que
 * lo mostraba la app movil.
 */
public enum PatientGender {
  MASCULINO("MALE"),
  FEMENINO("FEMALE"),
  TRANSGENERO("TRANSGENDER", "OTHER"),
  INDETERMINADO("INDETERMINATE");

  private final Set<String> aliases;

  PatientGender(String... aliases) {
    this.aliases = Set.of(aliases);
  }

  /** Resuelve un codigo del catalogo o un alias; vacio si no se reconoce. */
  public static Optional<PatientGender> fromCode(String raw) {
    if (raw == null) {
      return Optional.empty();
    }
    String code = raw.trim().toUpperCase(Locale.ROOT);
    return Arrays.stream(values())
        .filter(g -> g.name().equals(code) || g.aliases.contains(code))
        .findFirst();
  }
}
