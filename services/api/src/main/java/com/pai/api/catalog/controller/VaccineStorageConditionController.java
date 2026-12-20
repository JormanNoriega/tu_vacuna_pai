package com.pai.api.catalog.controller;

import com.pai.api.catalog.service.VaccineStorageConditionService;
import com.pai.api.shared.security.ActorResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Condición de conservación por biológico. La consulta la usan el superadministrador y los
 * administradores (para el ingreso al depósito); solo el catálogo global la modifica.
 */
@RestController
@RequestMapping("/api/v1/catalogs/vaccines")
public class VaccineStorageConditionController {
  private final VaccineStorageConditionService service;

  public VaccineStorageConditionController(VaccineStorageConditionService service) {
    this.service = service;
  }

  /** Nueva condición: {@code STANDARD}, o {@code SPECIAL} con rango y fuente (o sin rango: pendiente). */
  public record StorageConditionRequest(@NotBlank String mode, BigDecimal minCelsius, BigDecimal maxCelsius,
      @Size(max = 500) String source) {}

  @GetMapping("/storage-conditions")
  @PreAuthorize("@authorization.hasPermission(authentication, 'CATALOG_GLOBAL_READ')")
  public VaccineStorageConditionService.Conditions list(Authentication auth) {
    return service.list(ActorResolver.actorId(auth));
  }

  @PutMapping("/{vaccineId}/storage-condition")
  @PreAuthorize("@authorization.hasPermission(authentication, 'CATALOG_GLOBAL_WRITE')")
  public VaccineStorageConditionService.Condition update(Authentication auth, @PathVariable UUID vaccineId,
      @Valid @RequestBody StorageConditionRequest request) {
    return service.update(ActorResolver.actorId(auth), vaccineId, request.mode(), request.minCelsius(),
        request.maxCelsius(), request.source());
  }
}
