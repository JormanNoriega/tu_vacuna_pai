package com.pai.api.attentions.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDate;

/**
 * Registro de una dosis aplicada (append-only). El backend toma el snapshot del
 * catalogo vigente: nombre/codigo de la vacuna, etiqueta de dosis, tipo de
 * neumococo y las opciones operativas elegidas de la institucion.
 *
 * <p>{@code lotId} quedara referenciado al inventario cuando exista; por ahora
 * se guarda {@code lotNumber} (texto).
 */
public record RegisterDoseRequest(
    @NotNull(message = "La vacuna es obligatoria.") UUID vaccineId,

    @NotNull(message = "La dosis es obligatoria.") UUID doseOptionId,

    UUID pneumococcalTypeOptionId,

    Instant applicationDate,

    UUID lotId,

    @Size(max = 60, message = "El lote no puede superar 60 caracteres.")
    String lotNumber,

    UUID selectedLaboratoryId,

    UUID selectedSyringeId,

    UUID selectedDropperId,

    UUID selectedObservationId,

    @Size(max = 60, message = "El lote de jeringa no puede superar 60 caracteres.")
    String syringeLot,

    @Size(max = 120, message = "El diluyente no puede superar 120 caracteres.")
    String diluent,

    @Min(value = 0, message = "La cantidad de frascos no puede ser negativa.")
    @Max(value = 999, message = "La cantidad de frascos no puede superar 999.")
    Integer vialCount,

    @Size(max = 500, message = "La observacion no puede superar 500 caracteres.")
    String customObservation,
    @Valid ProvisionalLot provisionalLot,

    /** Motivo del vacunador al usar un lote que no está en su custodia (doc 19, §5). */
    @Size(max = 500, message = "El motivo del lote no puede superar 500 caracteres.")
    String lotOverrideNote) {
  public record ProvisionalLot(
      @NotNull UUID id,
      @NotBlank @Size(max = 60) String lotNumber,
      @NotBlank @Size(max = 200) String manufacturer,
      @NotNull LocalDate expiresOn) {}

  public RegisterDoseRequest(UUID vaccineId, UUID doseOptionId, UUID pneumococcalTypeOptionId,
      Instant applicationDate, UUID lotId, String lotNumber, UUID selectedLaboratoryId,
      UUID selectedSyringeId, UUID selectedDropperId, UUID selectedObservationId,
      String syringeLot, String diluent, Integer vialCount, String customObservation) {
    this(vaccineId, doseOptionId, pneumococcalTypeOptionId, applicationDate, lotId, lotNumber,
        selectedLaboratoryId, selectedSyringeId, selectedDropperId, selectedObservationId,
        syringeLot, diluent, vialCount, customObservation, null, null);
  }

  public RegisterDoseRequest(UUID vaccineId, UUID doseOptionId, UUID pneumococcalTypeOptionId,
      Instant applicationDate, UUID lotId, String lotNumber, UUID selectedLaboratoryId,
      UUID selectedSyringeId, UUID selectedDropperId, UUID selectedObservationId,
      String syringeLot, String diluent, Integer vialCount, String customObservation,
      ProvisionalLot provisionalLot) {
    this(vaccineId, doseOptionId, pneumococcalTypeOptionId, applicationDate, lotId, lotNumber,
        selectedLaboratoryId, selectedSyringeId, selectedDropperId, selectedObservationId,
        syringeLot, diluent, vialCount, customObservation, provisionalLot, null);
  }
}
