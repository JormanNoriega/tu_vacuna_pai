package com.pai.api.inventory.service;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** La novedad declarada y su descuento de la custodia (doc 18) se confirman o se revierten juntos. */
@Service
public class CustodyEventWorkflow {
  private final CustodyEventService events;
  private final CustodyLedgerService ledger;

  public CustodyEventWorkflow(CustodyEventService events, CustodyLedgerService ledger) {
    this.events = events;
    this.ledger = ledger;
  }

  @Transactional
  public void report(UUID actor, UUID institution, UUID id, UUID assignmentId, int vials, String kind, String note) {
    events.report(actor, institution, id, assignmentId, vials, kind, note);
    ledger.postEvent(actor, institution, id);
  }
}
