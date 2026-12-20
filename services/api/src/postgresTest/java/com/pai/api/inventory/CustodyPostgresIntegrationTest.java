package com.pai.api.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pai.api.identity.entity.InstitutionEntity;
import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.identity.service.DataScope;
import com.pai.api.inventory.service.CustodyEventService;
import com.pai.api.inventory.service.CustodyEventWorkflow;
import com.pai.api.inventory.service.CustodyLedgerService;
import com.pai.api.inventory.service.CustodyWorkflowService;
import com.pai.api.inventory.service.DeliveryActService;
import com.pai.api.inventory.service.InventoryReceiptWorkflow;
import com.pai.api.inventory.service.InventoryService;
import com.pai.api.shared.security.PermissionGuard;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Etapa 2 (doc 18) contra PostgreSQL real con las migraciones Flyway: custodia por vacunador y lote.
 * Cubre recepciones y devoluciones simultáneas, reintentos por UUID, fallos parciales, adopción
 * histórica (duplicada y concurrente), y después de cada prueba verifica que cada saldo de custodia
 * cuadre con su libro y que el libro cuadre con entregas, recepciones, novedades y adopciones.
 */
class CustodyPostgresIntegrationTest {
  private static EmbeddedPostgres postgres;
  private static JdbcTemplate db;
  private static TransactionTemplate tx;
  private static String custodyCheck;
  private static String depotCheck;
  private static final LocalDate EXPIRES = LocalDate.now().plusYears(2);

  private UUID institution;
  private UUID admin;
  private UUID vaccinator;
  private UUID vaccine;
  private InventoryService inventory;
  private CustodyEventService events;
  private CustodyLedgerService ledger;
  private InventoryReceiptWorkflow receipts;
  private CustodyEventWorkflow reports;
  private DeliveryActService acts;

  @BeforeAll
  static void start() throws Exception {
    postgres = EmbeddedPostgres.builder()
        .setServerConfig("listen_addresses", "127.0.0.1")
        .setServerConfig("max_connections", "40")
        .start();
    var dataSource = postgres.getPostgresDatabase();
    db = new JdbcTemplate(dataSource);
    db.execute("CREATE ROLE anon NOLOGIN");
    db.execute("CREATE ROLE authenticated NOLOGIN");
    db.execute("CREATE ROLE service_role NOLOGIN");
    db.execute("CREATE SCHEMA auth");
    db.execute("CREATE TABLE auth.users (id uuid PRIMARY KEY, email text, "
        + "raw_app_meta_data jsonb, created_at timestamptz DEFAULT now())");
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    custodyCheck = new ClassPathResource("inventory/custody_ledger_check.sql").getContentAsString(StandardCharsets.UTF_8);
    depotCheck = new ClassPathResource("inventory/ledger_balance_check.sql").getContentAsString(StandardCharsets.UTF_8);
  }

  @AfterAll
  static void stop() throws Exception {
    if (postgres != null) postgres.close();
  }

  @BeforeEach
  void fixture() {
    institution = UUID.randomUUID();
    admin = UUID.randomUUID();
    vaccinator = UUID.randomUUID();
    vaccine = UUID.randomUUID();
    db.update("INSERT INTO app.institutions (id, code, name) VALUES (?, ?, 'Prueba')",
        institution, institution.toString().replace("-", ""));
    for (UUID user : List.of(admin, vaccinator)) {
      db.update("INSERT INTO auth.users(id) VALUES (?)", user);
      db.update("INSERT INTO app.users(id, email, full_name, institution_id) VALUES (?, ?, ?, ?)",
          user, user + "@test.invalid", user.equals(admin) ? "Admin" : "Vacunadora", institution);
    }
    db.update("INSERT INTO app.user_roles(user_id, role_id) SELECT ?, id FROM app.roles WHERE code = 'VACCINATOR'",
        vaccinator);
    db.update("INSERT INTO app.vaccines(id, name, code, category, max_doses, created_by, updated_by) "
        + "VALUES (?, 'Prueba', ?, 'TEST', 1, ?, ?)", vaccine, vaccine.toString(), admin, admin);
    db.update("INSERT INTO app.institution_vaccines(institution_id, vaccine_id, is_enabled) VALUES (?, ?, true)",
        institution, vaccine);
    var guard = mock(PermissionGuard.class);
    var adminProfile = profile("INVENTORY_WRITE", "INVENTORY_READ");
    var vaccinatorProfile = profile("ATTENTION_CREATE");
    when(guard.require(eq(admin), anyString())).thenReturn(adminProfile);
    when(guard.require(eq(vaccinator), anyString())).thenReturn(vaccinatorProfile);
    var scope = new DataScope();
    inventory = new InventoryService(db, guard, scope);
    events = new CustodyEventService(db, guard, scope);
    ledger = new CustodyLedgerService(db, guard, scope, inventory);
    receipts = new InventoryReceiptWorkflow(inventory, new CustodyWorkflowService(db, guard, scope, true), ledger);
    reports = new CustodyEventWorkflow(events, ledger);
    acts = new DeliveryActService(db, guard, scope, inventory);
  }

  private AuthorizedUser profile(String... permissions) {
    var profile = mock(AuthorizedUser.class);
    var institutionProfile = mock(InstitutionEntity.class);
    when(institutionProfile.getId()).thenReturn(institution);
    when(profile.getInstitution()).thenReturn(institutionProfile);
    when(profile.getPermissions()).thenReturn(List.of(permissions));
    return profile;
  }

  @AfterEach
  void ledgersStillAgree() {
    assertThat(db.queryForList(custodyCheck)).as("custodia o fuentes que no cuadran con el libro").isEmpty();
    assertThat(db.queryForList(depotCheck)).as("lotes con saldo distinto al libro del depósito").isEmpty();
  }

  // ------------------------------------------------------------------ apoyo

  private <T> T inTx(Supplier<T> work) {
    return tx.execute(status -> work.get());
  }

  private void run(Runnable work) {
    tx.executeWithoutResult(status -> work.run());
  }

  private UUID lot(int vials) {
    UUID lot = UUID.randomUUID();
    run(() -> inventory.createLotWithEntry(admin, institution, lot, vaccine, "Laboratorio", "L-" + lot,
        EXPIRES, 10, UUID.randomUUID(), vials, Instant.now(), "Ingreso"));
    return lot;
  }

  private UUID dispatch(UUID lot, int vials) {
    UUID assignment = UUID.randomUUID();
    run(() -> inventory.dispatch(admin, institution, UUID.randomUUID(), assignment, lot, vaccinator, vials,
        Instant.now(), "Entrega"));
    return assignment;
  }

  private UUID received(UUID lot, int vials) {
    UUID assignment = dispatch(lot, vials);
    receive(assignment, vials);
    return assignment;
  }

  private void receive(UUID assignment, int vials) {
    run(() -> receipts.receive(vaccinator, institution, assignment, UUID.randomUUID(), vials, ""));
  }

  private void report(UUID id, UUID assignment, int vials, String kind) {
    run(() -> reports.report(vaccinator, institution, id, assignment, vials, kind, "Novedad de prueba"));
  }

  private int held(UUID lot) {
    List<Integer> rows = db.queryForList("SELECT held_vials FROM app.inventory_custodies WHERE institution_id = ? "
        + "AND vaccinator_id = ? AND lot_id = ?", Integer.class, institution, vaccinator, lot);
    return rows.isEmpty() ? 0 : rows.getFirst();
  }

  private int available(UUID lot) {
    return db.queryForObject("SELECT available_vials FROM app.inventory_lots WHERE id = ?", Integer.class, lot);
  }

  private long count(String table, String where, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM app." + table + " WHERE " + where, Long.class, args);
  }

  /**
   * Entrega recibida antes de la etapa 2 (V46 la marca HISTORICAL): se inserta como la dejó el flujo
   * anterior, con su despacho en el libro del depósito y sin movimientos de custodia.
   */
  private UUID historical(UUID lot, int vials) {
    UUID assignment = UUID.randomUUID();
    run(() -> {
      db.update("INSERT INTO app.inventory_assignments (id, institution_id, lot_id, vaccinator_id, vial_count, "
              + "status, dispatched_by, received_vials, received_at, custody_mode) "
              + "VALUES (?, ?, ?, ?, ?, 'RECEIVED', ?, ?, now(), 'HISTORICAL')",
          assignment, institution, lot, vaccinator, vials, admin, vials);
      db.update("INSERT INTO app.inventory_movements (id, institution_id, lot_id, assignment_id, kind, vial_count, "
          + "occurred_at, recorded_by, note) VALUES (?, ?, ?, ?, 'DISPATCH', ?, now(), ?, 'Historia')",
          UUID.randomUUID(), institution, lot, assignment, vials, admin);
      db.update("UPDATE app.inventory_lots SET available_vials = available_vials - ? WHERE id = ?", vials, lot);
      // Como V46 paso 6: identidad de custodia sin saldo para la historia existente.
      db.update("INSERT INTO app.inventory_custodies (id, institution_id, vaccinator_id, lot_id) VALUES (?, ?, ?, ?) "
          + "ON CONFLICT DO NOTHING", UUID.randomUUID(), institution, vaccinator, lot);
    });
    return assignment;
  }

  /** Ejecuta las tareas a la vez (barrera) y devuelve cuántas terminaron sin error. */
  private static List<Throwable> concurrently(List<Callable<?>> tasks) throws Exception {
    var pool = Executors.newFixedThreadPool(tasks.size());
    var ready = new CountDownLatch(tasks.size());
    var go = new CountDownLatch(1);
    var futures = new ArrayList<java.util.concurrent.Future<Throwable>>();
    for (var task : tasks) {
      futures.add(pool.submit(() -> {
        ready.countDown();
        go.await();
        try {
          task.call();
          return null;
        } catch (Throwable failure) {
          return failure;
        }
      }));
    }
    ready.await(10, TimeUnit.SECONDS);
    go.countDown();
    var failures = new ArrayList<Throwable>();
    for (var future : futures) {
      var failure = future.get(30, TimeUnit.SECONDS);
      if (failure != null) failures.add(failure);
    }
    pool.shutdown();
    return failures;
  }

  // ------------------------------------------------------------------ 1. recepciones simultáneas

  @Test
  void simultaneousReceiptsOnTheSameCustodyAddUpWithoutLosingAny() throws Exception {
    for (int round = 0; round < 5; round++) {
      UUID lot = lot(30);
      UUID first = dispatch(lot, 4), second = dispatch(lot, 6), third = dispatch(lot, 5);
      var failures = concurrently(List.of(
          () -> inTx(() -> receipts.receive(vaccinator, institution, first, UUID.randomUUID(), 4, "")),
          () -> inTx(() -> receipts.receive(vaccinator, institution, second, UUID.randomUUID(), 6, "")),
          () -> inTx(() -> receipts.receive(vaccinator, institution, third, UUID.randomUUID(), 3, "Faltan 2"))));
      assertThat(failures).isEmpty();
      assertThat(held(lot)).isEqualTo(13);
      assertThat(count("inventory_custodies", "lot_id = ? AND vaccinator_id = ?", lot, vaccinator)).isEqualTo(1);
      assertThat(count("inventory_custody_movements", "lot_id = ? AND kind = 'RECEIPT_IN'", lot)).isEqualTo(3);
    }
  }

  // ------------------------------------------------------------------ 2. devoluciones simultáneas

  @Test
  void simultaneousReturnsOnOneDeliveryCannotExceedWhatWasReceived() throws Exception {
    UUID lot = lot(10);
    UUID assignment = received(lot, 5);
    var failures = concurrently(List.of(
        () -> { report(UUID.randomUUID(), assignment, 3, "RETURN"); return null; },
        () -> { report(UUID.randomUUID(), assignment, 3, "RETURN"); return null; }));
    assertThat(failures).hasSize(1);
    assertThat(held(lot)).isEqualTo(2);
    assertThat(count("inventory_custody_events", "assignment_id = ?", assignment)).isEqualTo(1);
  }

  /**
   * El límite que decide es el de la custodia: cada devolución es válida en su entrega (residuo 5),
   * pero las dos juntas superan los 2 frascos adoptados del lote.
   */
  @Test
  void simultaneousReturnsOnDifferentDeliveriesCannotExceedTheCustodyBalance() throws Exception {
    UUID lot = lot(20);
    UUID a = historical(lot, 5), b = historical(lot, 5);
    run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), a, 1, "Conteo con la vacunadora: 1 frasco"));
    run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), b, 1, "Conteo con la vacunadora: 1 frasco"));
    assertThat(held(lot)).isEqualTo(2);
    var failures = concurrently(List.of(
        () -> { report(UUID.randomUUID(), a, 2, "RETURN"); return null; },
        () -> { report(UUID.randomUUID(), b, 2, "RETURN"); return null; }));
    assertThat(failures).hasSize(1);
    assertThat(failures.getFirst()).hasMessageContaining("supera los frascos en custodia");
    assertThat(held(lot)).isZero();
    assertThat(count("inventory_custody_events", "lot_id = ?", lot)).isEqualTo(1);
  }

  // ------------------------------------------------------------------ 3. reintentos por UUID

  @Test
  void retriesWithTheSameIdDoNotDuplicateAndReuseWithOtherDataIsRejected() {
    UUID lot = lot(10);
    UUID assignment = dispatch(lot, 5);
    UUID receipt = UUID.randomUUID();
    run(() -> receipts.receive(vaccinator, institution, assignment, receipt, 3, "Faltan dos"));
    run(() -> receipts.receive(vaccinator, institution, assignment, receipt, 3, "Faltan dos"));
    assertThatThrownBy(() -> run(() -> receipts.receive(vaccinator, institution, assignment, receipt, 2, "Faltan dos")))
        .hasMessageContaining("datos diferentes");
    assertThat(held(lot)).isEqualTo(3);

    UUID event = UUID.randomUUID();
    report(event, assignment, 1, "RETURN");
    report(event, assignment, 1, "RETURN");
    assertThatThrownBy(() -> report(event, assignment, 2, "RETURN")).hasMessageContaining("datos diferentes");
    assertThatThrownBy(() -> report(event, assignment, 1, "LOST")).hasMessageContaining("datos diferentes");
    assertThat(held(lot)).isEqualTo(2);
    assertThat(count("inventory_custody_movements", "custody_event_id = ?", event)).isEqualTo(1);

    UUID legacy = dispatch(lot, 2);
    run(() -> receipts.receiveComplete(vaccinator, institution, legacy, 2));
    run(() -> receipts.receiveComplete(vaccinator, institution, legacy, 2));
    assertThat(held(lot)).isEqualTo(4);
  }

  @Test
  void adoptionCorrectionAndDeliveryActRetriesAreStable() {
    UUID lot = lot(20);
    UUID old = historical(lot, 4);
    UUID adoption = UUID.randomUUID();
    run(() -> ledger.adopt(admin, institution, adoption, old, 4, null));
    run(() -> ledger.adopt(admin, institution, adoption, old, 4, null));
    assertThatThrownBy(() -> run(() -> ledger.adopt(admin, institution, adoption, old, 3, "Otro dato")))
        .hasMessageContaining("datos diferentes");

    UUID correction = UUID.randomUUID();
    run(() -> ledger.correctAdoption(admin, institution, correction, adoption, "OUT", 1, "Frasco roto en 2026"));
    run(() -> ledger.correctAdoption(admin, institution, correction, adoption, "OUT", 1, "Frasco roto en 2026"));
    assertThatThrownBy(() -> run(() -> ledger.correctAdoption(admin, institution, correction, adoption, "IN", 1,
        "Frasco roto en 2026"))).hasMessageContaining("datos diferentes");
    assertThat(held(lot)).isEqualTo(3);

    UUID act = UUID.randomUUID(), otherLot = lot(5);
    var lines = List.of(new DeliveryActService.Line(lot, 2), new DeliveryActService.Line(otherLot, 1));
    Instant at = Instant.now();
    var first = inTx(() -> acts.create(admin, institution, act, vaccinator, null, at, "Acta de prueba", lines));
    var again = inTx(() -> acts.create(admin, institution, act, vaccinator, null, at, "Acta de prueba", lines));
    assertThat(again).isEqualTo(first);
    assertThat(first.lines()).hasSize(2);
    assertThatThrownBy(() -> run(() -> acts.create(admin, institution, act, vaccinator, null, at, "Acta de prueba",
        List.of(new DeliveryActService.Line(lot, 3))))).hasMessageContaining("datos diferentes");
    assertThat(available(otherLot)).isEqualTo(4);
  }

  // ------------------------------------------------------------------ 4. fallos parciales

  @Test
  void receiptAndCustodyMovementCommitOrRollBackTogether() {
    UUID lot = lot(10);
    UUID assignment = dispatch(lot, 5);
    UUID event = UUID.randomUUID();
    db.execute("""
        CREATE FUNCTION app.test_fail_custody() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN RAISE EXCEPTION 'fallo simulado del libro de custodia'; END; $$""");
    db.execute("CREATE TRIGGER test_fail_custody BEFORE INSERT ON app.inventory_custody_movements "
        + "FOR EACH ROW EXECUTE FUNCTION app.test_fail_custody()");
    try {
      assertThatThrownBy(() -> receive(assignment, 5)).hasMessageContaining("fallo simulado");
      assertThat(count("inventory_receipts", "assignment_id = ?", assignment)).isZero();
      assertThat(db.queryForObject("SELECT status FROM app.inventory_assignments WHERE id = ?", String.class,
          assignment)).isEqualTo("IN_TRANSIT");
      assertThat(count("inventory_transfer_finalizations", "assignment_id = ?", assignment)).isZero();
    } finally {
      db.execute("DROP TRIGGER test_fail_custody ON app.inventory_custody_movements");
    }
    receive(assignment, 5);
    db.execute("CREATE TRIGGER test_fail_custody BEFORE INSERT ON app.inventory_custody_movements "
        + "FOR EACH ROW EXECUTE FUNCTION app.test_fail_custody()");
    try {
      assertThatThrownBy(() -> report(event, assignment, 2, "RETURN")).hasMessageContaining("fallo simulado");
      assertThat(count("inventory_custody_events", "id = ?", event)).isZero();
    } finally {
      db.execute("DROP TRIGGER test_fail_custody ON app.inventory_custody_movements");
      db.execute("DROP FUNCTION app.test_fail_custody()");
    }
    assertThat(held(lot)).isEqualTo(5);
  }

  @Test
  void deliveryActIsAllOrNothing() {
    UUID plenty = lot(10), scarce = lot(1);
    assertThatThrownBy(() -> run(() -> acts.create(admin, institution, UUID.randomUUID(), vaccinator, null,
        Instant.now(), "Acta", List.of(new DeliveryActService.Line(plenty, 3), new DeliveryActService.Line(scarce, 2)))))
        .hasMessageContaining("frascos");
    assertThat(available(plenty)).isEqualTo(10);
    assertThat(count("inventory_delivery_acts", "institution_id = ?", institution)).isZero();
    assertThat(count("inventory_assignments", "institution_id = ?", institution)).isZero();
  }

  @Test
  void simultaneousDeliveryActsCannotOverdrawALot() throws Exception {
    UUID lot = lot(5);
    var failures = concurrently(List.of(
        () -> inTx(() -> acts.create(admin, institution, UUID.randomUUID(), vaccinator, null, Instant.now(), "A",
            List.of(new DeliveryActService.Line(lot, 3)))),
        () -> inTx(() -> acts.create(admin, institution, UUID.randomUUID(), vaccinator, null, Instant.now(), "B",
            List.of(new DeliveryActService.Line(lot, 3))))));
    assertThat(failures).hasSize(1);
    assertThat(available(lot)).isEqualTo(2);
  }

  // ------------------------------------------------------------------ precisión 1: devolución en tránsito

  @Test
  void declaredReturnLeavesCustodyAtOnceButReachesTheDepotOnlyWhenConfirmed() {
    UUID lot = lot(10);
    UUID assignment = received(lot, 6);
    UUID toStock = UUID.randomUUID(), toQuarantine = UUID.randomUUID();
    report(toStock, assignment, 2, "RETURN");
    report(toQuarantine, assignment, 1, "RETURN");
    assertThat(held(lot)).isEqualTo(3);
    assertThat(available(lot)).isEqualTo(4);
    var custody = ledger.listCustodies(admin, institution).getFirst();
    assertThat(custody.returnsInTransitVials()).isEqualTo(3);

    run(() -> events.confirmReturn(admin, institution, toStock, "AVAILABLE", "Recibida en depósito"));
    run(() -> events.confirmReturn(admin, institution, toQuarantine, "QUARANTINE", "Cadena de frío dudosa"));
    assertThat(held(lot)).isEqualTo(3);
    assertThat(available(lot)).isEqualTo(6);
    assertThat(ledger.listCustodies(admin, institution).getFirst().returnsInTransitVials()).isZero();
  }

  // ------------------------------------------------------------------ 5. adopción histórica

  @Test
  void unadoptedHistoryIsIncompleteNotZeroAndOnlyItsAdoptionCreditsTheCustody() {
    UUID lot = lot(20);
    UUID old = historical(lot, 5);
    report(UUID.randomUUID(), old, 1, "LOST");
    var before = ledger.listCustodies(admin, institution).getFirst();
    assertThat(before.complete()).isFalse();
    assertThat(before.unadoptedAssignments()).isEqualTo(1);
    assertThat(before.heldVials()).isZero();
    assertThat(count("inventory_custody_movements", "assignment_id = ?", old)).isZero();

    var pending = ledger.listPendingHistorical(admin, institution, vaccinator);
    assertThat(pending).singleElement().satisfies(p -> {
      assertThat(p.residueVials()).isEqualTo(4);
      assertThat(p.reviewReasons()).isEmpty();
    });
    assertThatThrownBy(() -> run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 3, null)))
        .hasMessageContaining("Explica");
    assertThatThrownBy(() -> run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 5, null)))
        .hasMessageContaining("entre 0 y 4");
    run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 4, null));
    var after = ledger.listCustodies(admin, institution).getFirst();
    assertThat(after.complete()).isTrue();
    assertThat(after.heldVials()).isEqualTo(4);

    report(UUID.randomUUID(), old, 1, "RETURN");
    assertThat(held(lot)).isEqualTo(3);
    assertThatThrownBy(() -> run(() -> ledger.correctAdoption(admin, institution, UUID.randomUUID(),
        ledger.listAdoptions(admin, institution, after.id()).getFirst().id(), "IN", 1, "Apareció un frasco")))
        .hasMessageContaining("supera el residuo");
  }

  @Test
  void anAssignmentIsAdoptedOnlyOnceEvenUnderConcurrency() throws Exception {
    UUID lot = lot(20);
    UUID old = historical(lot, 5);
    var failures = concurrently(List.of(
        () -> inTx(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 5, null)),
        () -> inTx(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 5, null)),
        () -> inTx(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 5, null))));
    assertThat(failures).hasSize(2).allSatisfy(f -> assertThat(f).hasMessageContaining("ya fue adoptada"));
    assertThat(count("inventory_custody_adoptions", "assignment_id = ?", old)).isEqualTo(1);
    assertThat(held(lot)).isEqualTo(5);
    assertThatThrownBy(() -> run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 5, null)))
        .hasMessageContaining("ya fue adoptada");

    UUID current = received(lot, 2);
    assertThatThrownBy(() -> run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), current, 2, null)))
        .hasMessageContaining("no es histórica");
  }

  @Test
  void adoptionsAndLedgerCannotBeEditedOrDeleted() {
    UUID lot = lot(20);
    UUID old = historical(lot, 3);
    run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 3, null));
    assertThatThrownBy(() -> db.update("UPDATE app.inventory_custody_adoptions SET adopted_vials = 1 WHERE assignment_id = ?", old))
        .hasMessageContaining("inmutable");
    assertThatThrownBy(() -> db.update("DELETE FROM app.inventory_custody_movements WHERE assignment_id = ?", old))
        .hasMessageContaining("inmutable");
    assertThatThrownBy(() -> db.update("UPDATE app.inventory_assignments SET custody_mode = 'LEDGER' WHERE id = ?", old))
        .hasMessageContaining("no se modifica");
    assertThatThrownBy(() -> db.update("UPDATE app.inventory_custodies SET held_vials = -1 WHERE lot_id = ?", lot))
        .hasMessageContaining("held_vials");
  }

  @Test
  void historyWithInconsistentRecordsIsNotAdoptable() {
    UUID lot = lot(20);
    UUID old = historical(lot, 5);
    // Recepción registrada que no cuadra con lo recibido en la entrega.
    run(() -> db.update("INSERT INTO app.inventory_receipts (id, institution_id, assignment_id, lot_id, received_by, "
        + "vials, difference_note) VALUES (?, ?, ?, ?, ?, 2, '')", UUID.randomUUID(), institution, old, lot, vaccinator));
    var pending = ledger.listPendingHistorical(admin, institution, vaccinator).getFirst();
    assertThat(pending.residueVials()).isNull();
    assertThat(pending.reviewReasons()).isNotEmpty();
    assertThatThrownBy(() -> run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 1, "x")))
        .hasMessageContaining("requiere revisión");
  }

  @Test
  void complementaryReceiptAfterAdoptionCreditsTheCustody() {
    UUID lot = lot(20);
    UUID old = UUID.randomUUID();
    run(() -> {
      db.update("INSERT INTO app.inventory_assignments (id, institution_id, lot_id, vaccinator_id, vial_count, "
          + "status, dispatched_by, received_vials, custody_mode) VALUES (?, ?, ?, ?, 5, 'PARTIALLY_RECEIVED', ?, 3, "
          + "'HISTORICAL')", old, institution, lot, vaccinator, admin);
      db.update("INSERT INTO app.inventory_receipts (id, institution_id, assignment_id, lot_id, received_by, vials, "
          + "difference_note) VALUES (?, ?, ?, ?, ?, 3, 'Faltan dos')", UUID.randomUUID(), institution, old, lot, vaccinator);
      db.update("INSERT INTO app.inventory_movements (id, institution_id, lot_id, assignment_id, kind, vial_count, "
          + "occurred_at, recorded_by, note) VALUES (?, ?, ?, ?, 'DISPATCH', 5, now(), ?, 'Historia')",
          UUID.randomUUID(), institution, lot, old, admin);
      db.update("UPDATE app.inventory_lots SET available_vials = available_vials - 5 WHERE id = ?", lot);
    });
    run(() -> ledger.adopt(admin, institution, UUID.randomUUID(), old, 3, null));
    receive(old, 2);
    assertThat(held(lot)).isEqualTo(5);
  }

  // ------------------------------------------------------------------ vistas

  @Test
  void vaccinatorSeesOnlyTheirOwnCustody() {
    UUID lot = lot(10);
    received(lot, 3);
    var mine = ledger.listMine(vaccinator, institution);
    assertThat(mine).singleElement().satisfies(c -> {
      assertThat(c.heldVials()).isEqualTo(3);
      assertThat(c.complete()).isTrue();
    });
    var kardex = ledger.myKardex(vaccinator, institution, mine.getFirst().id());
    assertThat(kardex).extracting(CustodyLedgerService.Movement::balanceAfter).containsExactly(3);
    assertThatThrownBy(() -> ledger.myKardex(vaccinator, institution, UUID.randomUUID()))
        .hasMessageContaining("no encontrada");
  }

  @Test
  void superAdminRoleHasNoInventoryOrAttentionPermissions() {
    assertThat(db.queryForList("""
        SELECT p.code FROM app.role_permissions rp
        JOIN app.roles r ON r.id = rp.role_id JOIN app.permissions p ON p.id = rp.permission_id
        WHERE r.code = 'SUPER_ADMIN' AND (p.code LIKE 'INVENTORY_%' OR p.code = 'ATTENTION_CREATE')
        """, String.class)).isEmpty();
  }

  @Test
  void depotShowsCustodyFromTheLedgerAndFlagsUnadoptedHistory() {
    UUID lot = lot(20);
    UUID current = received(lot, 4);
    historical(lot, 3);
    report(UUID.randomUUID(), current, 1, "RETURN");
    var depot = new com.pai.api.inventory.service.DepotService(db, guardFor(admin), new DataScope(), inventory,
        mock(com.pai.api.catalog.service.VaccineStorageConditionService.class), List.of(90, 60, 30));
    var view = depot.listDepotLots(admin, institution).stream().filter(l -> l.id().equals(lot)).findFirst().orElseThrow();
    assertThat(view.inCustodyVials()).isEqualTo(3);
    assertThat(view.returnsInTransitVials()).isEqualTo(1);
    assertThat(view.unadoptedAssignments()).isEqualTo(1);
    assertThat(view.availableVials()).isEqualTo(13);
  }

  private PermissionGuard guardFor(UUID user) {
    var userProfile = profile("INVENTORY_READ", "INVENTORY_WRITE");
    var guard = mock(PermissionGuard.class);
    when(guard.require(eq(user), anyString())).thenReturn(userProfile);
    return guard;
  }
}
