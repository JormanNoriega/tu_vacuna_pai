package com.pai.api.attentions.service;

import com.pai.api.attentions.dto.RegisterDoseRequest;
import java.util.UUID;

/** Resuelve trazabilidad del lote sin convertir una dosis en una entrada de stock. */
public interface ClinicalLotPolicy {

  /**
   * Identifica el lote de la dosis. Un lote vencido para la fecha de aplicación no rechaza la dosis
   * (la aplicación ya ocurrió): se informa en {@link LotReference#expired()} para generar la
   * incidencia crítica correspondiente (doc 19, §12).
   */
  LotReference resolve(UUID actorId, UUID institutionId, RegisterDoseRequest request);

  /**
   * @param lotId valor histórico de {@code applied_doses.lot_id} (lote real o declaración)
   * @param inventoryLotId lote real conocido al registrar, o {@code null}
   * @param provisionalLotId declaración provisional de origen, o {@code null}
   * @param expired el lote estaba vencido para la fecha de aplicación (hora de Colombia)
   */
  record LotReference(UUID lotId, UUID inventoryLotId, UUID provisionalLotId, boolean expired) {}
}
