package com.pai.api.attentions.state;

import com.pai.api.attentions.exception.InvalidClinicalStateException;

/** Estados finales y compatibilidad con registros/comandos de versiones anteriores. */
public enum AttentionState {
  DRAFT,
  IN_PROGRESS,
  COMPLETED,
  CANCELLED;

  public String code() { return name(); }

  /** Solo el protocolo antiguo expone atenciones editables. */
  public boolean isEditable() { return this == DRAFT || this == IN_PROGRESS; }

  public AttentionState complete() {
    if (!isEditable()) throw new InvalidClinicalStateException(
        "La atencion no se puede modificar en su estado actual.");
    return COMPLETED;
  }

  public AttentionState cancel() {
    if (this == CANCELLED) throw new InvalidClinicalStateException("La atencion ya esta anulada.");
    return CANCELLED;
  }

  public boolean acceptsDoses() {
    return isEditable();
  }
}
