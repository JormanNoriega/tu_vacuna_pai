package com.pai.api.attentions.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Una confirmacion clinica completa; los borradores pertenecen al dispositivo. */
public record RegisterAttentionRequest(
    @NotNull @Valid CreateAttentionRequest attention,
    @NotEmpty @Size(max = 100) List<@NotNull @Valid Dose> doses) {

  public record Dose(
      @NotNull UUID id,
      @NotNull @Valid RegisterDoseRequest data) {}
}
