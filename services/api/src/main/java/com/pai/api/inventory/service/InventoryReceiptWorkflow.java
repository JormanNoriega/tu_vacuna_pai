package com.pai.api.inventory.service;

import com.pai.api.inventory.domain.VialTransfer;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * La recepción, su acreditación en la custodia (doc 18) y la finalización administrativa automática
 * se confirman o se revierten juntas.
 */
@Service
public class InventoryReceiptWorkflow {
  private final InventoryService inventory;
  private final CustodyWorkflowService custody;
  private final CustodyLedgerService ledger;

  public InventoryReceiptWorkflow(InventoryService inventory, CustodyWorkflowService custody,
      CustodyLedgerService ledger) {
    this.inventory=inventory; this.custody=custody; this.ledger=ledger;
  }

  @Transactional
  public InventoryService.ReceiptResult receive(UUID actor, UUID institution, UUID assignment,
      UUID operation, int vials, String note) {
    var result=inventory.receivePartial(actor,institution,assignment,operation,vials,note);
    ledger.postReceipt(actor,institution,assignment,operation);
    custody.afterReceipt(actor,institution,assignment);
    return result;
  }

  /** Recepción completa del endpoint anterior. */
  @Transactional
  public VialTransfer.Assignment receiveComplete(UUID actor, UUID institution, UUID assignment, int vials) {
    var result=inventory.receive(actor,institution,assignment,vials);
    ledger.postLegacyReceipt(actor,institution,assignment);
    return result;
  }
}
