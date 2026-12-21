package com.pai.api.attentions.service;

import java.time.Instant;
import java.util.UUID;

/**
 * Efecto logístico de una dosis registrada (doc 19): consumo, incidencia o multidosis pendiente.
 * Se ejecuta en la misma transacción que la dosis; nunca rechaza una aplicación por logística.
 */
public interface DoseLogisticsPolicy {

  /**
   * @param vaccinatorId custodio: el profesional de la atención
   * @param declaredNote motivo declarado por el vacunador al usar un lote fuera de su custodia
   */
  record RegisteredDose(UUID doseId, UUID institutionId, UUID vaccinatorId, UUID vaccineId,
      Instant appliedAt, ClinicalLotPolicy.LotReference lot, String declaredNote) {}

  void settle(UUID actorId, RegisteredDose dose);
}
