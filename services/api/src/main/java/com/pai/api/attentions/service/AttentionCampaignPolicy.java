package com.pai.api.attentions.service;

import java.util.UUID;

/**
 * Jornada y lugar declarados al registrar una atención (doc 21, §5). La vacuna ya se aplicó: un dato de
 * jornada desconocido nunca rechaza la atención; se guarda sin ese vínculo y queda un aviso.
 */
public interface AttentionCampaignPolicy {

  /** Vínculo que se puede guardar. {@code unresolved}: lo declarado no existe en la institución. */
  record Link(UUID campaignId, UUID placeId, boolean unresolved) {}

  /** Bloquea la jornada en modo compartido: nadie retira el lugar mientras se guarda la atención. */
  Link resolve(UUID institutionId, UUID campaignId, UUID placeId);

  /** Deja constancia de lo declarado que no se pudo vincular. La atención ya debe existir en la base. */
  void recordUnresolved(UUID actorId, UUID institutionId, UUID attentionId, Link link,
      UUID declaredCampaignId, UUID declaredPlaceId);
}
