package com.pai.api.attentions.service;

import com.pai.api.attentions.dto.RegisterDoseRequest;
import java.util.UUID;

/** Resuelve trazabilidad del lote sin convertir una dosis en una entrada de stock. */
public interface ClinicalLotPolicy {
  UUID resolve(UUID actorId, UUID institutionId, RegisterDoseRequest request);
}
