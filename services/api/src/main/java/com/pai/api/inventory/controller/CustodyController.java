package com.pai.api.inventory.controller;

import com.pai.api.inventory.service.CustodyLedgerService;
import com.pai.api.inventory.service.DeliveryActService;
import com.pai.api.shared.exceptions.ErrorResponse;
import com.pai.api.shared.security.ActorResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Custodia por vacunador y lote, adopción de la historia y actas de entrega (doc 18).
 * Administración con {@code INVENTORY_READ}/{@code INVENTORY_WRITE}; «Mi custodia» con {@code ATTENTION_CREATE}.
 */
@RestController
@RequestMapping("/api/v1/institutions/{institutionId}/inventory")
@ConditionalOnProperty(name = "app.inventory.api-enabled", havingValue = "true")
public class CustodyController {
  private static final String READ = "@authorization.hasPermission(authentication, 'INVENTORY_READ')";
  private static final String WRITE = "@authorization.hasPermission(authentication, 'INVENTORY_WRITE')";
  private static final String OWN = "@authorization.hasPermission(authentication, 'ATTENTION_CREATE')";

  private final CustodyLedgerService ledger;
  private final DeliveryActService acts;

  public CustodyController(CustodyLedgerService ledger, DeliveryActService acts) {
    this.ledger = ledger;
    this.acts = acts;
  }

  /** Adopción del residuo de una entrega histórica. */
  public record AdoptionRequest(@NotNull UUID id, @NotNull UUID assignmentId, @PositiveOrZero int vials,
      @Size(max = 1000) String note) {}

  /** Corrección de una adopción: {@code IN} suma, {@code OUT} resta. */
  public record AdoptionCorrectionRequest(@NotNull UUID id, @NotBlank String direction, @Positive int vials,
      @NotBlank @Size(max = 1000) String note) {}

  /** Línea del acta. */
  public record DeliveryActLineRequest(@NotNull UUID lotId, @Positive int vials) {}

  /** Acta de entrega con varios lotes. */
  public record DeliveryActRequest(@NotNull UUID id, @NotNull UUID vaccinatorId, UUID campaignId,
      @NotNull Instant deliveredAt, @NotBlank @Size(max = 1000) String note,
      @NotEmpty @Size(max = 30) List<@Valid @NotNull DeliveryActLineRequest> lines) {}

  @GetMapping("/custodies")
  @PreAuthorize(READ)
  public List<CustodyLedgerService.Custody> custodies(Authentication auth, @PathVariable UUID institutionId) {
    return ledger.listCustodies(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/custodies/{custodyId}/movements")
  @PreAuthorize(READ)
  public List<CustodyLedgerService.Movement> kardex(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID custodyId) {
    return ledger.kardex(ActorResolver.actorId(auth), institutionId, custodyId);
  }

  @GetMapping("/custodies/{custodyId}/adoptions")
  @PreAuthorize(READ)
  public List<CustodyLedgerService.Adoption> adoptions(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID custodyId) {
    return ledger.listAdoptions(ActorResolver.actorId(auth), institutionId, custodyId);
  }

  @GetMapping("/custodies/historical-pending")
  @PreAuthorize(READ)
  public List<CustodyLedgerService.PendingHistorical> historicalPending(Authentication auth,
      @PathVariable UUID institutionId, @RequestParam UUID vaccinatorId) {
    return ledger.listPendingHistorical(ActorResolver.actorId(auth), institutionId, vaccinatorId);
  }

  @PostMapping("/custodies/adoptions")
  @PreAuthorize(WRITE)
  public ResponseEntity<CustodyLedgerService.Adoption> adopt(Authentication auth, @PathVariable UUID institutionId,
      @Valid @RequestBody AdoptionRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED).body(ledger.adopt(ActorResolver.actorId(auth), institutionId,
        request.id(), request.assignmentId(), request.vials(), request.note()));
  }

  @PostMapping("/custodies/adoptions/{adoptionId}/corrections")
  @PreAuthorize(WRITE)
  public ResponseEntity<CustodyLedgerService.Adoption> correct(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID adoptionId, @Valid @RequestBody AdoptionCorrectionRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED).body(ledger.correctAdoption(ActorResolver.actorId(auth),
        institutionId, request.id(), adoptionId, request.direction(), request.vials(), request.note()));
  }

  @GetMapping("/my-custody")
  @PreAuthorize(OWN)
  public List<CustodyLedgerService.Custody> myCustody(Authentication auth, @PathVariable UUID institutionId) {
    return ledger.listMine(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/my-custody/{custodyId}/movements")
  @PreAuthorize(OWN)
  public List<CustodyLedgerService.Movement> myKardex(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID custodyId) {
    return ledger.myKardex(ActorResolver.actorId(auth), institutionId, custodyId);
  }

  @GetMapping("/delivery-acts")
  @PreAuthorize(READ)
  public List<DeliveryActService.Act> deliveryActs(Authentication auth, @PathVariable UUID institutionId) {
    return acts.list(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/delivery-acts/{actId}")
  @PreAuthorize(READ)
  public DeliveryActService.Act deliveryAct(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID actId) {
    return acts.get(ActorResolver.actorId(auth), institutionId, actId);
  }

  @PostMapping("/delivery-acts")
  @PreAuthorize(WRITE)
  public ResponseEntity<DeliveryActService.Act> createDeliveryAct(Authentication auth,
      @PathVariable UUID institutionId, @Valid @RequestBody DeliveryActRequest request) {
    var lines = request.lines().stream().map(l -> new DeliveryActService.Line(l.lotId(), l.vials())).toList();
    return ResponseEntity.status(HttpStatus.CREATED).body(acts.create(ActorResolver.actorId(auth), institutionId,
        request.id(), request.vaccinatorId(), request.campaignId(), request.deliveredAt(), request.note(), lines));
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<ErrorResponse> conflict(DataIntegrityViolationException ignored) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("INVENTORY_CONFLICT",
        "La operación entra en conflicto con datos existentes; actualiza la vista antes de reintentar."));
  }
}
