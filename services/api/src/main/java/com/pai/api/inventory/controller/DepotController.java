package com.pai.api.inventory.controller;

import com.pai.api.inventory.service.DepotService;
import com.pai.api.shared.exceptions.ErrorResponse;
import com.pai.api.shared.security.ActorResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * Depósito institucional: ingresos documentados, bajas, cuarentena, conteos y consultas.
 * Escritura con {@code INVENTORY_WRITE}; consultas con {@code INVENTORY_READ}.
 */
@RestController
@RequestMapping("/api/v1/institutions/{institutionId}/inventory/depot")
@ConditionalOnProperty(name = "app.inventory.api-enabled", havingValue = "true")
public class DepotController {
  private static final String READ = "@authorization.hasPermission(authentication, 'INVENTORY_READ')";
  private static final String WRITE = "@authorization.hasPermission(authentication, 'INVENTORY_WRITE')";

  private final DepotService service;

  public DepotController(DepotService service) {
    this.service = service;
  }

  /** Lote nuevo dentro de un ingreso. */
  public record NewLotRequest(@NotNull UUID id, @NotNull UUID vaccineId,
      @NotBlank @Size(max = 200) String manufacturer, @NotBlank @Size(max = 200) String lotNumber,
      @NotNull LocalDate expiresOn, @Positive int dosesPerVial) {}

  /** Línea del ingreso: {@code lotId} o {@code newLot}. */
  public record IntakeLineRequest(@NotNull UUID movementId, UUID lotId, @Valid NewLotRequest newLot,
      @Positive int vials) {}

  /** Documento de ingreso. */
  public record IntakeRequest(@NotNull UUID id, @NotBlank String source,
      @NotBlank @Size(max = 200) String supplier, @Size(max = 100) String documentNumber,
      @NotNull Instant receivedAt, BigDecimal arrivalTemperature, String temperatureDecision,
      @Size(max = 1000) String note, @NotEmpty @Size(max = 100) List<@Valid @NotNull IntakeLineRequest> lines) {}

  /** Baja del depósito. */
  public record WriteOffRequest(@NotNull UUID id, @NotNull UUID lotId, @NotBlank String balance,
      @Positive int vials, @NotBlank String reason, @NotBlank @Size(max = 1000) String note,
      @Size(max = 500) String evidence, @NotNull Instant occurredAt) {}

  /** Paso de disponible a cuarentena. */
  public record QuarantineRequest(@NotNull UUID id, @NotNull UUID lotId, @Positive int vials,
      @NotBlank String reason, @NotBlank @Size(max = 1000) String note, @NotNull Instant occurredAt) {}

  /** Liberación de cuarentena. */
  public record ReleaseRequest(@NotNull UUID id, @NotNull UUID lotId, @Positive int vials,
      @NotBlank @Size(max = 500) String evidence, @NotBlank @Size(max = 1000) String note,
      @NotNull Instant occurredAt) {}

  /** Incorporación de una devolución confirmada en cuarentena. */
  public record QuarantinedReturnRequest(@NotNull UUID id, @NotNull UUID custodyEventId,
      @NotBlank @Size(max = 1000) String note) {}

  /** Inicio de conteo. */
  public record StartCountRequest(@NotNull UUID id, UUID vaccineId, @Size(max = 1000) String note) {}

  /** Lo contado de un lote. */
  public record CountLineRequest(@NotNull @PositiveOrZero Integer countedAvailable,
      @NotNull @PositiveOrZero Integer countedQuarantined) {}

  /** Motivo de la diferencia de un lote. */
  public record CountDecisionRequest(@NotNull UUID lotId, @NotBlank String reason,
      @NotBlank @Size(max = 1000) String note) {}

  /** Cierre de conteo. */
  public record CloseCountRequest(List<@Valid @NotNull CountDecisionRequest> decisions) {}

  /** Umbrales de alerta configurados. */
  public record ExpirySettings(List<Integer> alertDays) {}

  @GetMapping("/lots")
  @PreAuthorize(READ)
  public List<DepotService.DepotLot> lots(Authentication auth, @PathVariable UUID institutionId) {
    return service.listDepotLots(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/lots/{lotId}/kardex")
  @PreAuthorize(READ)
  public List<DepotService.DepotMovement> kardex(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID lotId) {
    return service.kardex(ActorResolver.actorId(auth), institutionId, lotId);
  }

  @GetMapping("/expiry-alerts")
  @PreAuthorize(READ)
  public List<DepotService.DepotLot> expiryAlerts(Authentication auth, @PathVariable UUID institutionId) {
    return service.listExpiryAlerts(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/expiry-settings")
  @PreAuthorize(READ)
  public ExpirySettings expirySettings() {
    return new ExpirySettings(service.alertDays());
  }

  @GetMapping("/intakes")
  @PreAuthorize(READ)
  public List<DepotService.IntakeSummary> intakes(Authentication auth, @PathVariable UUID institutionId) {
    return service.listIntakes(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/intakes/{intakeId}")
  @PreAuthorize(READ)
  public DepotService.IntakeView intake(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID intakeId) {
    return service.getIntake(ActorResolver.actorId(auth), institutionId, intakeId);
  }

  @PostMapping("/intakes")
  @PreAuthorize(WRITE)
  public ResponseEntity<DepotService.IntakeView> registerIntake(Authentication auth,
      @PathVariable UUID institutionId, @Valid @RequestBody IntakeRequest request) {
    var lines = request.lines().stream().map(l -> new DepotService.IntakeLine(l.movementId(), l.lotId(),
        l.newLot() == null ? null : new DepotService.NewLot(l.newLot().id(), l.newLot().vaccineId(),
            l.newLot().manufacturer(), l.newLot().lotNumber(), l.newLot().expiresOn(),
            l.newLot().dosesPerVial()), l.vials())).toList();
    var view = service.registerIntake(ActorResolver.actorId(auth), institutionId,
        new DepotService.IntakeCommand(request.id(), request.source(), request.supplier(),
            request.documentNumber(), request.receivedAt(), request.arrivalTemperature(),
            request.temperatureDecision(), request.note(), lines));
    return ResponseEntity.status(HttpStatus.CREATED).body(view);
  }

  @PostMapping("/write-offs")
  @PreAuthorize(WRITE)
  public ResponseEntity<DepotService.DepotMovement> writeOff(Authentication auth,
      @PathVariable UUID institutionId, @Valid @RequestBody WriteOffRequest r) {
    return created(service.writeOff(ActorResolver.actorId(auth), institutionId, r.id(), r.lotId(),
        r.balance(), r.vials(), r.reason(), r.note(), r.evidence(), r.occurredAt()));
  }

  @PostMapping("/quarantines")
  @PreAuthorize(WRITE)
  public ResponseEntity<DepotService.DepotMovement> quarantine(Authentication auth,
      @PathVariable UUID institutionId, @Valid @RequestBody QuarantineRequest r) {
    return created(service.quarantine(ActorResolver.actorId(auth), institutionId, r.id(), r.lotId(),
        r.vials(), r.reason(), r.note(), r.occurredAt()));
  }

  @PostMapping("/quarantine-releases")
  @PreAuthorize(WRITE)
  public ResponseEntity<DepotService.DepotMovement> release(Authentication auth,
      @PathVariable UUID institutionId, @Valid @RequestBody ReleaseRequest r) {
    return created(service.releaseQuarantine(ActorResolver.actorId(auth), institutionId, r.id(), r.lotId(),
        r.vials(), r.evidence(), r.note(), r.occurredAt()));
  }

  @GetMapping("/quarantined-returns")
  @PreAuthorize(READ)
  public List<DepotService.QuarantinedReturn> pendingQuarantinedReturns(Authentication auth,
      @PathVariable UUID institutionId) {
    return service.listPendingQuarantinedReturns(ActorResolver.actorId(auth), institutionId);
  }

  @PostMapping("/quarantined-returns")
  @PreAuthorize(WRITE)
  public ResponseEntity<DepotService.DepotMovement> incorporateQuarantinedReturn(Authentication auth,
      @PathVariable UUID institutionId, @Valid @RequestBody QuarantinedReturnRequest r) {
    return created(service.incorporateQuarantinedReturn(ActorResolver.actorId(auth), institutionId,
        r.id(), r.custodyEventId(), r.note()));
  }

  @GetMapping("/counts")
  @PreAuthorize(READ)
  public List<DepotService.CountSummary> counts(Authentication auth, @PathVariable UUID institutionId) {
    return service.listCounts(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/counts/{countId}")
  @PreAuthorize(READ)
  public DepotService.CountView count(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID countId) {
    return service.getCount(ActorResolver.actorId(auth), institutionId, countId);
  }

  @PostMapping("/counts")
  @PreAuthorize(WRITE)
  public ResponseEntity<DepotService.CountView> startCount(Authentication auth,
      @PathVariable UUID institutionId, @Valid @RequestBody StartCountRequest r) {
    return created(service.startCount(ActorResolver.actorId(auth), institutionId, r.id(), r.vaccineId(), r.note()));
  }

  @PutMapping("/counts/{countId}/lines/{lotId}")
  @PreAuthorize(WRITE)
  public DepotService.CountView recordCount(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID countId, @PathVariable UUID lotId, @Valid @RequestBody CountLineRequest r) {
    return service.recordCount(ActorResolver.actorId(auth), institutionId, countId, lotId,
        r.countedAvailable(), r.countedQuarantined());
  }

  @PostMapping("/counts/{countId}/close")
  @PreAuthorize(WRITE)
  public DepotService.CountView closeCount(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID countId, @Valid @RequestBody CloseCountRequest r) {
    var decisions = r.decisions() == null ? List.<DepotService.CountDecision>of()
        : r.decisions().stream().map(d -> new DepotService.CountDecision(d.lotId(), d.reason(), d.note())).toList();
    return service.closeCount(ActorResolver.actorId(auth), institutionId, countId, decisions);
  }

  @PostMapping("/counts/{countId}/cancel")
  @PreAuthorize(WRITE)
  public DepotService.CountView cancelCount(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID countId) {
    return service.cancelCount(ActorResolver.actorId(auth), institutionId, countId);
  }

  private static <T> ResponseEntity<T> created(T body) {
    return ResponseEntity.status(HttpStatus.CREATED).body(body);
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<ErrorResponse> conflict(DataIntegrityViolationException ignored) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("INVENTORY_CONFLICT",
        "La operación entra en conflicto con datos existentes; actualiza la vista antes de reintentar."));
  }
}
