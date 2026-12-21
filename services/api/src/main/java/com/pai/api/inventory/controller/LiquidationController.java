package com.pai.api.inventory.controller;

import com.pai.api.inventory.service.LiquidationService;
import com.pai.api.inventory.service.LiquidationService.CountedLine;
import com.pai.api.shared.exceptions.ErrorResponse;
import com.pai.api.shared.security.ActorResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Liquidación de la custodia por vacunador (etapa 4, doc 20): conteo, cierre con ajustes y actas. */
@RestController
@RequestMapping("/api/v1/institutions/{institutionId}/inventory")
@ConditionalOnProperty(name = "app.inventory.api-enabled", havingValue = "true")
public class LiquidationController {
  private static final String READ = "@authorization.hasPermission(authentication, 'INVENTORY_READ')";
  private static final String WRITE = "@authorization.hasPermission(authentication, 'INVENTORY_WRITE')";
  private static final String OWN = "@authorization.hasPermission(authentication, 'ATTENTION_CREATE')";

  private final LiquidationService service;

  public LiquidationController(LiquidationService service) {
    this.service = service;
  }

  /** Frascos cerrados contados; el resto solo aplica a lotes multidosis (nulo = 0). */
  public record LineRequest(@NotNull UUID custodyId, @NotNull @PositiveOrZero Integer closedVials,
      @PositiveOrZero Integer openVials, @PositiveOrZero Integer exhaustedVials,
      @PositiveOrZero Integer discardedVials, @PositiveOrZero Integer discardedDoses) {}

  /** {@code vaccinatorId} solo en el conteo presencial, donde {@code note} es obligatoria. */
  public record CountRequest(@NotNull UUID id, UUID vaccinatorId, UUID campaignId, @Size(max = 1000) String note,
      @NotEmpty List<@NotNull @Valid LineRequest> lines) {}

  public record AdjustmentRequest(@NotNull UUID custodyId, @NotBlank String reason, @NotNull Integer signedVials,
      @NotBlank @Size(max = 1000) String note) {}

  public record CloseRequest(@Size(max = 1000) String note, List<@NotNull @Valid AdjustmentRequest> adjustments) {}

  public record CancelRequest(@NotBlank @Size(max = 1000) String note) {}

  public record ExplanationRequest(@NotNull UUID id, @NotBlank String reason, @NotBlank @Size(max = 1000) String note) {}

  @GetMapping("/liquidations")
  @PreAuthorize(READ)
  public List<LiquidationService.Summary> list(Authentication auth, @PathVariable UUID institutionId,
      @RequestParam(required = false) UUID vaccinatorId, @RequestParam(required = false) UUID campaignId) {
    return service.list(ActorResolver.actorId(auth), institutionId, vaccinatorId, campaignId);
  }

  @GetMapping("/liquidations/vaccinators")
  @PreAuthorize(READ)
  public List<LiquidationService.VaccinatorStatus> vaccinators(Authentication auth, @PathVariable UUID institutionId) {
    return service.vaccinators(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/liquidations/unexplained")
  @PreAuthorize(READ)
  public List<LiquidationService.Unexplained> unexplained(Authentication auth, @PathVariable UUID institutionId) {
    return service.unexplained(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/liquidations/sheet")
  @PreAuthorize(WRITE)
  public LiquidationService.Sheet sheet(Authentication auth, @PathVariable UUID institutionId,
      @RequestParam UUID vaccinatorId) {
    return service.sheetFor(ActorResolver.actorId(auth), institutionId, vaccinatorId);
  }

  @GetMapping("/liquidations/{id}")
  @PreAuthorize(READ)
  public LiquidationService.View get(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID id) {
    return service.get(ActorResolver.actorId(auth), institutionId, id);
  }

  @PostMapping("/liquidations")
  @PreAuthorize(WRITE)
  public ResponseEntity<LiquidationService.View> count(Authentication auth, @PathVariable UUID institutionId,
      @Valid @RequestBody CountRequest r) {
    if (r.vaccinatorId() == null) throw new IllegalArgumentException("Indica el vacunador.");
    return created(service.countFor(ActorResolver.actorId(auth), institutionId, r.id(), r.vaccinatorId(),
        r.campaignId(), r.note(), lines(r)));
  }

  @PostMapping("/liquidations/{id}/close")
  @PreAuthorize(WRITE)
  public LiquidationService.View close(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID id,
      @Valid @RequestBody CloseRequest r) {
    var adjustments = r.adjustments() == null ? List.<LiquidationService.Adjustment>of() : r.adjustments().stream()
        .map(a -> new LiquidationService.Adjustment(a.custodyId(), a.reason(), a.signedVials(), a.note())).toList();
    return service.close(ActorResolver.actorId(auth), institutionId, id, r.note(), adjustments);
  }

  @PostMapping("/liquidations/{id}/cancel")
  @PreAuthorize(WRITE)
  public LiquidationService.View cancel(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID id,
      @Valid @RequestBody CancelRequest r) {
    return service.cancel(ActorResolver.actorId(auth), institutionId, id, r.note());
  }

  @PostMapping("/liquidations/adjustments/{adjustmentId}/explanations")
  @PreAuthorize(WRITE)
  public ResponseEntity<LiquidationService.View> explain(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID adjustmentId, @Valid @RequestBody ExplanationRequest r) {
    return created(service.explain(ActorResolver.actorId(auth), institutionId, r.id(), adjustmentId, r.reason(),
        r.note()));
  }

  @GetMapping("/my-liquidations")
  @PreAuthorize(OWN)
  public List<LiquidationService.Summary> mine(Authentication auth, @PathVariable UUID institutionId) {
    return service.listMine(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/my-liquidations/sheet")
  @PreAuthorize(OWN)
  public LiquidationService.Sheet mySheet(Authentication auth, @PathVariable UUID institutionId) {
    return service.mySheet(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/my-liquidations/{id}")
  @PreAuthorize(OWN)
  public LiquidationService.View getMine(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID id) {
    return service.getMine(ActorResolver.actorId(auth), institutionId, id);
  }

  @PostMapping("/my-liquidations")
  @PreAuthorize(OWN)
  public ResponseEntity<LiquidationService.View> countMine(Authentication auth, @PathVariable UUID institutionId,
      @Valid @RequestBody CountRequest r) {
    UUID actor = ActorResolver.actorId(auth);
    if (r.vaccinatorId() != null && !r.vaccinatorId().equals(actor))
      throw new IllegalArgumentException("Solo puedes contar tu propia custodia.");
    return created(service.countMine(actor, institutionId, r.id(), r.campaignId(), r.note(), lines(r)));
  }

  private static List<CountedLine> lines(CountRequest r) {
    return r.lines().stream().map(l -> new CountedLine(l.custodyId(), l.closedVials(), zero(l.openVials()),
        zero(l.exhaustedVials()), zero(l.discardedVials()), zero(l.discardedDoses()))).toList();
  }

  private static int zero(Integer value) {
    return value == null ? 0 : value;
  }

  private static ResponseEntity<LiquidationService.View> created(LiquidationService.View view) {
    return ResponseEntity.status(HttpStatus.CREATED).body(view);
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<ErrorResponse> conflict(DataIntegrityViolationException ignored) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("INVENTORY_CONFLICT",
        "La operación entra en conflicto con datos existentes; actualiza la vista antes de reintentar."));
  }
}
