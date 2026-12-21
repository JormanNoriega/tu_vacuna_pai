package com.pai.api.inventory.controller;

import com.pai.api.inventory.service.AttentionCampaignService;
import com.pai.api.inventory.service.CampaignPlanService;
import com.pai.api.inventory.service.CampaignProgressService;
import com.pai.api.inventory.service.PlaceService;
import com.pai.api.shared.exceptions.ErrorResponse;
import com.pai.api.shared.security.ActorResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Jornadas y territorio (etapa 5, doc 21): lugares, preparación, progreso y jornada de una atención. */
@RestController
@RequestMapping("/api/v1/institutions/{institutionId}/inventory")
@ConditionalOnProperty(name = "app.inventory.api-enabled", havingValue = "true")
public class CampaignPlanController {
  private static final String READ = "@authorization.hasPermission(authentication, 'INVENTORY_READ')";
  private static final String WRITE = "@authorization.hasPermission(authentication, 'INVENTORY_WRITE')";
  private static final String OWN = "@authorization.hasPermission(authentication, 'ATTENTION_CREATE')";
  private static final String READ_ATTENTION = " and @authorization.hasPermission(authentication, 'ATTENTION_READ')";

  private final PlaceService places;
  private final CampaignPlanService plans;
  private final CampaignProgressService progress;
  private final AttentionCampaignService attentions;

  public CampaignPlanController(PlaceService places, CampaignPlanService plans, CampaignProgressService progress,
      AttentionCampaignService attentions) {
    this.places = places;
    this.plans = plans;
    this.progress = progress;
    this.attentions = attentions;
  }

  public record PlaceRequest(@NotNull UUID municipalityId, @NotBlank String kind, @NotBlank @Size(max = 120) String name,
      @Size(max = 30) String officialCode, @DecimalMin("-90") @DecimalMax("90") Double latitude,
      @DecimalMin("-180") @DecimalMax("180") Double longitude, @NotNull Boolean active) {}

  public record PlanRequest(@NotBlank @Size(max = 200) String name, @Size(max = 200) String location,
      @NotNull LocalDate startsOn, @NotNull LocalDate endsOn, @Positive Integer goalPeople,
      @Size(max = 200) List<@NotNull UUID> placeIds) {}

  public record CoverageRequest(@NotNull @Size(max = 200) List<@NotNull UUID> placeIds) {}

  /** {@code campaignId} ausente quita la jornada de la atención. */
  public record AttentionCampaignRequest(@NotNull UUID id, UUID campaignId, UUID placeId,
      @NotBlank @Size(max = 1000) String note) {}

  @GetMapping("/places")
  @PreAuthorize(READ)
  public List<PlaceService.Place> places(Authentication auth, @PathVariable UUID institutionId) {
    return places.list(ActorResolver.actorId(auth), institutionId);
  }

  @PutMapping("/places/{placeId}")
  @PreAuthorize(WRITE)
  public PlaceService.Place savePlace(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID placeId,
      @Valid @RequestBody PlaceRequest r) {
    return places.save(ActorResolver.actorId(auth), institutionId, placeId, new PlaceService.Data(r.municipalityId(),
        r.kind(), r.name(), r.officialCode(), r.latitude(), r.longitude(), r.active()));
  }

  @GetMapping("/campaigns/{campaignId}")
  @PreAuthorize(READ)
  public CampaignProgressService.Detail detail(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID campaignId) {
    return progress.detail(ActorResolver.actorId(auth), institutionId, campaignId);
  }

  @PutMapping("/campaigns/{campaignId}")
  @PreAuthorize(WRITE)
  public ResponseEntity<Void> save(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID campaignId,
      @Valid @RequestBody PlanRequest r) {
    plans.save(ActorResolver.actorId(auth), institutionId, campaignId, new CampaignPlanService.Plan(r.name(), r.location(),
        r.startsOn(), r.endsOn(), r.goalPeople(), r.placeIds()));
    return ResponseEntity.noContent().build();
  }

  @PutMapping("/campaigns/{campaignId}/participants/{vaccinatorId}")
  @PreAuthorize(WRITE)
  public ResponseEntity<Void> assign(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID campaignId,
      @PathVariable UUID vaccinatorId, @Valid @RequestBody CoverageRequest r) {
    plans.assign(ActorResolver.actorId(auth), institutionId, campaignId, vaccinatorId, r.placeIds());
    return ResponseEntity.noContent().build();
  }

  @DeleteMapping("/campaigns/{campaignId}/participants/{vaccinatorId}")
  @PreAuthorize(WRITE)
  public ResponseEntity<Void> remove(Authentication auth, @PathVariable UUID institutionId, @PathVariable UUID campaignId,
      @PathVariable UUID vaccinatorId) {
    plans.remove(ActorResolver.actorId(auth), institutionId, campaignId, vaccinatorId);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/campaigns/{campaignId}/attentions")
  @PreAuthorize(READ + READ_ATTENTION)
  public List<CampaignProgressService.AttentionRow> attentions(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID campaignId) {
    return progress.attentions(ActorResolver.actorId(auth), institutionId, campaignId);
  }

  @GetMapping("/campaign-notices")
  @PreAuthorize(READ)
  public List<CampaignProgressService.Notice> unresolved(Authentication auth, @PathVariable UUID institutionId) {
    return progress.unresolved(ActorResolver.actorId(auth), institutionId);
  }

  @GetMapping("/attention-campaigns/{attentionId}")
  @PreAuthorize(READ + READ_ATTENTION)
  public AttentionCampaignService.AttentionLink link(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID attentionId) {
    return attentions.get(ActorResolver.actorId(auth), institutionId, attentionId);
  }

  @PutMapping("/attention-campaigns/{attentionId}")
  @PreAuthorize(WRITE + READ_ATTENTION)
  public AttentionCampaignService.AttentionLink correct(Authentication auth, @PathVariable UUID institutionId,
      @PathVariable UUID attentionId, @Valid @RequestBody AttentionCampaignRequest r) {
    return attentions.correct(ActorResolver.actorId(auth), institutionId, attentionId, r.id(), r.campaignId(), r.placeId(),
        r.note());
  }

  @GetMapping("/my-campaigns")
  @PreAuthorize(OWN)
  public List<CampaignProgressService.MyCampaign> mine(Authentication auth, @PathVariable UUID institutionId) {
    return progress.mine(ActorResolver.actorId(auth), institutionId);
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<ErrorResponse> conflict(DataIntegrityViolationException ignored) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("CAMPAIGN_CONFLICT",
        "La operación entra en conflicto con datos existentes; actualiza la vista antes de reintentar."));
  }
}
