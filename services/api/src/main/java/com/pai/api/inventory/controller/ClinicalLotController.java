package com.pai.api.inventory.controller;

import com.pai.api.inventory.service.ClinicalLotService;
import com.pai.api.inventory.service.ClinicalLotResolutionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.pai.api.shared.security.ActorResolver;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/institutions/{institutionId}/inventory/clinical-lots")
public class ClinicalLotController {
  private final ClinicalLotService service;
  private final ClinicalLotResolutionService resolution;
  public ClinicalLotController(ClinicalLotService service, ClinicalLotResolutionService resolution) {
    this.service = service;
    this.resolution = resolution;
  }

  public record ResolveRequest(@NotNull UUID operationId, @NotNull UUID lotId,
      @NotBlank @Size(max = 1000) String reason) {}
  public record ResolveResponse(UUID lotId) {}

  @PutMapping("/{declarationId}/resolution")
  @PreAuthorize("@authorization.hasPermission(authentication, 'INVENTORY_WRITE')")
  public ResolveResponse resolve(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID declarationId, @Valid @RequestBody ResolveRequest request) {
    return new ResolveResponse(resolution.resolve(ActorResolver.actorId(auth), institutionId,
        declarationId, request.operationId(), request.lotId(), request.reason()));
  }
  @GetMapping
  @PreAuthorize("@authorization.hasPermission(authentication, 'ATTENTION_CREATE')")
  public List<ClinicalLotService.Lot> list(Authentication auth, @PathVariable UUID institutionId) {
    return service.list(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/pending")
  @PreAuthorize("@authorization.hasPermission(authentication, 'INVENTORY_READ')")
  public List<ClinicalLotService.PendingLot> pending(
      Authentication auth, @PathVariable UUID institutionId) {
    return service.pending(ActorResolver.actorId(auth), institutionId);
  }
}
