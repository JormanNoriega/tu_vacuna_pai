package com.pai.api.synchronization.service.command;

import com.pai.api.attentions.dto.RegisterAttentionRequest;
import com.pai.api.attentions.service.AttentionRegistrationService;
import com.pai.api.synchronization.dto.SyncOperation;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class RegisterAttentionCommandHandler implements SyncCommandHandler {
  private final AttentionRegistrationService registrations;
  private final SyncPayloadConverter payload;

  public RegisterAttentionCommandHandler(AttentionRegistrationService registrations,
      SyncPayloadConverter payload) {
    this.registrations = registrations;
    this.payload = payload;
  }

  @Override
  public String commandType() { return "REGISTER_ATTENTION"; }

  @Override
  public String permission() { return "ATTENTION_CREATE"; }

  @Override
  public void apply(UUID actorId, String operationId, SyncOperation operation) {
    registrations.register(actorId, operationId, operation.aggregateId(),
        payload.convert(operation, RegisterAttentionRequest.class));
  }
}
