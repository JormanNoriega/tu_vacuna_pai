package com.pai.api.attentions.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pai.api.attentions.dto.AppliedDoseResponse;
import com.pai.api.attentions.dto.AttentionResponse;
import com.pai.api.attentions.dto.CancelDoseRequest;
import com.pai.api.attentions.dto.CreateAttentionRequest;
import com.pai.api.attentions.dto.RegisterDoseRequest;
import com.pai.api.attentions.dto.UpdateAttentionRequest;
import com.pai.api.attentions.entity.AppliedDoseEntity;
import com.pai.api.attentions.entity.AttentionEntity;
import com.pai.api.attentions.exception.AttentionNotFoundException;
import com.pai.api.attentions.exception.InvalidClinicalStateException;
import com.pai.api.attentions.repository.AppliedDoseRepository;
import com.pai.api.attentions.repository.AttentionRepository;
import com.pai.api.attentions.service.VaccineCatalogPolicy.DoseSelection;
import com.pai.api.audit.AuditAction;
import com.pai.api.audit.AuditResourceType;
import com.pai.api.audit.service.AuditService;
import com.pai.api.catalog.exception.OptimisticCatalogException;
import com.pai.api.catalog.service.VaccineFlyweight;
import com.pai.api.catalog.service.VaccineFlyweightFactory;
import com.pai.api.identity.entity.InstitutionEntity;
import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.identity.service.DataScope;
import com.pai.api.identity.service.IdentityService;
import com.pai.api.shared.application.IdempotencyCoordinator;
import com.pai.api.synchronization.service.ProcessedOperationsService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

class AttentionServiceTest {

  private static final UUID ACTOR_ID = UUID.randomUUID();
  private static final UUID INSTITUTION_ID = UUID.randomUUID();
  private static final UUID PATIENT_ID = UUID.randomUUID();
  private static final String OPERATION_ID = "22222222-2222-2222-2222-222222222222";

  private AttentionRepository attentions;
  private AppliedDoseRepository doses;
  private PatientScopePolicy patientScope;
  private VaccineCatalogPolicy catalogPolicy;
  private IdentityService identity;
  private DataScope dataScope;
  private AuditService audit;
  private ProcessedOperationsService processedOperations;
  private AttentionService service;
  private AttentionCampaignPolicy campaigns;

  @BeforeEach
  void setUp() {
    attentions = mock(AttentionRepository.class);
    doses = mock(AppliedDoseRepository.class);
    patientScope = mock(PatientScopePolicy.class);
    catalogPolicy = mock(VaccineCatalogPolicy.class);
    identity = mock(IdentityService.class);
    dataScope = new DataScope();
    audit = mock(AuditService.class);
    processedOperations = mock(ProcessedOperationsService.class);
    IdempotencyCoordinator coordinator = new IdempotencyCoordinator(audit, processedOperations);
    AttentionMapper mapper = new AttentionMapper();
    campaigns = mock(AttentionCampaignPolicy.class);
    when(campaigns.resolve(any(), any(), any())).thenAnswer(call ->
        new AttentionCampaignPolicy.Link(call.getArgument(1), call.getArgument(2), false));
    service = new AttentionService(
        attentions,
        doses,
        patientScope,
        catalogPolicy,
        identity,
        dataScope,
        coordinator,
        mapper,
        new DoseCommandPayloadFactory(new ObjectMapper()),
        lotPolicy(),
        mock(DoseLogisticsPolicy.class),
        campaigns);
  }

  private InstitutionEntity institution() {
    return new InstitutionEntity(
        INSTITUTION_ID,
        "HOSP-A",
        "Hospital A",
        InstitutionEntity.Status.ACTIVE,
        (short) 72,
        Instant.now(),
        Instant.now());
  }

  private AuthorizedUser actor() {
    return new AuthorizedUser(
        ACTOR_ID,
        "vac@hosp.a",
        "Ana Vacunadora",
        institution(),
        List.of("VACCINATOR"),
        List.of("ATTENTION_CREATE", "ATTENTION_READ", "PATIENT_READ"),
        Instant.now());
  }

  private AttentionEntity attention(String status) {
    AttentionEntity attention = new AttentionEntity(
        UUID.randomUUID(),
        PATIENT_ID,
        ACTOR_ID,
        INSTITUTION_ID,
        Instant.now(),
        1L,
        null,
        Instant.now());
    if ("COMPLETED".equals(status)) {
      attention.complete(Instant.now());
    } else if ("CANCELLED".equals(status)) {
      attention.cancel(Instant.now());
    }
    return attention;
  }

  private AppliedDoseEntity dose(UUID attentionId) {
    return AppliedDoseEntity.builder()
        .attentionId(attentionId)
        .applicationDate(Instant.now())
        .vaccine(UUID.randomUUID(), "Influenza", "INF", 3L)
        .dose(null, "Primera dosis", "1")
        .build();
  }

  private DoseSelection selection(UUID vaccineId, UUID doseOptionId) {
    VaccineFlyweight vaccine = new VaccineFlyweightFactory()
        .getFlyweight("INF", "Influenza", "PAI", false, false);
    return new DoseSelection(
        vaccineId,
        vaccine,
        1L,
        doseOptionId,
        "Primera dosis",
        "1",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void create_assignsConsecutiveDraftAndAudits() {
    UUID patientId = PATIENT_ID;
    when(processedOperations.find(OPERATION_ID, AttentionResponse.class))
        .thenReturn(Optional.empty());
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(patientScope.existsInInstitution(patientId, INSTITUTION_ID)).thenReturn(true);
    when(attentions.maxConsecutive(INSTITUTION_ID)).thenReturn(4L);
    when(attentions.save(any(AttentionEntity.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    AttentionResponse response = service.create(
        ACTOR_ID,
        OPERATION_ID,
        new CreateAttentionRequest(patientId, null, "Control", null, null, null, 4.60971, -74.08175, null, null));

    assertThat(response.status()).isEqualTo("DRAFT");
    assertThat(response.consecutive()).isEqualTo(5L);
    assertThat(response.institutionId()).isEqualTo(INSTITUTION_ID);
    assertThat(response.professionalId()).isEqualTo(ACTOR_ID);
    assertThat(response.latitude()).isEqualTo(4.60971);
    assertThat(response.longitude()).isEqualTo(-74.08175);
    verify(audit)
        .record(argThat(record -> record.actorId().equals(ACTOR_ID)
            && record.institutionId().equals(INSTITUTION_ID)
            && record.action() == AuditAction.ATTENTION_CREATED
            && record.resourceType() == AuditResourceType.ATTENTION
            && record.clientOperationId().equals(UUID.fromString(OPERATION_ID))));
    verify(processedOperations)
        .record(eq(OPERATION_ID), eq("CREATE_ATTENTION"), any(), any(), any(), any());
  }

  @Test
  void update_savesAndAuditsWhenVersionMatches() {
    AttentionEntity draft = attention("DRAFT");
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(draft.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(draft));
    when(attentions.saveAndFlush(any(AttentionEntity.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(doses.findByAttentionIdOrderByCreatedAtAsc(draft.getId())).thenReturn(List.of());

    AttentionResponse response = service.update(
        ACTOR_ID,
        draft.getId(),
        new UpdateAttentionRequest(null, "cambio", true, true, null, draft.getVersion()));

    assertThat(response.completeScheme()).isTrue();
    assertThat(response.paiwebRegistered()).isTrue();
    verify(attentions).saveAndFlush(draft);
    verify(audit).record(argThat(record -> record.action() == AuditAction.ATTENTION_UPDATED));
  }

  @Test
  void update_rejectsVersionMismatch() {
    AttentionEntity draft = attention("DRAFT");
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(draft.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(draft));

    assertThatThrownBy(() -> service.update(
            ACTOR_ID,
            draft.getId(),
            new UpdateAttentionRequest(null, "cambio", null, null, null, draft.getVersion() + 1)))
        .isInstanceOf(OptimisticCatalogException.class);
    verify(attentions, never()).save(any());
    verify(attentions, never()).saveAndFlush(any());
  }

  @Test
  void update_rejectsCompletedAttention() {
    AttentionEntity completed = attention("COMPLETED");
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(completed.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(completed));

    assertThatThrownBy(() -> service.update(
            ACTOR_ID,
            completed.getId(),
            new UpdateAttentionRequest(null, "cambio", null, null, null, 0L)))
        .isInstanceOf(InvalidClinicalStateException.class);
    verify(attentions, never()).save(any());
    verify(attentions, never()).saveAndFlush(any());
  }

  @Test
  void get_rejectsAttentionFromOtherInstitution() {
    UUID id = UUID.randomUUID();
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(id, INSTITUTION_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.get(ACTOR_ID, id))
        .isInstanceOf(AttentionNotFoundException.class);
  }

  @Test
  void registerDose_rejectedWhenAttentionCancelled() {
    AttentionEntity cancelled = attention("CANCELLED");
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(cancelled.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(cancelled));

    assertThatThrownBy(() -> service.registerDose(
            ACTOR_ID,
            OPERATION_ID,
            cancelled.getId(),
            new RegisterDoseRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null)))
        .isInstanceOf(InvalidClinicalStateException.class);
    verify(doses, never()).saveAndFlush(any());
  }

  @Test
  void registerDose_snapshotsCatalogValuesAndPersists() {
    AttentionEntity draft = attention("DRAFT");
    UUID vaccineId = UUID.randomUUID();
    UUID doseOptionId = UUID.randomUUID();
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(draft.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(draft));
    when(processedOperations.find(OPERATION_ID, AppliedDoseResponse.class))
        .thenReturn(Optional.empty());
    when(catalogPolicy.resolve(any())).thenReturn(selection(vaccineId, doseOptionId));
    when(doses.saveAndFlush(any(AppliedDoseEntity.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    var response = service.registerDose(
        ACTOR_ID,
        OPERATION_ID,
        draft.getId(),
        new RegisterDoseRequest(
            vaccineId,
            doseOptionId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null));

    assertThat(response.vaccineNameSnapshot()).isEqualTo("Influenza");
    assertThat(response.vaccineCodeSnapshot()).isEqualTo("INF");
    assertThat(response.doseLabelSnapshot()).isEqualTo("Primera dosis");
    assertThat(response.catalogVersion()).isEqualTo(1);
    assertThat(response.status()).isEqualTo("REGISTERED");

    ArgumentCaptor<AppliedDoseEntity> captor = ArgumentCaptor.forClass(AppliedDoseEntity.class);
    verify(doses).saveAndFlush(captor.capture());
    assertThat(captor.getValue().getApplicationDate()).isNotNull();
    verify(audit)
        .record(argThat(record -> record.actorId().equals(ACTOR_ID)
            && record.institutionId().equals(INSTITUTION_ID)
            && record.action() == AuditAction.DOSE_REGISTERED
            && record.resourceType() == AuditResourceType.APPLIED_DOSE));
  }

  @Test
  void cancelDose_rejectsAlreadyCancelledDose() {
    AttentionEntity draft = attention("DRAFT");
    AppliedDoseEntity applied = dose(draft.getId());
    applied.cancel("dosis aplicada por error", ACTOR_ID, Instant.now());
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(draft.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(draft));
    when(doses.findByIdAndAttentionId(applied.getId(), draft.getId()))
        .thenReturn(Optional.of(applied));

    assertThatThrownBy(() -> service.cancelDose(
            ACTOR_ID, draft.getId(), applied.getId(), new CancelDoseRequest("otra vez cancelada")))
        .isInstanceOf(InvalidClinicalStateException.class);
    verify(doses, never()).saveAndFlush(any());
  }

  @Test
  void listByPatient_isScopedToInstitution() {
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    AttentionEntity first = attention("COMPLETED");
    when(attentions.findByInstitutionIdAndPatientIdOrderByAttentionDateDesc(
            INSTITUTION_ID, PATIENT_ID))
        .thenReturn(List.of(first));
    when(doses.findByAttentionIdInOrderByCreatedAtAsc(List.of(first.getId())))
        .thenReturn(List.of());

    List<AttentionResponse> result = service.listByPatient(ACTOR_ID, PATIENT_ID);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).id()).isEqualTo(first.getId());
    verify(doses).findByAttentionIdInOrderByCreatedAtAsc(List.of(first.getId()));
    verify(doses, never()).findByAttentionIdOrderByCreatedAtAsc(any());
  }

  @Test
  void complete_transitionsDraftToCompleted() {
    AttentionEntity draft = attention("DRAFT");
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(draft.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(draft));
    when(attentions.save(any(AttentionEntity.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(doses.findByAttentionIdOrderByCreatedAtAsc(draft.getId())).thenReturn(List.of(dose(draft.getId())));

    AttentionResponse response = service.complete(ACTOR_ID, draft.getId());

    assertThat(response.status()).isEqualTo("COMPLETED");
    verify(audit)
        .record(argThat(record -> record.actorId().equals(ACTOR_ID)
            && record.institutionId().equals(INSTITUTION_ID)
            && record.action() == AuditAction.ATTENTION_COMPLETED
            && record.resourceType() == AuditResourceType.ATTENTION));
  }

  @Test
  void complete_rejectsAnEmptyAttention() {
    AttentionEntity draft = attention("DRAFT");
    when(identity.resolve(ACTOR_ID)).thenReturn(actor());
    when(attentions.findByIdAndInstitutionId(draft.getId(), INSTITUTION_ID))
        .thenReturn(Optional.of(draft));
    assertThatThrownBy(() -> service.complete(ACTOR_ID, draft.getId()))
        .isInstanceOf(InvalidClinicalStateException.class);
    assertThat(draft.getStatus().code()).isEqualTo("DRAFT");
    verify(attentions, never()).save(any());
  }

  private static ClinicalLotPolicy lotPolicy() {
    ClinicalLotPolicy policy = mock(ClinicalLotPolicy.class);
    org.mockito.Mockito.when(policy.resolve(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
        org.mockito.ArgumentMatchers.any())).thenReturn(new ClinicalLotPolicy.LotReference(null, null, null, false));
    return policy;
  }
}
