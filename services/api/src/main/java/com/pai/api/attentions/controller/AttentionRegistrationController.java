package com.pai.api.attentions.controller;

import com.pai.api.attentions.dto.AttentionResponse;
import com.pai.api.attentions.dto.RegisterAttentionRequest;
import com.pai.api.attentions.service.AttentionRegistrationService;
import com.pai.api.shared.security.ActorResolver;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/attentions")
public class AttentionRegistrationController {
  private final AttentionRegistrationService registrations;

  public AttentionRegistrationController(AttentionRegistrationService registrations) {
    this.registrations = registrations;
  }

  @PostMapping("/{id}/registration")
  @PreAuthorize("@authorization.hasPermission(authentication, 'ATTENTION_CREATE')")
  public ResponseEntity<AttentionResponse> register(Authentication authentication,
      @PathVariable UUID id, @RequestHeader("Idempotency-Key") UUID operationId,
      @Valid @RequestBody RegisterAttentionRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED).body(registrations.register(
        ActorResolver.actorId(authentication), operationId.toString(), id, request));
  }
}
