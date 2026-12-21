package com.pai.api.inventory.controller;

import com.pai.api.inventory.service.DoseConsumptionService;
import com.pai.api.shared.exceptions.ErrorResponse;
import com.pai.api.shared.security.ActorResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consumo de dosis (etapa 3, doc 19): activación por institución, bandeja de conciliación y
 * decisiones del administrador. El consumo mismo ocurre al registrar la dosis, no aquí.
 */
@RestController
@RequestMapping("/api/v1/institutions/{institutionId}/inventory")
@ConditionalOnProperty(name = "app.inventory.api-enabled", havingValue = "true")
public class ConsumptionController {
  private static final String READ = "@authorization.hasPermission(authentication, 'INVENTORY_READ')";
  private static final String WRITE = "@authorization.hasPermission(authentication, 'INVENTORY_WRITE')";
  private static final String OWN = "@authorization.hasPermission(authentication, 'ATTENTION_CREATE')";

  private final DoseConsumptionService consumption;

  public ConsumptionController(DoseConsumptionService consumption) {
    this.consumption = consumption;
  }

  /** Activación: {@code enabledAt} nulo = ahora. */
  public record ActivationRequest(Instant enabledAt) {}

  /** Decisión sobre una resolución: CONSUME_NOW, DOCUMENT, REVERSE o KEEP. */
  public record ActionRequest(@NotNull UUID id, @NotBlank String action, @NotBlank @Size(max = 1000) String note) {}

  @GetMapping("/consumption/activation")
  @PreAuthorize(READ)
  public ResponseEntity<DoseConsumptionService.Activation> activation(Authentication auth,
      @PathVariable UUID institutionId) {
    var activation = consumption.activation(ActorResolver.actorId(auth), institutionId);
    return activation == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(activation);
  }

  @PutMapping("/consumption/activation")
  @PreAuthorize(WRITE)
  public DoseConsumptionService.Activation activate(Authentication auth, @PathVariable UUID institutionId,
      @RequestBody(required = false) ActivationRequest request) {
    return consumption.activate(ActorResolver.actorId(auth), institutionId, request == null ? null : request.enabledAt());
  }

  @GetMapping("/consumption/reconciliation")
  @PreAuthorize(READ)
  public List<DoseConsumptionService.Reconciliation> reconciliation(Authentication auth,
      @PathVariable UUID institutionId, @RequestParam(defaultValue = "pending") String filter,
      @RequestParam(required = false) UUID vaccinatorId) {
    return consumption.reconciliation(ActorResolver.actorId(auth), institutionId, filter, vaccinatorId);
  }

  @PostMapping("/consumption/reconciliation/{doseId}/actions")
  @PreAuthorize(WRITE)
  public ResponseEntity<DoseConsumptionService.Reconciliation> act(Authentication auth,
      @PathVariable UUID institutionId, @PathVariable UUID doseId, @Valid @RequestBody ActionRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED).body(consumption.act(ActorResolver.actorId(auth), institutionId,
        request.id(), doseId, request.action(), request.note()));
  }

  @GetMapping("/my-consumption-incidents")
  @PreAuthorize(OWN)
  public List<DoseConsumptionService.Reconciliation> mine(Authentication auth, @PathVariable UUID institutionId) {
    return consumption.mine(ActorResolver.actorId(auth), institutionId);
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<ErrorResponse> conflict(DataIntegrityViolationException ignored) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("INVENTORY_CONFLICT",
        "La operación entra en conflicto con datos existentes; actualiza la vista antes de reintentar."));
  }
}
