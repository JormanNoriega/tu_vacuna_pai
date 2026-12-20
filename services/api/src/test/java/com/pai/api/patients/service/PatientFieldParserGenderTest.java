package com.pai.api.patients.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PatientFieldParserGenderTest {

  @ParameterizedTest
  @CsvSource({
    "MASCULINO, MASCULINO",
    "masculino, MASCULINO",
    "MALE, MASCULINO",
    "FEMALE, FEMENINO",
    "FEMENINO, FEMENINO",
    "TRANSGENDER, TRANSGENERO",
    "OTHER, TRANSGENERO",
    "' indeterminate ', INDETERMINADO",
    "INDETERMINADO, INDETERMINADO",
  })
  void normalizaAlCodigoDelCatalogo(String raw, String expected) {
    assertThat(PatientFieldParser.normalizeGender(raw)).isEqualTo(expected);
  }

  @Test
  void vacioEsNull() {
    assertThat(PatientFieldParser.normalizeGender(null)).isNull();
    assertThat(PatientFieldParser.normalizeGender("  ")).isNull();
  }

  @Test
  void rechazaValoresDesconocidos() {
    assertThatThrownBy(() -> PatientFieldParser.normalizeGender("X"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("MASCULINO");
  }
}
