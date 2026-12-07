package com.pai.api.synchronization.service.command;

import com.pai.api.attentions.dto.UpdateAttentionRequest;
import com.pai.api.attentions.service.AttentionService;
import com.pai.api.synchronization.dto.SyncOperation;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class UpdateAttentionCommandHandler implements SyncCommandHandler {
  private final AttentionService attentions;
  private final SyncPayloadConverter payload;
  public UpdateAttentionCommandHandler(AttentionService attentions, SyncPayloadConverter payload) {
    this.attentions = attentions;
    this.payload = payload;
  }
  @Override public String commandType() { return "UPDATE_ATTENTION"; }
  @Override public String permission() { return "ATTENTION_CREATE"; }
  @Override public void apply(UUID actorId, String operationId, SyncOperation operation) {
    attentions.updateOffline(actorId, operationId, operation.aggregateId(),
        payload.convert(operation, UpdateAttentionRequest.class));
  }
}
