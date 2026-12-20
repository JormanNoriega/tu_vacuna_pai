package com.pai.api.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pai.api.catalog.service.VaccineStorageConditionService;
import com.pai.api.identity.entity.InstitutionEntity;
import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.identity.service.DataScope;
import com.pai.api.inventory.service.DepotService;
import com.pai.api.inventory.service.DepotService.CountDecision;
import com.pai.api.inventory.service.DepotService.IntakeCommand;
import com.pai.api.inventory.service.DepotService.IntakeLine;
import com.pai.api.inventory.service.DepotService.NewLot;
import com.pai.api.inventory.service.InventoryService;
import com.pai.api.shared.exceptions.ScopeViolationException;
import com.pai.api.shared.security.PermissionGuard;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
 * Etapa 1 (doc 17) contra PostgreSQL real: atomicidad del ingreso, saldos que nunca quedan
 * negativos (también en concurrencia), idempotencia por UUID, conteos y aislamiento.
 * Después de cada prueba el libro debe cuadrar con los saldos cacheados de cada lote.
 */
class DepotPostgresIntegrationTest {
  private static EmbeddedPostgres postgres;
  private static JdbcTemplate db;
  private static TransactionTemplate tx;
  private static String ledgerCheck;
  /** 10:00 en Bogotá del 10 de enero de 2027. */
  private static final Instant NOW = Instant.parse("2027-01-10T15:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2027, 1, 10);

  private UUID institution;
  private UUID actor;
  private UUID vaccinator;
  private UUID vaccine;
  private DepotService depot;
  private InventoryService inventory;
  private VaccineStorageConditionService storage;

  @BeforeAll
  static void start() throws Exception {
    postgres = EmbeddedPostgres.builder()
        .setServerConfig("listen_addresses", "127.0.0.1")
        .setServerConfig("max_connections", "30")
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
    ledgerCheck = new ClassPathResource("inventory/ledger_balance_check.sql")
        .getContentAsString(StandardCharsets.UTF_8);
  }

  @AfterAll
  static void stop() throws Exception {
    if (postgres != null) postgres.close();
  }

  @BeforeEach
  void fixture() {
    institution = UUID.randomUUID();
    actor = UUID.randomUUID();
    vaccinator = UUID.randomUUID();
    vaccine = UUID.randomUUID();
    db.update("INSERT INTO app.institutions (id, code, name) VALUES (?, ?, 'Prueba')",
        institution, institution.toString().replace("-", ""));
    for (UUID user : List.of(actor, vaccinator)) {
      db.update("INSERT INTO auth.users(id) VALUES (?)", user);
      db.update("INSERT INTO app.users(id, email, full_name, institution_id) VALUES (?, ?, 'Prueba', ?)",
          user, user + "@test.invalid", institution);
    }
    db.update("INSERT INTO app.user_roles(user_id, role_id) SELECT ?, id FROM app.roles WHERE code = 'VACCINATOR'",
        vaccinator);
    db.update("INSERT INTO app.vaccines(id, name, code, category, max_doses, created_by, updated_by) "
        + "VALUES (?, 'Prueba', ?, 'TEST', 1, ?, ?)", vaccine, vaccine.toString(), actor, actor);
    db.update("INSERT INTO app.institution_vaccines(institution_id, vaccine_id, is_enabled) VALUES (?, ?, true)",
        institution, vaccine);
    var profile = mock(AuthorizedUser.class);
    var institutionProfile = mock(InstitutionEntity.class);
    when(institutionProfile.getId()).thenReturn(institution);
    when(profile.getInstitution()).thenReturn(institutionProfile);
    when(profile.getPermissions()).thenReturn(List.of("INVENTORY_WRITE", "INVENTORY_READ"));
    var guard = mock(PermissionGuard.class);
    when(guard.require(eq(actor), anyString())).thenReturn(profile);
    var scope = new DataScope();
    inventory = new InventoryService(db, guard, scope);
    storage = new VaccineStorageConditionService(db, guard, new BigDecimal("2.0"), new BigDecimal("8.0"));
    depot = newDepot(guard, scope);
  }

  /** El constructor con reloj es de paquete: se invoca por reflexión para fijar la fecha. */
  private DepotService newDepot(PermissionGuard guard, DataScope scope) {
    try {
      var constructor = DepotService.class.getDeclaredConstructor(JdbcTemplate.class, PermissionGuard.class,
          DataScope.class, InventoryService.class, Clock.class, VaccineStorageConditionService.class, List.class);
      constructor.setAccessible(true);
      return constructor.newInstance(db, guard, scope, inventory, Clock.fixed(NOW, ZoneOffset.UTC),
          storage, List.of(30, 90, 60));
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
  }

  @AfterEach
  void ledgerStillMatchesCachedBalances() {
    assertThat(db.queryForList(ledgerCheck)).as("lotes con saldo distinto al libro").isEmpty();
  }

  private <T> T inTx(Supplier<T> work) {
    return tx.execute(status -> work.get());
  }

  private NewLot newLot(String number, LocalDate expiresOn) {
    return new NewLot(UUID.randomUUID(), vaccine, "Laboratorio", number, expiresOn, 10);
  }

  private IntakeCommand intake(UUID id, List<IntakeLine> lines) {
    return new IntakeCommand(id, "SECRETARIA_SALUD", "Secretaría Departamental", "REM-1",
        NOW.minusSeconds(3600), new BigDecimal("5.0"), null, null, lines);
  }

  private UUID lotWithStock(int vials) {
    var lot = newLot("L-" + UUID.randomUUID(), TODAY.plusYears(2));
    inTx(() -> depot.registerIntake(actor, institution, intake(UUID.randomUUID(),
        List.of(new IntakeLine(UUID.randomUUID(), null, lot, vials)))));
    return lot.id();
  }

  private int[] balances(UUID lot) {
    return db.queryForObject("SELECT available_vials, quarantined_vials FROM app.inventory_lots WHERE id = ?",
        (rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}, lot);
  }

  @Test
  void intakeRegistersAllLinesInOneDocumentAndRetryIsStable() {
    UUID existing = lotWithStock(5);
    var fresh = newLot("NUEVO-1", TODAY.plusYears(1));
    UUID intakeId = UUID.randomUUID();
    var lines = List.of(new IntakeLine(UUID.randomUUID(), existing, null, 7),
        new IntakeLine(UUID.randomUUID(), null, fresh, 20));
    var view = inTx(() -> depot.registerIntake(actor, institution, intake(intakeId, lines)));

    assertThat(view.totalVials()).isEqualTo(27);
    assertThat(view.lines()).hasSize(2).allMatch(l -> l.balance().equals("AVAILABLE"));
    assertThat(view.warnings()).isEmpty();
    assertThat(balances(existing)).containsExactly(12, 0);
    assertThat(balances(fresh.id())).containsExactly(20, 0);
    assertThat(db.queryForObject("SELECT kind FROM app.inventory_lot_creation_operations WHERE lot_id = ?",
        String.class, fresh.id())).isEqualTo("LOT_WITH_ENTRY");

    var replay = inTx(() -> depot.registerIntake(actor, institution, intake(intakeId, lines)));
    assertThat(replay.id()).isEqualTo(intakeId);
    assertThat(balances(existing)).containsExactly(12, 0);

    var changed = List.of(new IntakeLine(lines.get(0).movementId(), existing, null, 8), lines.get(1));
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution, intake(intakeId, changed))))
        .hasMessageContaining("datos diferentes");
    assertThat(depot.listIntakes(actor, institution)).extracting(DepotService.IntakeSummary::totalVials)
        .contains(27);
  }

  @Test
  void intakeRollsBackEveryLineWhenOneLineIsInvalid() {
    UUID existing = lotWithStock(5);
    var fresh = newLot("NUEVO-ROLLBACK", TODAY.plusYears(1));
    var expired = newLot("VENCIDO", TODAY.minusDays(1));
    UUID intakeId = UUID.randomUUID();
    var lines = List.of(new IntakeLine(UUID.randomUUID(), existing, null, 3),
        new IntakeLine(UUID.randomUUID(), null, fresh, 4),
        new IntakeLine(UUID.randomUUID(), null, expired, 4));

    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution, intake(intakeId, lines))))
        .hasMessageContaining("vencido");
    assertThat(balances(existing)).containsExactly(5, 0);
    assertThat(db.queryForObject("SELECT count(*) FROM app.inventory_lots WHERE id IN (?, ?)",
        Integer.class, fresh.id(), expired.id())).isZero();
    assertThat(db.queryForObject("SELECT count(*) FROM app.inventory_intakes WHERE id = ?",
        Integer.class, intakeId)).isZero();
  }

  @Test
  void intakeValidatesVaccineDuplicatesAndNearExpiry() {
    db.update("UPDATE app.institution_vaccines SET is_enabled = false WHERE institution_id = ?", institution);
    assertThatThrownBy(() -> lotWithStock(1)).hasMessageContaining("no está habilitada");
    db.update("UPDATE app.institution_vaccines SET is_enabled = true WHERE institution_id = ?", institution);

    var soon = newLot("PRONTO", TODAY.plusDays(20));
    var view = inTx(() -> depot.registerIntake(actor, institution, intake(UUID.randomUUID(),
        List.of(new IntakeLine(UUID.randomUUID(), null, soon, 2)))));
    assertThat(view.warnings()).singleElement().asString().contains("vence en 20 días");

    var duplicate = new NewLot(UUID.randomUUID(), vaccine, " laboratorio ", "pronto", TODAY.plusDays(20), 10);
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution, intake(UUID.randomUUID(),
        List.of(new IntakeLine(UUID.randomUUID(), null, duplicate, 2))))))
        .hasMessageContaining("ya existe");
  }

  @Test
  void arrivalOutOfRangeRequiresDecisionAndCanGoToQuarantine() {
    var lot = newLot("FRIO", TODAY.plusYears(1));
    var line = List.of(new IntakeLine(UUID.randomUUID(), null, lot, 6));
    var warm = new IntakeCommand(UUID.randomUUID(), "MINISTERIO", "Ministerio", null,
        NOW.minusSeconds(60), new BigDecimal("9.4"), null, null, line);
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution, warm)))
        .hasMessageContaining("fuera del rango");
    var acceptedWithoutNote = new IntakeCommand(warm.id(), "MINISTERIO", "Ministerio", null,
        warm.receivedAt(), warm.arrivalTemperature(), "ACCEPTED", null, line);
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution, acceptedWithoutNote)))
        .hasMessageContaining("justifícalo");

    var quarantined = new IntakeCommand(warm.id(), "MINISTERIO", "Ministerio", null,
        warm.receivedAt(), warm.arrivalTemperature(), "QUARANTINED", null, line);
    var view = inTx(() -> depot.registerIntake(actor, institution, quarantined));
    assertThat(view.lines()).singleElement().extracting(DepotService.IntakeLineView::balance)
        .isEqualTo("QUARANTINE");
    assertThat(balances(lot.id())).containsExactly(0, 6);
    // No se despacha desde cuarentena.
    assertThatThrownBy(() -> inTx(() -> inventory.dispatch(actor, institution, UUID.randomUUID(),
        UUID.randomUUID(), lot.id(), vaccinator, 1, NOW, "Entrega")))
        .hasMessageContaining("suficientes frascos disponibles");
  }

  @Test
  void specialStorageProductsNeedTheirOwnDefinedRangeAndSeparateIntakes() {
    var frozen = UUID.randomUUID();
    db.update("INSERT INTO app.vaccines(id, name, code, category, max_doses, created_by, updated_by) "
        + "VALUES (?, 'Congelada', ?, 'TEST', 1, ?, ?)", frozen, frozen.toString(), actor, actor);
    db.update("INSERT INTO app.institution_vaccines(institution_id, vaccine_id, is_enabled) VALUES (?, ?, true)",
        institution, frozen);
    inTx(() -> storage.update(actor, frozen, "SPECIAL", null, null, null));
    var frozenLot = new NewLot(UUID.randomUUID(), frozen, "Laboratorio", "CONG-1", TODAY.plusYears(1), 1);
    var frozenLine = new IntakeLine(UUID.randomUUID(), null, frozenLot, 4);
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution,
        intake(UUID.randomUUID(), List.of(frozenLine))))).hasMessageContaining("no está definida");

    assertThatThrownBy(() -> inTx(() -> storage.update(actor, frozen, "SPECIAL", new BigDecimal("-25"),
        new BigDecimal("-15"), null))).hasMessageContaining("fuente");
    inTx(() -> storage.update(actor, frozen, "SPECIAL", new BigDecimal("-25"), new BigDecimal("-15"),
        "Ficha técnica del fabricante"));
    // 5 °C es correcto para el PAI ordinario, pero no para este biológico.
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution,
        intake(UUID.randomUUID(), List.of(frozenLine))))).hasMessageContaining("-25.0 a -15.0");
    var mixed = List.of(frozenLine, new IntakeLine(UUID.randomUUID(), null, newLot("ORD-1", TODAY.plusYears(1)), 2));
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, institution, intake(UUID.randomUUID(), mixed))))
        .hasMessageContaining("ingresos separados");

    var cold = new IntakeCommand(UUID.randomUUID(), "MINISTERIO", "Ministerio", null, NOW.minusSeconds(60),
        new BigDecimal("-20.0"), null, null, List.of(frozenLine));
    var view = inTx(() -> depot.registerIntake(actor, institution, cold));
    assertThat(view.appliedMinCelsius()).isEqualByComparingTo("-25");
    assertThat(view.lines()).singleElement().extracting(DepotService.IntakeLineView::balance).isEqualTo("AVAILABLE");
    assertThat(storage.list(actor).vaccines()).filteredOn(c -> c.vaccineId().equals(frozen)).singleElement()
        .satisfies(c -> assertThat(c.mode()).isEqualTo("SPECIAL"));
    assertThat(db.queryForObject("SELECT count(*) FROM app.vaccine_storage_condition_changes WHERE vaccine_id = ?",
        Integer.class, frozen)).isEqualTo(2);
  }

  @Test
  void legacyLotAndEntryEndpointsAlsoRejectDisabledVaccines() {
    UUID lot = lotWithStock(2);
    db.update("UPDATE app.institution_vaccines SET is_enabled = false WHERE institution_id = ?", institution);
    assertThatThrownBy(() -> inTx(() -> inventory.createLot(actor, institution, UUID.randomUUID(), vaccine,
        "Laboratorio", "LEGADO", TODAY.plusYears(1), 1))).hasMessageContaining("no está habilitada");
    assertThatThrownBy(() -> inTx(() -> inventory.createLotWithEntry(actor, institution, UUID.randomUUID(), vaccine,
        "Laboratorio", "LEGADO-2", TODAY.plusYears(1), 1, UUID.randomUUID(), 3, NOW, "Entrada")))
        .hasMessageContaining("no está habilitada");
    assertThatThrownBy(() -> inTx(() -> {
      inventory.recordEntry(actor, institution, UUID.randomUUID(), lot, 3, NOW, "Entrada");
      return null;
    })).hasMessageContaining("no está habilitada");
    assertThat(balances(lot)).containsExactly(2, 0);
  }

  @Test
  void quarantineReleaseAndWriteOffKeepBothBalancesNonNegative() {
    UUID lot = lotWithStock(10);
    inTx(() -> depot.quarantine(actor, institution, UUID.randomUUID(), lot, 4, "COLD_CHAIN",
        "Nevera sin energía 2 horas", NOW));
    assertThat(balances(lot)).containsExactly(6, 4);

    assertThatThrownBy(() -> inTx(() -> depot.releaseQuarantine(actor, institution, UUID.randomUUID(),
        lot, 5, "Concepto técnico 12", "Liberación", NOW))).hasMessageContaining("cuarentena");
    var release = inTx(() -> depot.releaseQuarantine(actor, institution, UUID.randomUUID(), lot, 1,
        "Concepto técnico 12", "Apto según concepto", NOW));
    assertThat(release.availableAfter()).isEqualTo(7);
    assertThat(release.quarantinedAfter()).isEqualTo(3);

    inTx(() -> depot.writeOff(actor, institution, UUID.randomUUID(), lot, "QUARANTINE", 3, "COLD_CHAIN",
        "No apto según concepto", "Acta 4", NOW));
    assertThat(balances(lot)).containsExactly(7, 0);
    assertThatThrownBy(() -> inTx(() -> depot.writeOff(actor, institution, UUID.randomUUID(), lot,
        "AVAILABLE", 8, "BROKEN", "Rotura", null, NOW))).hasMessageContaining("disponibles");
    assertThatThrownBy(() -> inTx(() -> depot.writeOff(actor, institution, UUID.randomUUID(), lot,
        "AVAILABLE", 1, "EXPIRED", "Vencido", null, NOW))).hasMessageContaining("no está vencido");

    UUID writeOffId = UUID.randomUUID();
    inTx(() -> depot.writeOff(actor, institution, writeOffId, lot, "AVAILABLE", 2, "BROKEN", "Rotura", null, NOW));
    inTx(() -> depot.writeOff(actor, institution, writeOffId, lot, "AVAILABLE", 2, "BROKEN", "Rotura", null, NOW));
    assertThat(balances(lot)).containsExactly(5, 0);
    assertThatThrownBy(() -> inTx(() -> depot.writeOff(actor, institution, writeOffId, lot, "AVAILABLE", 3,
        "BROKEN", "Rotura", null, NOW))).hasMessageContaining("datos diferentes");

    var kardex = depot.kardex(actor, institution, lot);
    assertThat(kardex).extracting(DepotService.DepotMovement::kind)
        .containsExactly("ENTRY", "QUARANTINE_IN", "QUARANTINE_RELEASE", "WRITE_OFF", "WRITE_OFF");
    assertThat(kardex.getLast().availableAfter()).isEqualTo(5);
    assertThat(kardex.getLast().quarantinedAfter()).isZero();
  }

  @Test
  void quarantinedReturnIsIncorporatedOnlyOnce() {
    UUID lot = lotWithStock(6);
    UUID assignment = UUID.randomUUID();
    inTx(() -> inventory.dispatch(actor, institution, UUID.randomUUID(), assignment, lot, vaccinator, 3,
        NOW.minusSeconds(600), "Entrega"));
    db.update("UPDATE app.inventory_assignments SET status = 'RECEIVED', received_vials = 3 WHERE id = ?", assignment);
    UUID event = UUID.randomUUID();
    db.update("INSERT INTO app.inventory_custody_events (id, institution_id, lot_id, assignment_id, vial_count, "
        + "status, reported_by, report_note, confirmed_by, confirmed_at, confirmation_note) "
        + "VALUES (?, ?, ?, ?, 2, 'RETURN_QUARANTINED', ?, 'Devuelve', ?, now(), 'Sin cadena de frío')",
        event, institution, lot, assignment, vaccinator, actor);

    assertThat(depot.listPendingQuarantinedReturns(actor, institution))
        .extracting(DepotService.QuarantinedReturn::eventId).containsExactly(event);
    UUID movement = UUID.randomUUID();
    inTx(() -> depot.incorporateQuarantinedReturn(actor, institution, movement, event, "Recibidos en nevera"));
    inTx(() -> depot.incorporateQuarantinedReturn(actor, institution, movement, event, "Recibidos en nevera"));
    assertThat(balances(lot)).containsExactly(3, 2);
    assertThatThrownBy(() -> inTx(() -> depot.incorporateQuarantinedReturn(actor, institution,
        UUID.randomUUID(), event, "Otra vez"))).hasMessageContaining("ya fue incorporada");
    assertThat(depot.listPendingQuarantinedReturns(actor, institution)).isEmpty();
    var depotLot = depot.listDepotLots(actor, institution).stream().filter(l -> l.id().equals(lot)).findFirst().orElseThrow();
    // Desde la etapa 2 «con vacunadores» sale del libro de custodia; esta prueba fuerza la recepción
    // con SQL directo (sin movimiento de custodia), así que no hay saldo de custodia que mostrar.
    assertThat(depotLot.inCustodyVials()).isZero();
  }

  @Test
  void countAdjustsDifferencesAndRejectsLinesWithLaterMovements() {
    UUID first = lotWithStock(10);
    UUID second = lotWithStock(4);
    UUID countId = UUID.randomUUID();
    var count = inTx(() -> depot.startCount(actor, institution, countId, null, "Conteo mensual"));
    assertThat(count.lines()).extracting(DepotService.CountLine::lotId).contains(first, second);
    assertThatThrownBy(() -> inTx(() -> depot.startCount(actor, institution, UUID.randomUUID(), null, null)))
        .hasMessageContaining("Ya hay un conteo abierto");

    inTx(() -> depot.recordCount(actor, institution, countId, first, 8, 0));
    inTx(() -> depot.recordCount(actor, institution, countId, second, 4, 0));
    // Un movimiento posterior al conteo obliga a recontar ese lote.
    inTx(() -> depot.writeOff(actor, institution, UUID.randomUUID(), second, "AVAILABLE", 1, "BROKEN", "Rotura", null, NOW));
    assertThatThrownBy(() -> inTx(() -> depot.closeCount(actor, institution, countId,
        List.of(new CountDecision(first, "UNRECORDED_LOSS", "Faltan dos frascos")))))
        .hasMessageContaining("recuéntalos");
    inTx(() -> depot.recordCount(actor, institution, countId, second, 3, 0));

    assertThatThrownBy(() -> inTx(() -> depot.closeCount(actor, institution, countId, List.of())))
        .hasMessageContaining("motivo");
    var closed = inTx(() -> depot.closeCount(actor, institution, countId,
        List.of(new CountDecision(first, "UNRECORDED_LOSS", "Faltan dos frascos"))));
    assertThat(closed.status()).isEqualTo("CLOSED");
    assertThat(closed.adjustments()).singleElement().satisfies(m -> {
      assertThat(m.kind()).isEqualTo("ADJUSTMENT_OUT");
      assertThat(m.vials()).isEqualTo(2);
    });
    assertThat(balances(first)).containsExactly(8, 0);
    assertThat(balances(second)).containsExactly(3, 0);
    var again = inTx(() -> depot.closeCount(actor, institution, countId, List.of()));
    assertThat(again.adjustments()).hasSize(1);
  }

  @Test
  void concurrentWriteOffsAndDispatchesNeverOverdrawTheLot() throws Exception {
    UUID lot = lotWithStock(5);
    var pool = Executors.newFixedThreadPool(8);
    var ready = new CountDownLatch(1);
    var tasks = new ArrayList<java.util.concurrent.Future<Boolean>>();
    for (int i = 0; i < 8; i++) {
      boolean dispatch = i % 2 == 0;
      Callable<Boolean> task = () -> {
        ready.await();
        try {
          if (dispatch) {
            inTx(() -> inventory.dispatch(actor, institution, UUID.randomUUID(), UUID.randomUUID(), lot,
                vaccinator, 1, NOW, "Entrega"));
          } else {
            inTx(() -> depot.writeOff(actor, institution, UUID.randomUUID(), lot, "AVAILABLE", 1, "BROKEN",
                "Rotura", null, NOW));
          }
          return true;
        } catch (RuntimeException e) {
          return false;
        }
      };
      tasks.add(pool.submit(task));
    }
    ready.countDown();
    int succeeded = 0;
    for (var task : tasks) if (task.get(30, TimeUnit.SECONDS)) succeeded++;
    pool.shutdown();
    assertThat(succeeded).isEqualTo(5);
    assertThat(balances(lot)).containsExactly(0, 0);
  }

  @Test
  void expiryAlertsIncludeExpiredAndNearLotsWithAnyBalance() {
    UUID far = lotWithStock(3);
    var near = newLot("CERCA", TODAY.plusDays(45));
    inTx(() -> depot.registerIntake(actor, institution, intake(UUID.randomUUID(),
        List.of(new IntakeLine(UUID.randomUUID(), null, near, 2)))));
    var alerts = depot.listExpiryAlerts(actor, institution);
    assertThat(alerts).extracting(DepotService.DepotLot::id).containsExactly(near.id());
    assertThat(alerts.getFirst().expiryLevel()).isEqualTo("WITHIN_60");
    assertThat(alerts.getFirst().daysToExpiry()).isEqualTo(45);
    assertThat(depot.alertDays()).containsExactly(90, 60, 30);
    assertThat(far).isNotNull();
  }

  @Test
  void operationsCannotReachAnotherInstitution() {
    UUID other = UUID.randomUUID();
    db.update("INSERT INTO app.institutions (id, code, name) VALUES (?, ?, 'Otra')",
        other, other.toString().replace("-", ""));
    assertThatThrownBy(() -> depot.listDepotLots(actor, other)).isInstanceOf(ScopeViolationException.class);
    assertThatThrownBy(() -> inTx(() -> depot.registerIntake(actor, other, intake(UUID.randomUUID(),
        List.of(new IntakeLine(UUID.randomUUID(), null, newLot("AJENO", TODAY.plusYears(1)), 1))))))
        .isInstanceOf(ScopeViolationException.class);
  }
}
