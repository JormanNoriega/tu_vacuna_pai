package com.pai.api.attentions.service;

import com.pai.api.attentions.dto.AttentionResponse;
import com.pai.api.attentions.dto.RegisterAttentionRequest;
import com.pai.api.audit.AuditAction;
import com.pai.api.audit.AuditResourceType;
import com.pai.api.identity.service.DataScope;
import com.pai.api.identity.service.IdentityService;
import com.pai.api.shared.application.IdempotencyCoordinator;
import jakarta.validation.Validator;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Una transaccion para atencion, dosis, efectos logisticos, auditoria e idempotencia. */
@Service
public class AttentionRegistrationService {
  private final AttentionService attentions;
  private final IdempotencyCoordinator coordinator;
  private final IdentityService identity;
  private final DataScope scope;
  private final Validator validator;

  public AttentionRegistrationService(AttentionService attentions,
      IdempotencyCoordinator coordinator, IdentityService identity, DataScope scope,
      Validator validator) {
    this.attentions = attentions;
    this.coordinator = coordinator;
    this.identity = identity;
    this.scope = scope;
    this.validator = validator;
  }

  @Transactional
  public AttentionResponse register(UUID actorId, String operationId, UUID attentionId,
      RegisterAttentionRequest request) {
    if (attentionId == null || request == null) {
      throw new IllegalArgumentException("La atencion es obligatoria.");
    }
    var violations = validator.validate(request);
    if (!violations.isEmpty()) {
      throw new IllegalArgumentException(violations.iterator().next().getMessage());
    }
    var ids = new HashSet<UUID>();
    for (var dose : request.doses()) {
      if (!ids.add(dose.id())) {
        throw new IllegalArgumentException("Una dosis no puede repetirse en la atencion.");
      }
    }
    return coordinator.execute(operationId, "REGISTER_ATTENTION", AttentionResponse.class,
        () -> {
          var actor = identity.resolve(actorId);
          return new IdempotencyCoordinator.AuditContext(actorId, scope.institutionOf(actor),
              AuditAction.ATTENTION_COMPLETED, AuditResourceType.ATTENTION);
        },
        () -> Map.of("attentionId", attentionId, "registration", request),
        () -> {
          // Los comandos internos no generan operaciones de sincronizacion independientes.
          // Sus transacciones REQUIRED se unen a esta: cualquier fallo revierte el conjunto.
          attentions.create(actorId, null, attentionId, request.attention());
          for (var dose : request.doses()) {
            attentions.registerDose(actorId, null, attentionId, dose.id(), dose.data());
          }
          var response = attentions.finishRegistration(actorId, attentionId);
          return new IdempotencyCoordinator.WriteResult<>(attentionId, response);
        });
  }
}
