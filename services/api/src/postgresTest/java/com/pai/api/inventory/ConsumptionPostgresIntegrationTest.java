package com.pai.api.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pai.api.attentions.service.ClinicalLotPolicy.LotReference;
import com.pai.api.attentions.service.DoseLogisticsPolicy.RegisteredDose;
import com.pai.api.identity.entity.InstitutionEntity;
import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.identity.service.DataScope;
import com.pai.api.inventory.service.CustodyEventService;
import com.pai.api.inventory.service.CustodyEventWorkflow;
import com.pai.api.inventory.service.CustodyLedgerService;
import com.pai.api.inventory.service.CustodyWorkflowService;
import com.pai.api.inventory.service.DoseConsumptionService;
import com.pai.api.inventory.service.InventoryReceiptWorkflow;
import com.pai.api.inventory.service.InventoryService;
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
 * Etapa 3 (doc 19) contra PostgreSQL real con las migraciones Flyway: consumo de dosis.
 *
 * <p>Cubre dosis simultáneas sobre una misma custodia (nunca saldo negativo), reintentos de la misma
 * dosis y de las decisiones del administrador, reversión transaccional (dosis y consumo juntos), la
 * activación por instante, multidosis diferida, lote vencido e incidencias. Después de cada prueba
 * verifica el libro del depósito, el libro de custodia y la coherencia del consumo.
 */
class ConsumptionPostgresIntegrationTest {
  private static EmbeddedPostgres postgres;
  private static JdbcTemplate db;
  private static TransactionTemplate tx;
  private static String custodyCheck;
  private static String depotCheck;
  private static String consumptionCheck;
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
    var guard = mock(PermissionGuard.class);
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

  // ------------------------------------------------------------------ consumo normal

  @Test
  void aMonodoseApplicationOpensAndExhaustsOneVialFromTheCustody() {
    activate();
    UUID lot = inCustody(3);
    UUID dose = dose(lot);

    assertThat(outcome(dose)).isEqualTo("CONSUMED");
    assertThat(held(lot)).isEqualTo(2);
    assertThat(count("inventory_open_vials", "lot_id = ? AND status = 'EXHAUSTED' AND used_doses = 1", lot)).isEqualTo(1);
    var kardex = inTx(() -> ledger.myKardex(vaccinator, institution,
        db.queryForObject("SELECT custody_id FROM app.inventory_dose_resolutions WHERE dose_id = ?", UUID.class, dose)));
    assertThat(kardex.getLast().kind()).isEqualTo("CONSUMPTION_OPEN");
    assertThat(kardex.getLast().doseId()).isEqualTo(dose);
    assertThat(kardex.getLast().balanceAfter()).isEqualTo(2);
  }

  // ------------------------------------------------------------------ concurrencia

  @Test
  void simultaneousDosesOnALastVialConsumeItOnceAndTheRestBecomeIncidents() throws Exception {
    activate();
    for (int round = 0; round < 5; round++) {
      UUID lot = inCustody(1);
      var doses = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
      var failures = concurrently(doses.stream()
          .<Callable<?>>map(d -> () -> dose(d, real(lot), Instant.now(), null)).toList());
      assertThat(failures).isEmpty();
      assertThat(held(lot)).isZero();
      assertThat(doses.stream().map(this::outcome).filter("CONSUMED"::equals).count()).isEqualTo(1);
      assertThat(doses.stream().map(this::outcome).filter("INCIDENT:NO_BALANCE"::equals).count()).isEqualTo(3);
    }
  }

  @Test
  void simultaneousDosesWithEnoughBalanceAreAllConsumedWithoutLosingAny() throws Exception {
    activate();
    UUID lot = inCustody(12);
    var tasks = new ArrayList<Callable<?>>();
    for (int i = 0; i < 8; i++) tasks.add(() -> dose(lot));
    assertThat(concurrently(tasks)).isEmpty();
    assertThat(held(lot)).isEqualTo(4);
    assertThat(count("inventory_dose_resolutions", "lot_id = ? AND outcome = 'CONSUMED'", lot)).isEqualTo(8);
  }

  @Test
  void simultaneousDosesAndReturnsNeverTakeTheCustodyBelowZero() throws Exception {
    activate();
    for (int round = 0; round < 5; round++) {
      UUID lot = lot(10, 1);
      UUID assignment = receive(lot, 3);
      var doses = List.of(UUID.randomUUID(), UUID.randomUUID());
      var failures = concurrently(List.of(
          () -> dose(doses.get(0), real(lot), Instant.now(), null),
          () -> dose(doses.get(1), real(lot), Instant.now(), null),
          () -> { run(() -> reports.report(vaccinator, institution, UUID.randomUUID(), assignment, 2, "RETURN",
              "Devolución")); return null; }));
      long consumed = doses.stream().map(this::outcome).filter("CONSUMED"::equals).count();
      long returned = count("inventory_custody_movements", "lot_id = ? AND kind = 'RETURN_OUT'", lot) * 2;
      assertThat(held(lot)).isEqualTo(3 - consumed - returned).isGreaterThanOrEqualTo(0);
      // Las dosis nunca fallan por logística; solo la devolución puede rechazarse por saldo.
      assertThat(failures).allMatch(f -> f.getMessage().contains("supera"));
      assertThat(doses).allMatch(d -> outcome(d) != null);
    }
  }

  // ------------------------------------------------------------------ idempotencia

  @Test
  void retryingTheSameDoseNeverConsumesTwice() throws Exception {
    activate();
    UUID lot = inCustody(5);
    UUID dose = dose(lot);
    // Reintento de la resolución (p. ej. tras purgar processed_operations): no repite.
    run(() -> consumption.settle(vaccinator, new RegisteredDose(dose, institution, vaccinator, vaccine,
        db.queryForObject("SELECT application_date FROM app.applied_doses WHERE id = ?", Timestamp.class, dose)
            .toInstant(), real(lot), null)));
    assertThat(held(lot)).isEqualTo(4);
    assertThat(count("inventory_open_vials", "lot_id = ?", lot)).isEqualTo(1);

    // Reintentos simultáneos de una dosis nueva: la PK de la dosis admite uno; nunca dos consumos.
    UUID racing = UUID.randomUUID();
    Instant at = Instant.now();
    var failures = concurrently(List.of(() -> dose(racing, real(lot), at, null), () -> dose(racing, real(lot), at, null)));
    assertThat(failures).hasSizeLessThanOrEqualTo(1);
    assertThat(count("inventory_dose_resolutions", "dose_id = ?", racing)).isEqualTo(1);
    assertThat(held(lot)).isEqualTo(3);
  }

  @Test
  void adminDecisionsAreIdempotentAndRejectReuseWithOtherData() throws Exception {
    activate();
    UUID lot = lot(10, 1);
    UUID dose = dose(lot); // sin custodia todavía
    assertThat(outcome(dose)).isEqualTo("INCIDENT:NOT_IN_CUSTODY");
    receive(lot, 2);
    UUID action = UUID.randomUUID();
    var first = act(action, dose, "CONSUME_NOW", "Entrega registrada después");
    var again = act(action, dose, "CONSUME_NOW", "Entrega registrada después");
    assertThat(again.state()).isEqualTo(first.state()).isEqualTo("RESOLVED");
    assertThat(held(lot)).isEqualTo(1);
    assertThatThrownBy(() -> act(action, dose, "CONSUME_NOW", "Otro motivo"))
        .hasMessageContaining("datos diferentes");
    assertThatThrownBy(() -> act(UUID.randomUUID(), dose, "DOCUMENT", "Segunda decisión"))
        .hasMessageContaining("ya fue resuelta");

    // Dos administradores a la vez sobre la misma incidencia: una sola decisión, un solo frasco.
    UUID other = dose(lot(5, 1));
    UUID otherLot = db.queryForObject("SELECT lot_id FROM app.inventory_dose_resolutions WHERE dose_id = ?",
        UUID.class, other);
    receive(otherLot, 3);
    var failures = concurrently(List.of(
        () -> act(UUID.randomUUID(), other, "CONSUME_NOW", "Uno"),
        () -> act(UUID.randomUUID(), other, "CONSUME_NOW", "Dos"),
        () -> act(UUID.randomUUID(), other, "DOCUMENT", "Tres")));
    assertThat(failures).hasSize(2);
    assertThat(count("inventory_dose_resolution_actions", "dose_id = ?", other)).isEqualTo(1);
    assertThat(held(otherLot)).isGreaterThanOrEqualTo(2);
  }

  // ------------------------------------------------------------------ reversión transaccional

  @Test
  void aFailureAfterTheConsumptionRollsBackTheDoseAndTheConsumptionTogether() {
    activate();
    UUID lot = inCustody(2);
    UUID doseId = UUID.randomUUID();
    assertThatThrownBy(() -> run(() -> {
      insertDose(doseId, real(lot), Instant.now());
      consumption.settle(vaccinator, new RegisteredDose(doseId, institution, vaccinator, vaccine, Instant.now(),
          real(lot), null));
      throw new IllegalStateException("Fallo simulado después del consumo");
    })).hasMessageContaining("simulado");
    assertThat(count("applied_doses", "id = ?", doseId)).isZero();
    assertThat(count("inventory_dose_resolutions", "dose_id = ?", doseId)).isZero();
    assertThat(count("inventory_open_vials", "lot_id = ?", lot)).isZero();
    assertThat(count("inventory_custody_movements", "lot_id = ? AND kind = 'CONSUMPTION_OPEN'", lot)).isZero();
    assertThat(held(lot)).isEqualTo(2);
  }

  @Test
  void aFailingResolutionRollsBackTheDoseTheVialAndTheLedger() {
    activate();
    UUID lot = inCustody(2);
    db.execute("CREATE FUNCTION app.test_fail_resolution() RETURNS trigger LANGUAGE plpgsql AS "
        + "$$ BEGIN RAISE EXCEPTION 'fallo simulado de la resolucion'; END; $$");
    db.execute("CREATE TRIGGER trg_test_fail_resolution BEFORE INSERT ON app.inventory_dose_resolutions "
        + "FOR EACH ROW EXECUTE FUNCTION app.test_fail_resolution()");
    UUID doseId = UUID.randomUUID();
    try {
      assertThatThrownBy(() -> dose(doseId, real(lot), Instant.now(), null)).hasMessageContaining("fallo simulado");
    } finally {
      db.execute("DROP TRIGGER trg_test_fail_resolution ON app.inventory_dose_resolutions");
      db.execute("DROP FUNCTION app.test_fail_resolution()");
    }
    assertThat(count("applied_doses", "id = ?", doseId)).isZero();
    assertThat(count("inventory_open_vials", "lot_id = ?", lot)).isZero();
    assertThat(held(lot)).isEqualTo(2);
  }

  @Test
  void aFailingAdminDecisionLeavesNoVialNorMovement() {
    activate();
    UUID lot = lot(10, 1);
    UUID dose = dose(lot);
    receive(lot, 2);
    db.execute("CREATE FUNCTION app.test_fail_action() RETURNS trigger LANGUAGE plpgsql AS "
        + "$$ BEGIN RAISE EXCEPTION 'fallo simulado de la decision'; END; $$");
    db.execute("CREATE TRIGGER trg_test_fail_action BEFORE INSERT ON app.inventory_dose_resolution_actions "
        + "FOR EACH ROW EXECUTE FUNCTION app.test_fail_action()");
    try {
      assertThatThrownBy(() -> act(UUID.randomUUID(), dose, "CONSUME_NOW", "Consumir")).hasMessageContaining("fallo");
    } finally {
      db.execute("DROP TRIGGER trg_test_fail_action ON app.inventory_dose_resolution_actions");
      db.execute("DROP FUNCTION app.test_fail_action()");
    }
    assertThat(count("inventory_open_vials", "lot_id = ?", lot)).isZero();
    assertThat(held(lot)).isEqualTo(2);
  }

  // ------------------------------------------------------------------ activación

  @Test
  void onlyDosesAppliedFromTheActivationInstantGetAResolutionEvenIfTheyArriveLater() {
    UUID lot = inCustody(3);
    UUID beforeActivation = dose(lot); // sin activación: nada
    assertThat(outcome(beforeActivation)).isNull();
    activate();
    // Aplicada antes de la activación y sincronizada después: no genera consumo.
    UUID lateButOld = dose(UUID.randomUUID(), real(lot), Instant.now().minus(Duration.ofHours(3)), null);
    assertThat(outcome(lateButOld)).isNull();
    UUID after = dose(lot);
    assertThat(outcome(after)).isEqualTo("CONSUMED");
    assertThat(held(lot)).isEqualTo(2);
    assertThatThrownBy(() -> run(() -> consumption.activate(admin, institution, null)))
        .hasMessageContaining("ya está activo");
    assertThatThrownBy(() -> db.update("UPDATE app.inventory_consumption_settings SET enabled_at = now() + interval '1 day' "
        + "WHERE institution_id = ?", institution)).hasMessageContaining("no se modifica");
  }

  @Test
  void aFutureActivationCanBeRescheduledButNotBackdated() {
    Instant tomorrow = Instant.now().plus(Duration.ofDays(1));
    run(() -> consumption.activate(admin, institution, tomorrow));
    run(() -> consumption.activate(admin, institution, tomorrow.plus(Duration.ofHours(2))));
    assertThatThrownBy(() -> run(() -> consumption.activate(admin, institution, Instant.now().minus(Duration.ofDays(1)))))
        .hasMessageContaining("anterior");
    UUID lot = inCustody(1);
    assertThat(outcome(dose(lot))).isNull();
    assertThat(held(lot)).isEqualTo(1);
  }

  // ------------------------------------------------------------------ incidencias y multidosis

  @Test
  void anExpiredLotNeverRejectsTheDoseAndRaisesACriticalIncidentEvenBeforeActivation() {
    UUID lot = inCustody(2);
    var expired = new LotReference(lot, lot, null, true);
    UUID before = dose(UUID.randomUUID(), expired, Instant.now(), null);
    assertThat(outcome(before)).isEqualTo("INCIDENT:EXPIRED_LOT");
    activate();
    UUID after = dose(UUID.randomUUID(), expired, Instant.now(), null);
    assertThat(outcome(after)).isEqualTo("INCIDENT:EXPIRED_LOT");
    assertThat(held(lot)).isEqualTo(2);
    var inbox = inTx(() -> consumption.reconciliation(admin, institution, "pending", null));
    assertThat(inbox).hasSize(2).allMatch(DoseConsumptionService.Reconciliation::critical);
  }

  @Test
  void multidoseLotsArePendingWithoutOpeningNorDiscountingAnyVial() {
    activate();
    UUID lot = lot(10, 10);
    receive(lot, 4);
    UUID dose = dose(lot);
    assertThat(outcome(dose)).isEqualTo("MULTIDOSE_PENDING");
    assertThat(held(lot)).isEqualTo(4);
    assertThat(count("inventory_open_vials", "lot_id = ?", lot)).isZero();
    assertThat(inTx(() -> consumption.reconciliation(admin, institution, "multidose", null))).hasSize(1);
    assertThat(inTx(() -> consumption.reconciliation(admin, institution, "pending", null))).isEmpty();
    assertThatThrownBy(() -> act(UUID.randomUUID(), dose, "CONSUME_NOW", "Intento"))
        .hasMessageContaining("multidosis");
    assertThatThrownBy(() -> act(UUID.randomUUID(), dose, "DOCUMENT", "Intento"))
        .hasMessageContaining("multidosis");
  }

  @Test
  void eachLogisticProblemGetsItsOwnReasonAndNoStockEffect() {
    activate();
    // Lote provisional sin resolver.
    UUID declaration = UUID.randomUUID();
    db.update("INSERT INTO app.clinical_provisional_lots (id, institution_id, vaccine_id, lot_number, manufacturer, "
        + "expires_on, declared_by) VALUES (?, ?, ?, 'P-1', 'Lab', ?, ?)", declaration, institution, vaccine, EXPIRES,
        vaccinator);
    UUID provisional = dose(UUID.randomUUID(), new LotReference(declaration, null, declaration, false), Instant.now(),
        null);
    assertThat(outcome(provisional)).isEqualTo("INCIDENT:LOT_UNRESOLVED");
    // Lote de la institución que nunca se le entregó, con el motivo declarado por el vacunador.
    UUID foreign = lot(5, 1);
    UUID outside = dose(UUID.randomUUID(), real(foreign), Instant.now(), "Prestado por otra vacunadora");
    assertThat(outcome(outside)).isEqualTo("INCIDENT:NOT_IN_CUSTODY");
    assertThat(db.queryForObject("SELECT declared_note FROM app.inventory_dose_resolutions WHERE dose_id = ?",
        String.class, outside)).isEqualTo("Prestado por otra vacunadora");
    // Entregado pero aún en tránsito: sin saldo.
    UUID inTransit = lot(5, 1);
    run(() -> inventory.dispatch(admin, institution, UUID.randomUUID(), UUID.randomUUID(), inTransit, vaccinator, 2,
        Instant.now(), "Entrega"));
    assertThat(outcome(dose(inTransit))).isEqualTo("INCIDENT:NO_BALANCE");
    // Historia sin adoptar: la custodia es incompleta, no cero.
    UUID historicalLot = lot(5, 1);
    run(() -> {
      UUID assignment = UUID.randomUUID();
      db.update("INSERT INTO app.inventory_assignments (id, institution_id, lot_id, vaccinator_id, vial_count, "
              + "status, dispatched_by, received_vials, received_at, custody_mode) "
              + "VALUES (?, ?, ?, ?, 2, 'RECEIVED', ?, 2, now(), 'HISTORICAL')",
          assignment, institution, historicalLot, vaccinator, admin);
      db.update("INSERT INTO app.inventory_movements (id, institution_id, lot_id, assignment_id, kind, vial_count, "
          + "occurred_at, recorded_by, note) VALUES (?, ?, ?, ?, 'DISPATCH', 2, now(), ?, 'Historia')",
          UUID.randomUUID(), institution, historicalLot, assignment, admin);
      db.update("UPDATE app.inventory_lots SET available_vials = available_vials - 2 WHERE id = ?", historicalLot);
      db.update("INSERT INTO app.inventory_custodies (id, institution_id, vaccinator_id, lot_id) VALUES (?, ?, ?, ?)",
          UUID.randomUUID(), institution, vaccinator, historicalLot);
    });
    assertThat(outcome(dose(historicalLot))).isEqualTo("INCIDENT:CUSTODY_INCOMPLETE");
    assertThat(inTx(() -> consumption.mine(vaccinator, institution))).hasSize(4);
    assertThat(count("inventory_open_vials", "institution_id = ?", institution)).isZero();
    // Resolver el provisional no consume solo; queda listo para «consumir ahora».
    assertThatThrownBy(() -> act(UUID.randomUUID(), provisional, "CONSUME_NOW", "Sin lote"))
        .hasMessageContaining("lote provisional");
    act(UUID.randomUUID(), provisional, "DOCUMENT", "Lote físico no identificable");
    assertThat(inTx(() -> consumption.reconciliation(admin, institution, "pending", null))).hasSize(3);
  }

  @Test
  void consumptionClosesTheReturnLimitGap() {
    activate();
    UUID lot = lot(10, 1);
    UUID assignment = receive(lot, 2);
    dose(lot);
    assertThatThrownBy(() -> run(() -> reports.report(vaccinator, institution, UUID.randomUUID(), assignment, 2,
        "RETURN", "Devolver todo"))).hasMessageContaining("supera");
    run(() -> reports.report(vaccinator, institution, UUID.randomUUID(), assignment, 1, "RETURN", "Devolver"));
    assertThat(held(lot)).isZero();
  }

  // ------------------------------------------------------------------ anulación

  @Test
  void cancellingADoseDoesNotReturnTheVialUntilTheAdminReversesIt() {
    activate();
    UUID lot = inCustody(2);
    UUID reversed = dose(lot), kept = dose(lot);
    cancel(reversed);
    cancel(kept);
    assertThat(held(lot)).isZero();
    var inbox = inTx(() -> consumption.reconciliation(admin, institution, "pending", null));
    assertThat(inbox).extracting(DoseConsumptionService.Reconciliation::state).containsOnly("CANCELLED_REVIEW");
    UUID reverse = UUID.randomUUID();
    act(reverse, reversed, "REVERSE", "Error de registro: el frasco sigue cerrado");
    act(reverse, reversed, "REVERSE", "Error de registro: el frasco sigue cerrado");
    act(UUID.randomUUID(), kept, "KEEP", "El frasco se usó");
    assertThat(held(lot)).isEqualTo(1);
    assertThat(count("inventory_open_vials", "lot_id = ? AND status = 'REVERSED' AND used_doses = 0", lot)).isEqualTo(1);
    assertThatThrownBy(() -> act(UUID.randomUUID(), kept, "REVERSE", "Cambio de opinión"))
        .hasMessageContaining("ya fue revisado");
    assertThatThrownBy(() -> act(UUID.randomUUID(), dose(lot), "REVERSE", "Dosis vigente"))
        .hasMessageContaining("anulada");
    assertThat(inTx(() -> consumption.reconciliation(admin, institution, "pending", null))).isEmpty();
  }

  @Test
  void resolutionsAndDecisionsCannotBeEditedOrDeleted() {
    activate();
    UUID dose = dose(lot(3, 1));
    act(UUID.randomUUID(), dose, "DOCUMENT", "Documentada");
    assertThatThrownBy(() -> db.update("UPDATE app.inventory_dose_resolutions SET reason = 'NO_BALANCE' "
        + "WHERE dose_id = ?", dose)).hasMessageContaining("inmutable");
    assertThatThrownBy(() -> db.update("DELETE FROM app.inventory_dose_resolution_actions WHERE dose_id = ?", dose))
        .hasMessageContaining("inmutable");
  }
}
