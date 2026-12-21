package com.pai.api.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pai.api.attentions.service.ClinicalLotPolicy.LotReference;
import com.pai.api.attentions.service.DoseLogisticsPolicy.RegisteredDose;
import com.pai.api.catalog.service.VaccineStorageConditionService;
import com.pai.api.identity.entity.InstitutionEntity;
import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.identity.service.DataScope;
import com.pai.api.inventory.service.CustodyEventService;
import com.pai.api.inventory.service.CustodyEventWorkflow;
import com.pai.api.inventory.service.CustodyLedgerService;
import com.pai.api.inventory.service.CustodyWorkflowService;
import com.pai.api.inventory.service.DepotService;
import com.pai.api.inventory.service.DoseConsumptionService;
import com.pai.api.inventory.service.InventoryReceiptWorkflow;
import com.pai.api.inventory.service.InventoryService;
import com.pai.api.inventory.service.LiquidationService;
import com.pai.api.inventory.service.LiquidationService.Adjustment;
import com.pai.api.inventory.service.LiquidationService.CountedLine;
import com.pai.api.inventory.service.LiquidationService.View;
import com.pai.api.shared.security.PermissionGuard;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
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
 * Etapa 4 (doc 20) contra PostgreSQL real con las migraciones Flyway: liquidación de la custodia.
 *
 * <p>Cubre la ecuación por lote, períodos encadenados, dosis tardías (antes, después y a la vez que el
 * cierre), conteos y cierres simultáneos, reintentos, fallo a mitad del cierre, multidosis y cuarentena en
 * campo. Después de cada prueba verifica los libros, el consumo y las liquidaciones.
 */
class LiquidationPostgresIntegrationTest {
  private static EmbeddedPostgres postgres;
  private static JdbcTemplate db;
  private static TransactionTemplate tx;
  private static String custodyCheck;
  private static String depotCheck;
  private static String consumptionCheck;
  private static String liquidationCheck;
  private static final LocalDate EXPIRES = LocalDate.now().plusYears(2);

  private UUID institution;
  private UUID admin;
  private UUID vaccinator;
  private UUID vaccine;
  private UUID patient;
  private InventoryService inventory;
  private CustodyLedgerService ledger;
  private InventoryReceiptWorkflow receipts;
  private CustodyEventWorkflow reports;
  private DoseConsumptionService consumption;
  private LiquidationService liquidations;
  private PermissionGuard guard;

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
    var locations = new ArrayList<>(List.of("classpath:db/migration"));
    // Solo para desarrollar una migración fuera de db/migration (no se aplica sola con devtools).
    String extra = System.getProperty("pai.extraMigrations");
    if (extra != null && !extra.isBlank()) locations.add(extra);
    Flyway.configure().dataSource(dataSource).locations(locations.toArray(String[]::new)).load().migrate();
    tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    custodyCheck = resource("inventory/custody_ledger_check.sql");
    depotCheck = resource("inventory/ledger_balance_check.sql");
    consumptionCheck = resource("inventory/consumption_check.sql");
    liquidationCheck = resource("inventory/liquidation_check.sql");
  }

  private static String resource(String path) throws Exception {
    return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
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
    patient = UUID.randomUUID();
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
    db.update("INSERT INTO app.patients (id, institution_id, document_type, document_number, first_name, last_name, "
        + "birth_date, sex) VALUES (?, ?, 'CC', ?, 'Test', 'Test', '2000-01-01', 'MALE')",
        patient, institution, patient.toString().substring(0, 12));
    guard = mock(PermissionGuard.class);
    var adminProfile = profile("INVENTORY_WRITE", "INVENTORY_READ");
    var vaccinatorProfile = profile("ATTENTION_CREATE");
    when(guard.require(eq(admin), anyString())).thenReturn(adminProfile);
    when(guard.require(eq(vaccinator), anyString())).thenReturn(vaccinatorProfile);
    var scope = new DataScope();
    inventory = new InventoryService(db, guard, scope);
    ledger = new CustodyLedgerService(db, guard, scope, inventory);
    receipts = new InventoryReceiptWorkflow(inventory, new CustodyWorkflowService(db, guard, scope, true), ledger);
    reports = new CustodyEventWorkflow(new CustodyEventService(db, guard, scope), ledger);
    consumption = new DoseConsumptionService(db, guard, scope);
    liquidations = new LiquidationService(db, guard, scope);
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
    assertThat(db.queryForList(consumptionCheck)).as("consumo incoherente con dosis, frascos o libro").isEmpty();
    assertThat(db.queryForList(liquidationCheck)).as("liquidaciones que no cuadran").isEmpty();
  }

  // ------------------------------------------------------------------ apoyo

  private <T> T inTx(Supplier<T> work) {
    return tx.execute(status -> work.get());
  }

  private void run(Runnable work) {
    tx.executeWithoutResult(status -> work.run());
  }

  private void activate() {
    run(() -> consumption.activate(admin, institution, null));
  }

  private UUID lot(int vials, int dosesPerVial) {
    UUID lot = UUID.randomUUID();
    run(() -> inventory.createLotWithEntry(admin, institution, lot, vaccine, "Laboratorio", "L-" + lot,
        EXPIRES, dosesPerVial, UUID.randomUUID(), vials, Instant.now(), "Ingreso"));
    return lot;
  }

  /** Lote monodosis en custodia de la vacunadora con {@code vials} frascos recibidos. */
  private UUID inCustody(int vials) {
    UUID lot = lot(vials + 5, 1);
    receive(lot, vials);
    return lot;
  }

  private UUID receive(UUID lot, int vials) {
    UUID assignment = UUID.randomUUID();
    run(() -> inventory.dispatch(admin, institution, UUID.randomUUID(), assignment, lot, vaccinator, vials,
        Instant.now(), "Entrega"));
    run(() -> receipts.receive(vaccinator, institution, assignment, UUID.randomUUID(), vials, ""));
    return assignment;
  }

  private int held(UUID lot) {
    List<Integer> rows = db.queryForList("SELECT held_vials FROM app.inventory_custodies WHERE institution_id = ? "
        + "AND vaccinator_id = ? AND lot_id = ?", Integer.class, institution, vaccinator, lot);
    return rows.isEmpty() ? 0 : rows.getFirst();
  }

  private long count(String table, String where, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM app." + table + " WHERE " + where, Long.class, args);
  }

  private String outcome(UUID dose) {
    List<String> rows = db.queryForList("SELECT outcome || COALESCE(':' || reason, '') FROM "
        + "app.inventory_dose_resolutions WHERE dose_id = ?", String.class, dose);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  /**
   * Registra la dosis y su resolución en una transacción, como {@code AttentionService.registerDose}:
   * inserta la atención y la dosis y llama a {@code settle} antes del commit.
   */
  private UUID dose(UUID doseId, LotReference lot, Instant appliedAt, String note) {
    return inTx(() -> {
      insertDose(doseId, lot, appliedAt);
      consumption.settle(vaccinator, new RegisteredDose(doseId, institution, vaccinator, vaccine, appliedAt, lot, note));
      return doseId;
    });
  }

  private UUID dose(UUID lot) {
    return dose(UUID.randomUUID(), real(lot), Instant.now(), null);
  }

  private static LotReference real(UUID lot) {
    return new LotReference(lot, lot, null, false);
  }

  private void insertDose(UUID doseId, LotReference lot, Instant appliedAt) {
    UUID attention = UUID.randomUUID();
    db.update("INSERT INTO app.attentions (id, patient_id, professional_id, institution_id, attention_date) "
        + "VALUES (?, ?, ?, ?, now())", attention, patient, vaccinator, institution);
    db.update("INSERT INTO app.applied_doses (id, attention_id, vaccine_id, lot_id, lot_number, application_date, "
            + "vaccine_name_snapshot, vaccine_code_snapshot, dose_label_snapshot, catalog_version, inventory_lot_id, "
            + "provisional_lot_id) VALUES (?, ?, ?, ?, 'L', ?, 'Prueba', 'TEST', 'Única', 1, ?, ?)",
        doseId, attention, vaccine, lot.lotId(), Timestamp.from(appliedAt), lot.inventoryLotId(),
        lot.provisionalLotId());
  }

  private void cancel(UUID dose) {
    db.update("UPDATE app.applied_doses SET status = 'CANCELLED', cancelled_reason = 'Error de registro', "
        + "cancelled_by = ?, cancelled_at = now() WHERE id = ?", vaccinator, dose);
  }

  private DoseConsumptionService.Reconciliation act(UUID id, UUID dose, String action, String note) {
    return inTx(() -> consumption.act(admin, institution, id, dose, action, note));
  }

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
      var failure = future.get(60, TimeUnit.SECONDS);
      if (failure != null) failures.add(failure);
    }
    pool.shutdown();
    return failures;
  }

  // ------------------------------------------------------------------ apoyo de liquidación

  private UUID custody(UUID lot) {
    return db.queryForObject("SELECT id FROM app.inventory_custodies WHERE institution_id = ? AND vaccinator_id = ? "
        + "AND lot_id = ?", UUID.class, institution, vaccinator, lot);
  }

  private static CountedLine closed(UUID custody, int vials) {
    return new CountedLine(custody, vials, 0, 0, 0, 0);
  }

  private View countAs(UUID id, CountedLine... lines) {
    return inTx(() -> liquidations.countMine(vaccinator, institution, id, null, null, List.of(lines)));
  }

  private View count(UUID lot, int vials) {
    return countAs(UUID.randomUUID(), closed(custody(lot), vials));
  }

  private View close(UUID id, Adjustment... adjustments) {
    return inTx(() -> liquidations.close(admin, institution, id, null, List.of(adjustments)));
  }

  private View view(UUID id) {
    return inTx(() -> liquidations.get(admin, institution, id));
  }

  private Adjustment missing(UUID lot, int vials) {
    return new Adjustment(custody(lot), "UNEXPLAINED", -vials, "No aparecen");
  }

  private UUID doseAt(UUID lot, Instant appliedAt) {
    return dose(UUID.randomUUID(), real(lot), appliedAt, null);
  }

  // ------------------------------------------------------------------ ecuación y períodos

  @Test
  void theEquationBalancesAndTheClosingIsTheNextOpening() {
    activate();
    UUID lot = lot(40, 1);
    UUID assignment = receive(lot, 20);
    for (int i = 0; i < 12; i++) dose(lot);
    run(() -> reports.report(vaccinator, institution, UUID.randomUUID(), assignment, 3, "RETURN", "Sobran"));

    var counted = count(lot, 4);
    var line = counted.lines().getFirst();
    assertThat(counted.status()).isEqualTo("COUNTED");
    assertThat(List.of(line.opening(), line.received(), line.returned(), line.consumed(), line.expected(), line.counted()))
        .containsExactly(0, 20, 3, 12, 5, 4);
    assertThat(line.difference()).isEqualTo(-1);
    assertThat(line.returnsInTransit()).isEqualTo(3);
    assertThat(counted.doses().getFirst().consumed()).isEqualTo(12);
    assertThat(held(lot)).isEqualTo(5); // contar no mueve existencias

    var closed = close(counted.id(), new Adjustment(custody(lot), "BROKEN", -1, "Se cayó un frasco"));
    assertThat(closed.status()).isEqualTo("CLOSED");
    assertThat(closed.lines().getFirst().expected()).isEqualTo(5);
    assertThat(closed.lines().getFirst().difference()).isEqualTo(-1);
    assertThat(held(lot)).isEqualTo(4);

    dose(lot);
    var next = count(lot, 3);
    assertThat(next.previousCutAt()).isEqualTo(closed.cutAt());
    assertThat(next.lines().getFirst().opening()).isEqualTo(4);
    assertThat(next.lines().getFirst().consumed()).isEqualTo(1);
    assertThat(next.lines().getFirst().difference()).isZero();
    assertThat(next.doses().getFirst().consumed()).isEqualTo(1);
    close(next.id());
    var kardex = inTx(() -> ledger.myKardex(vaccinator, institution, custody(lot)));
    assertThat(kardex.getLast().balanceAfter()).isEqualTo(3);
    assertThat(kardex).filteredOn(m -> m.kind().equals("CUSTODY_ADJUSTMENT_OUT")).singleElement()
        .satisfies(m -> assertThat(m.liquidationNumber()).isEqualTo(closed.number()));
  }

  @Test
  void movementsAfterTheCutBelongToTheNextPeriodAndNeverForceARecount() {
    activate();
    UUID lot = lot(40, 1);
    receive(lot, 5);
    var counted = count(lot, 4);
    UUID assignment = receive(lot, 6);
    dose(lot);
    dose(lot);
    run(() -> reports.report(vaccinator, institution, UUID.randomUUID(), assignment, 1, "RETURN", "Sobra"));
    assertThat(view(counted.id()).lines().getFirst().expected()).isEqualTo(5);
    close(counted.id(), missing(lot, 1));
    // 5 − 1 de ajuste + 6 − 2 − 1: se aplica la diferencia, no el valor contado.
    assertThat(held(lot)).isEqualTo(7);
    var next = count(lot, 7);
    var line = next.lines().getFirst();
    assertThat(List.of(line.opening(), line.received(), line.consumed(), line.returned(), line.difference()))
        .containsExactly(4, 6, 2, 1, 0);
    close(next.id());
  }

  @Test
  void aSurplusRaisesTheLedgerAndLotsAreAdjustedIndependently() {
    activate();
    UUID a = inCustody(3), b = inCustody(4), c = inCustody(2);
    var counted = countAs(UUID.randomUUID(), closed(custody(a), 5), closed(custody(b), 1), closed(custody(c), 2));
    assertThatThrownBy(() -> close(counted.id(), new Adjustment(custody(a), "BROKEN", 2, "Sobran")))
        .hasMessageContaining("faltantes");
    close(counted.id(), new Adjustment(custody(a), "REGISTRATION_ERROR", 2, "Recepción mal digitada"),
        new Adjustment(custody(b), "BROKEN", -1, "Roto"), new Adjustment(custody(b), "COLD_CHAIN", -1, "Sin frío"),
        new Adjustment(custody(b), "UNEXPLAINED", -1, "No aparece"));
    assertThat(List.of(held(a), held(b), held(c))).containsExactly(5, 1, 2);
  }

  // ------------------------------------------------------------------ dosis tardías

  @Test
  void aDoseFromBeforeTheCutThatArrivesWhileOpenExplainsTheDifference() {
    activate();
    UUID lot = inCustody(5);
    Instant before = Instant.now();
    var counted = count(lot, 4);
    assertThat(counted.lines().getFirst().difference()).isEqualTo(-1);
    assertThat(outcome(doseAt(lot, before))).isEqualTo("CONSUMED");
    UUID later = dose(lot);
    var line = view(counted.id()).lines().getFirst();
    assertThat(line.difference()).isZero();
    assertThat(line.lateMovements()).isEqualTo(1);
    // El ajuste preparado con la vista anterior ya no aplica: no se descuenta dos veces.
    assertThatThrownBy(() -> close(counted.id(), missing(lot, 1))).hasMessageContaining("no tiene diferencia");
    var closed = close(counted.id());
    assertThat(closed.doses().getFirst().consumed()).isEqualTo(1);
    assertThat(outcome(later)).isEqualTo("CONSUMED");
    assertThat(held(lot)).isEqualTo(3);
  }

  @Test
  void aDoseFromBeforeTheCutThatArrivesAfterClosingNeverDiscountsAgain() {
    activate();
    UUID lot = inCustody(5);
    Instant before = Instant.now();
    var closed = close(count(lot, 3).id(), missing(lot, 2));
    UUID late = doseAt(lot, before), alsoLate = doseAt(lot, before);
    assertThat(outcome(late)).isEqualTo("INCIDENT:AFTER_LIQUIDATION");
    assertThat(held(lot)).isEqualTo(3);
    var inbox = inTx(() -> consumption.reconciliation(admin, institution, "pending", null));
    assertThat(inbox).hasSize(2).allMatch(r -> r.liquidationNumber() == closed.number());
    assertThat(view(closed.id()).lines().getFirst().lateDoses()).isEqualTo(2);

    act(UUID.randomUUID(), late, "DOCUMENT", "Ya incluida en el ajuste");
    assertThat(held(lot)).isEqualTo(3);
    var next = count(lot, 2);
    assertThatThrownBy(() -> close(next.id(), missing(lot, 1))).hasMessageContaining("por conciliar");
    act(UUID.randomUUID(), alsoLate, "CONSUME_NOW", "No estaba en el ajuste");
    var line = view(next.id()).lines().getFirst();
    assertThat(line.difference()).isZero();
    assertThat(line.priorCorrections()).isEqualTo(1);
    var second = close(next.id());
    assertThat(second.doses().getFirst().documented()).isEqualTo(1);
    assertThat(second.doses().getFirst().consumed()).isEqualTo(1);
    // El acta cerrada no cambia.
    assertThat(view(closed.id()).lines().getFirst().difference()).isEqualTo(-2);
  }

  @Test
  void aLotReceivedAfterTheCutStillConsumesDosesFromBeforeIt() {
    activate();
    UUID counted = inCustody(1);
    Instant before = Instant.now();
    close(count(counted, 1).id());
    UUID lot = inCustody(2);
    assertThat(outcome(doseAt(lot, before))).isEqualTo("CONSUMED");
    assertThat(held(lot)).isEqualTo(1);
  }

  @Test
  void reversingAfterClosingIsACorrectionOfTheCurrentPeriod() {
    activate();
    UUID lot = inCustody(3);
    UUID dose = dose(lot);
    var closed = close(count(lot, 2).id());
    cancel(dose);
    var next = count(lot, 3);
    assertThatThrownBy(() -> close(next.id())).hasMessageContaining("por conciliar");
    act(UUID.randomUUID(), dose, "REVERSE", "El frasco sigue cerrado");
    var line = view(next.id()).lines().getFirst();
    assertThat(List.of(line.opening(), line.reversed(), line.priorCorrections(), line.difference()))
        .containsExactly(2, 1, 1, 0);
    close(next.id());
    assertThat(view(closed.id()).lines().getFirst().consumed()).isEqualTo(1);
    assertThat(view(closed.id()).doses().getFirst().consumed()).isEqualTo(1);
    assertThat(held(lot)).isEqualTo(3);
  }

  @Test
  void aPhoneClockAheadDoesNotMoveADoseOutOfItsPeriod() {
    activate();
    UUID lot = inCustody(3);
    doseAt(lot, Instant.now().plus(Duration.ofMinutes(4)));
    var closed = close(count(lot, 2).id());
    assertThat(closed.lines().getFirst().consumed()).isEqualTo(1);
    assertThat(closed.doses().getFirst().consumed()).isEqualTo(1);
    close(count(lot, 2).id());
  }

  // ------------------------------------------------------------------ requisitos

  @Test
  void countingRequiresActiveConsumptionAndCompleteCustody() {
    UUID lot = inCustody(2);
    assertThatThrownBy(() -> count(lot, 2)).hasMessageContaining("no está activo");
    assertThat(inTx(() -> liquidations.mySheet(vaccinator, institution)).blockers()).hasSize(1);
    activate();
    db.update("INSERT INTO app.inventory_assignments (id, institution_id, lot_id, vaccinator_id, vial_count, status, "
        + "dispatched_by, received_vials, received_at, custody_mode) VALUES (?, ?, ?, ?, 2, 'RECEIVED', ?, 2, now(), "
        + "'HISTORICAL')", UUID.randomUUID(), institution, lot, vaccinator, admin);
    assertThatThrownBy(() -> count(lot, 2)).hasMessageContaining("sin adoptar");
    assertThat(inTx(() -> liquidations.vaccinators(admin, institution))).singleElement()
        .satisfies(v -> assertThat(v.unadoptedAssignments()).isEqualTo(1));
  }

  @Test
  void theCountMustCoverExactlyTheWholeCustody() {
    activate();
    UUID a = inCustody(2), b = inCustody(3);
    assertThatThrownBy(() -> count(a, 2)).hasMessageContaining("Falta contar");
    assertThatThrownBy(() -> countAs(UUID.randomUUID(), closed(custody(a), 2), closed(custody(b), 3),
        closed(UUID.randomUUID(), 1))).hasMessageContaining("no está en la custodia");
    assertThatThrownBy(() -> countAs(UUID.randomUUID(), closed(custody(a), 2), closed(custody(a), 2)))
        .hasMessageContaining("repetido");
    assertThatThrownBy(() -> countAs(UUID.randomUUID(), new CountedLine(custody(a), 1, 1, 0, 0, 0),
        closed(custody(b), 3))).hasMessageContaining("monodosis");
    assertThat(count("inventory_liquidations", "institution_id = ?", institution)).isZero();
  }

  @Test
  void aLotEmptiedInThePeriodIsCountedOnceAndThenLeavesTheSheet() {
    activate();
    UUID emptied = inCustody(1), kept = inCustody(2);
    dose(emptied);
    assertThat(inTx(() -> liquidations.mySheet(vaccinator, institution)).lines()).hasSize(2);
    close(countAs(UUID.randomUUID(), closed(custody(emptied), 0), closed(custody(kept), 2)).id());
    assertThat(inTx(() -> liquidations.mySheet(vaccinator, institution)).lines()).singleElement()
        .satisfies(l -> assertThat(l.custodyId()).isEqualTo(custody(kept)));
  }

  @Test
  void differencesMustBeFullyExplainedAndIncidentsDecided() {
    activate();
    UUID lot = inCustody(5);
    UUID incident = dose(lot(3, 1));
    var counted = count(lot, 3);
    assertThat(counted.pendingIncidents()).isEqualTo(1);
    assertThatThrownBy(() -> close(counted.id(), missing(lot, 2))).hasMessageContaining("por conciliar");
    act(UUID.randomUUID(), incident, "DOCUMENT", "Frasco prestado");
    assertThatThrownBy(() -> close(counted.id())).hasMessageContaining("es -2 y las explicaciones suman 0");
    assertThatThrownBy(() -> close(counted.id(), missing(lot, 1))).hasMessageContaining("suman -1");
    assertThatThrownBy(() -> close(counted.id(), missing(lot, 2), new Adjustment(UUID.randomUUID(), "LOST", -1, "Otro")))
        .hasMessageContaining("no corresponde");
    assertThat(held(lot)).isEqualTo(5);
    var closed = close(counted.id(), missing(lot, 2));
    assertThat(closed.doses()).anyMatch(d -> d.documented() == 1);
  }

  @Test
  void anAdjustmentThatWouldGoNegativeAsksForARecount() {
    activate();
    UUID lot = inCustody(3);
    var counted = count(lot, 1);
    dose(lot);
    dose(lot);
    assertThatThrownBy(() -> close(counted.id(), missing(lot, 2))).hasMessageContaining("cuenta de nuevo");
    assertThat(held(lot)).isEqualTo(1);
    inTx(() -> liquidations.cancel(admin, institution, counted.id(), "Conteo equivocado"));
    assertThat(view(counted.id()).lines().getFirst().expected()).isEqualTo(3);
    close(count(lot, 1).id());
    assertThat(view(counted.id()).lines().getFirst().expected()).isEqualTo(3);
  }

  // ------------------------------------------------------------------ multidosis, motivos y jornada

  @Test
  void multidoseLotsAreEvidenceWithoutDifferenceNorAdjustment() {
    activate();
    UUID lot = lot(10, 10);
    receive(lot, 4);
    dose(lot);
    var counted = countAs(UUID.randomUUID(), new CountedLine(custody(lot), 2, 1, 1, 0, 3));
    var line = counted.lines().getFirst();
    assertThat(line.multidose()).isTrue();
    assertThat(line.difference()).isNull();
    assertThat(counted.pendingIncidents()).isZero();
    assertThatThrownBy(() -> close(counted.id(), missing(lot, 2))).hasMessageContaining("multidosis");
    var closed = close(counted.id());
    assertThat(closed.doses().getFirst().multidosePending()).isEqualTo(1);
    assertThat(held(lot)).isEqualTo(4);
    assertThat(countAs(UUID.randomUUID(), new CountedLine(custody(lot), 2, 0, 2, 0, 3)).lines().getFirst().opening())
        .isEqualTo(4);
  }

  @Test
  void anUnexplainedDifferenceIsFollowedUntilExplainedWithoutChangingTheAct() {
    activate();
    UUID lot = inCustody(4);
    var closed = close(count(lot, 3).id(), missing(lot, 1));
    var pending = inTx(() -> liquidations.unexplained(admin, institution));
    assertThat(pending).hasSize(1);
    UUID adjustment = pending.getFirst().adjustmentId(), id = UUID.randomUUID();
    for (int i = 0; i < 2; i++)
      inTx(() -> liquidations.explain(admin, institution, id, adjustment, "BROKEN", "Apareció el acta de rotura"));
    assertThatThrownBy(() -> inTx(() -> liquidations.explain(admin, institution, UUID.randomUUID(), adjustment, "LOST",
        "Otra"))).hasMessageContaining("ya fue explicada");
    assertThat(inTx(() -> liquidations.unexplained(admin, institution))).isEmpty();
    var stored = view(closed.id()).lines().getFirst().adjustments().getFirst();
    assertThat(stored.reason()).isEqualTo("UNEXPLAINED");
    assertThat(stored.explanationReason()).isEqualTo("BROKEN");
    assertThat(held(lot)).isEqualTo(3);
  }

  @Test
  void theCampaignIsALabelForItsParticipantsOnly() {
    activate();
    UUID lot = inCustody(1), campaign = UUID.randomUUID();
    db.update("INSERT INTO app.inventory_campaigns (id, institution_id, name, location, starts_on, ends_on, status, "
        + "created_by) VALUES (?, ?, 'Jornada', 'Vereda', now(), now(), 'ACTIVE', ?)", campaign, institution, admin);
    assertThatThrownBy(() -> inTx(() -> liquidations.countMine(vaccinator, institution, UUID.randomUUID(), campaign, null,
        List.of(closed(custody(lot), 1))))).hasMessageContaining("no participa");
    db.update("INSERT INTO app.inventory_campaign_participants (institution_id, campaign_id, vaccinator_id, added_by) "
        + "VALUES (?, ?, ?, ?)", institution, campaign, vaccinator, admin);
    assertThat(inTx(() -> liquidations.mySheet(vaccinator, institution)).campaigns()).singleElement()
        .satisfies(c -> assertThat(c.id()).isEqualTo(campaign));
    inTx(() -> liquidations.countMine(vaccinator, institution, UUID.randomUUID(), campaign, null,
        List.of(closed(custody(lot), 1))));
    assertThat(inTx(() -> liquidations.list(admin, institution, null, campaign))).singleElement()
        .satisfies(s -> assertThat(s.campaignName()).isEqualTo("Jornada"));
  }

  @Test
  void anInPersonCountNeedsANoteAndKeepsWhoCounted() {
    activate();
    UUID lot = inCustody(2);
    var lines = List.of(closed(custody(lot), 2));
    assertThatThrownBy(() -> inTx(() -> liquidations.countFor(admin, institution, UUID.randomUUID(), vaccinator, null, " ",
        lines))).hasMessageContaining("presencial");
    var counted = inTx(() -> liquidations.countFor(admin, institution, UUID.randomUUID(), vaccinator, null,
        "Contado en la sede con la vacunadora", lines));
    assertThat(counted.countedBy()).isEqualTo(admin);
    assertThat(counted.vaccinatorId()).isEqualTo(vaccinator);
  }

  // ------------------------------------------------------------------ idempotencia e inmutabilidad

  @Test
  void retriesReturnTheSameResultAndRejectOtherData() {
    activate();
    UUID lot = inCustody(3), id = UUID.randomUUID(), custody = custody(lot);
    var first = countAs(id, closed(custody, 2));
    assertThat(countAs(id, closed(custody, 2)).cutAt()).isEqualTo(first.cutAt());
    assertThatThrownBy(() -> countAs(id, closed(custody, 3))).hasMessageContaining("datos diferentes");
    assertThatThrownBy(() -> count(lot, 2)).hasMessageContaining("Ya hay un conteo");
    close(id, missing(lot, 1));
    close(id, missing(lot, 1));
    assertThat(countAs(id, closed(custody, 2)).status()).isEqualTo("CLOSED");
    assertThatThrownBy(() -> close(id, new Adjustment(custody, "LOST", -1, "Otra"))).hasMessageContaining("ya está cerrada");
    assertThatThrownBy(() -> inTx(() -> liquidations.cancel(admin, institution, id, "Tarde"))).hasMessageContaining("cerrada");
    assertThat(held(lot)).isEqualTo(2);
    assertThat(count("inventory_liquidation_adjustments", "liquidation_id = ?", id)).isEqualTo(1);
  }

  @Test
  void aFinishedLiquidationCannotBeEditedOrDeleted() {
    activate();
    UUID lot = inCustody(3);
    UUID id = close(count(lot, 2).id(), missing(lot, 1)).id();
    for (String sql : List.of("UPDATE app.inventory_liquidations SET finish_note = 'x' WHERE id = ?",
        "UPDATE app.inventory_liquidation_lines SET counted_vials = 9 WHERE liquidation_id = ?",
        "DELETE FROM app.inventory_liquidation_adjustments WHERE liquidation_id = ?",
        "DELETE FROM app.inventory_liquidation_movements WHERE liquidation_id = ?"))
      assertThatThrownBy(() -> db.update(sql, id)).hasMessageContaining("inmutable");
    assertThatThrownBy(() -> db.update("DELETE FROM app.inventory_liquidations WHERE id = ?", id))
        .hasMessageContaining("no se elimina");
  }

  @Test
  void aFailureInTheMiddleOfClosingLeavesNothing() {
    activate();
    UUID a = inCustody(3), b = inCustody(3);
    var counted = countAs(UUID.randomUUID(), closed(custody(a), 2), closed(custody(b), 2));
    db.execute("CREATE FUNCTION app.test_fail_close() RETURNS trigger LANGUAGE plpgsql AS "
        + "$$ BEGIN RAISE EXCEPTION 'fallo simulado del cierre'; END; $$");
    db.execute("CREATE TRIGGER trg_test_fail_close BEFORE UPDATE ON app.inventory_liquidations "
        + "FOR EACH ROW EXECUTE FUNCTION app.test_fail_close()");
    try {
      assertThatThrownBy(() -> close(counted.id(), missing(a, 1), missing(b, 1))).hasMessageContaining("fallo simulado");
    } finally {
      db.execute("DROP TRIGGER trg_test_fail_close ON app.inventory_liquidations");
      db.execute("DROP FUNCTION app.test_fail_close()");
    }
    assertThat(List.of(held(a), held(b))).containsExactly(3, 3);
    assertThat(count("inventory_liquidation_adjustments", "liquidation_id = ?", counted.id())).isZero();
    assertThat(count("inventory_liquidation_movements", "liquidation_id = ?", counted.id())).isZero();
    assertThat(count("inventory_custody_movements", "institution_id = ? AND adjustment_id IS NOT NULL", institution)).isZero();
    assertThat(view(counted.id()).status()).isEqualTo("COUNTED");
    close(counted.id(), missing(a, 1), missing(b, 1));
  }

  // ------------------------------------------------------------------ concurrencia

  @Test
  void twoSimultaneousClosesAdjustOnce() throws Exception {
    activate();
    for (int round = 0; round < 5; round++) {
      UUID lot = inCustody(4);
      var sheet = inTx(() -> liquidations.mySheet(vaccinator, institution));
      var lines = sheet.lines().stream().map(l -> closed(l.custodyId(), l.custodyId().equals(custody(lot)) ? 3 : 1))
          .toArray(CountedLine[]::new);
      var counted = countAs(UUID.randomUUID(), lines);
      var failures = concurrently(List.of(() -> close(counted.id(), missing(lot, 1)),
          () -> close(counted.id(), new Adjustment(custody(lot), "BROKEN", -1, "Roto"))));
      assertThat(failures).singleElement().satisfies(f -> assertThat(f).hasMessageContaining("ya está cerrada"));
      assertThat(held(lot)).isEqualTo(3);
      dose(lot);
      dose(lot); // queda 1, para la ronda siguiente
    }
  }

  @Test
  void simultaneousCountsLeaveOnlyOneOpen() throws Exception {
    activate();
    UUID lot = inCustody(2), same = UUID.randomUUID();
    var failures = concurrently(List.of(() -> countAs(same, closed(custody(lot), 2)),
        () -> countAs(same, closed(custody(lot), 2)), () -> count(lot, 2), () -> count(lot, 1)));
    assertThat(count("inventory_liquidations", "institution_id = ? AND status = 'COUNTED'", institution)).isEqualTo(1);
    assertThat(failures).hasSizeBetween(2, 3).allMatch(f -> f.getMessage().contains("Ya hay un conteo"));
  }

  @Test
  void aLateDoseRacingWithTheCloseIsNeverDiscountedTwice() throws Exception {
    activate();
    int explained = 0, afterwards = 0;
    for (int round = 0; round < 12; round++) {
      UUID lot = inCustody(3), late = UUID.randomUUID();
      Instant before = Instant.now();
      var lines = inTx(() -> liquidations.mySheet(vaccinator, institution)).lines().stream()
          .map(l -> closed(l.custodyId(), 2)).toArray(CountedLine[]::new);
      var counted = countAs(UUID.randomUUID(), lines);
      var failures = concurrently(List.of(() -> close(counted.id(), missing(lot, 1)),
          () -> dose(late, real(lot), before, null)));
      // Siempre falta un solo frasco: lo explica la dosis o el ajuste, nunca ambos.
      assertThat(held(lot)).isEqualTo(2);
      if (failures.isEmpty()) {
        afterwards++;
        assertThat(outcome(late)).isEqualTo("INCIDENT:AFTER_LIQUIDATION");
        act(UUID.randomUUID(), late, "DOCUMENT", "Incluida en el ajuste");
      } else {
        explained++;
        assertThat(failures).singleElement()
            .satisfies(f -> assertThat(f).hasMessageContaining("no tiene diferencia"));
        assertThat(outcome(late)).isEqualTo("CONSUMED");
        close(counted.id());
      }
    }
    assertThat(explained + afterwards).isEqualTo(12);
  }

  @Test
  void countingWhileDosesReturnsAndReceiptsArriveKeepsEveryPeriodBalanced() throws Exception {
    activate();
    UUID a = lot(200, 1), b = lot(200, 1);
    UUID assignmentA = receive(a, 20), assignmentB = receive(b, 20);
    for (int round = 0; round < 6; round++) {
      UUID inTransit = UUID.randomUUID();
      run(() -> inventory.dispatch(admin, institution, UUID.randomUUID(), inTransit, a, vaccinator, 3, Instant.now(),
          "Entrega"));
      UUID id = UUID.randomUUID();
      var tasks = new ArrayList<Callable<?>>();
      tasks.add(() -> countAs(id, closed(custody(a), 10), closed(custody(b), 10)));
      tasks.add(() -> { run(() -> receipts.receive(vaccinator, institution, inTransit, UUID.randomUUID(), 3, "")); return null; });
      tasks.add(() -> { run(() -> reports.report(vaccinator, institution, UUID.randomUUID(), assignmentA, 1, "RETURN",
          "Devuelve")); return null; });
      tasks.add(() -> { run(() -> reports.report(vaccinator, institution, UUID.randomUUID(), assignmentB, 1, "LOST",
          "Roto")); return null; });
      // Atenciones con los dos lotes en órdenes opuestas, a la vez que el conteo de ambos.
      tasks.add(() -> twoDoses(a, b));
      tasks.add(() -> dose(b));
      assertThat(concurrently(tasks)).isEmpty();
      var counted = view(id);
      var adjustments = counted.lines().stream().filter(l -> l.difference() != 0)
          .map(l -> new Adjustment(l.custodyId(), "UNEXPLAINED", l.difference(), "Ronda")).toArray(Adjustment[]::new);
      var race = concurrently(List.of(() -> close(id, adjustments), () -> twoDoses(b, a), () -> dose(a)));
      assertThat(race).isEmpty();
      assertThat(view(id).status()).isEqualTo("CLOSED");
      assertThat(List.of(held(a), held(b))).allMatch(h -> h >= 0);
      assertThat(db.queryForList(liquidationCheck)).isEmpty();
      assertThat(db.queryForList(custodyCheck)).isEmpty();
    }
  }

  private UUID twoDoses(UUID first, UUID second) {
    return inTx(() -> {
      for (UUID lot : List.of(first, second)) {
        UUID id = UUID.randomUUID();
        Instant at = Instant.now();
        insertDose(id, real(lot), at);
        consumption.settle(vaccinator, new RegisteredDose(id, institution, vaccinator, vaccine, at, real(lot), null));
      }
      return first;
    });
  }

  // ------------------------------------------------------------------ cuarentena en campo

  @Test
  void fieldQuarantineIsReceivedOnceIntoTheDepotQuarantine() {
    activate();
    UUID lot = lot(10, 1);
    UUID assignment = receive(lot, 4), event = UUID.randomUUID(), movement = UUID.randomUUID();
    run(() -> reports.report(vaccinator, institution, event, assignment, 2, "QUARANTINE", "Nevera sin energía"));
    assertThat(held(lot)).isEqualTo(2);
    var depot = new DepotService(db, guard, new DataScope(), inventory, mock(VaccineStorageConditionService.class), List.of(30));
    assertThat(inTx(() -> depot.listPendingQuarantinedReturns(admin, institution))).singleElement().satisfies(q -> {
      assertThat(q.origin()).isEqualTo("FIELD");
      assertThat(q.confirmedBy()).isEqualTo(vaccinator);
      assertThat(q.confirmationNote()).isEqualTo("Nevera sin energía");
    });
    for (int i = 0; i < 2; i++)
      inTx(() -> depot.incorporateQuarantinedReturn(admin, institution, movement, event, "Recibidos en sede"));
    assertThatThrownBy(() -> inTx(() -> depot.incorporateQuarantinedReturn(admin, institution, UUID.randomUUID(), event,
        "Otra vez"))).hasMessageContaining("ya fue incorporada");
    assertThat(inTx(() -> depot.listPendingQuarantinedReturns(admin, institution))).isEmpty();
    assertThat(db.queryForObject("SELECT quarantined_vials FROM app.inventory_lots WHERE id = ?", Integer.class, lot))
        .isEqualTo(2);
    assertThat(held(lot)).isEqualTo(2);
  }
}
