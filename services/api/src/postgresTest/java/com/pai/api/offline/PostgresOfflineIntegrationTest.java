package com.pai.api.offline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.pai.api.attentions.dto.RegisterDoseRequest;
import com.pai.api.identity.entity.InstitutionEntity;
import com.pai.api.identity.service.*;
import com.pai.api.inventory.service.*;
import com.pai.api.shared.security.PermissionGuard;
import com.pai.api.shared.application.IdempotencyCoordinator;
import com.pai.api.shared.json.JsonSerializer;
import com.pai.api.synchronization.service.ProcessedOperationsService;
import com.pai.api.synchronization.repository.ProcessedOperationRepository;
import com.pai.api.audit.AuditAction;
import com.pai.api.audit.AuditResourceType;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL efímero real. Nunca lee application.properties ni credenciales externas. */
class PostgresOfflineIntegrationTest {
  private static EmbeddedPostgres postgres;
  private static JdbcTemplate db;
  private static Flyway flyway;
  private static EntityManagerFactory emf;
  private static TransactionTemplate tx;
  private static ProcessedOperationsService processed;
  private UUID institution, actor, vaccine;
  private ClinicalLotService clinical;
  private InventoryService inventory;
  private ClinicalLotResolutionService resolution;
  private PermissionGuard guard;
  private static final LocalDate EXPIRY = LocalDate.of(2030, 1, 1);

  @BeforeAll
  static void start() throws Exception {
    postgres = EmbeddedPostgres.builder()
        .setServerConfig("listen_addresses", "127.0.0.1")
        .setServerConfig("max_connections", "20")
        .start();
    var dataSource = postgres.getPostgresDatabase();
    db = new JdbcTemplate(dataSource);
    // Contrato mínimo de Supabase Auth requerido por las migraciones de app.
    db.execute("CREATE ROLE anon NOLOGIN");
    db.execute("CREATE ROLE authenticated NOLOGIN");
    db.execute("CREATE ROLE service_role NOLOGIN");
    db.execute("CREATE SCHEMA auth");
    db.execute("CREATE TABLE auth.users (id uuid PRIMARY KEY, email text, "
        + "raw_app_meta_data jsonb, created_at timestamptz DEFAULT now())");
    flyway = Flyway.configure().dataSource(dataSource)
        .locations("classpath:db/migration").load();
    flyway.migrate();
    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(dataSource);
    factory.setPackagesToScan("com.pai.api.synchronization.entity", "com.pai.api.attentions.entity");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none"));
    factory.afterPropertiesSet();
    emf = factory.getObject();
    tx = new TransactionTemplate(new JpaTransactionManager(emf));
    tx.setTimeout(10);
    var repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
    processed = new ProcessedOperationsService(
        repositories.getRepository(ProcessedOperationRepository.class),
        new JsonSerializer(JsonMapper.builder().build()), db);
    db.execute("CREATE TABLE public.test_effects (id uuid PRIMARY KEY, kind text NOT NULL)");
  }

  @AfterAll
  static void stop() throws Exception {
    if (emf != null) emf.close();
    if (postgres != null) postgres.close();
  }

  @BeforeEach
  void fixture() {
    institution = UUID.randomUUID();
    actor = UUID.randomUUID();
    vaccine = UUID.randomUUID();
    db.update("INSERT INTO app.institutions (id, code, name) VALUES (?, ?, 'Prueba')",
        institution, institution.toString().replace("-", ""));
    db.update("INSERT INTO auth.users(id) VALUES (?)", actor);
    db.update("INSERT INTO app.users(id, email, full_name, institution_id) VALUES (?, ?, 'Prueba', ?)",
        actor, actor + "@test.invalid", institution);
    db.update("INSERT INTO app.vaccines(id, name, code, category, max_doses, created_by, updated_by) "
        + "VALUES (?, 'Prueba', ?, 'TEST', 1, ?, ?)", vaccine, vaccine.toString(), actor, actor);
    var profile = mock(AuthorizedUser.class);
    var institutionProfile = mock(InstitutionEntity.class);
    when(institutionProfile.getId()).thenReturn(institution);
    when(profile.getInstitution()).thenReturn(institutionProfile);
    when(profile.getPermissions()).thenReturn(List.of("INVENTORY_WRITE", "INVENTORY_READ"));
    var identity = mock(IdentityService.class);
    when(identity.resolve(actor)).thenReturn(profile);
    guard = mock(PermissionGuard.class);
    when(guard.require(eq(actor), anyString())).thenReturn(profile);
    var scope = new DataScope();
    clinical = new ClinicalLotService(db, identity, scope);
    inventory = new InventoryService(db, guard, scope);
    resolution = new ClinicalLotResolutionService(db, guard, scope);
  }

  @Test
  void allMigrationsApplyAndValidateWithoutPendingChanges() {
    flyway.validate();
    assertThat(flyway.info().pending()).isEmpty();
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("41");
    assertThat(flyway.migrate().migrationsExecuted).isZero();
    assertThat(db.queryForObject("SELECT relrowsecurity FROM pg_class "
        + "WHERE oid = 'app.clinical_provisional_lots'::regclass", Boolean.class)).isTrue();
  }

  private RegisterDoseRequest request(UUID declaration, String manufacturer) {
    return new RegisterDoseRequest(vaccine, UUID.randomUUID(), null,
        Instant.parse("2026-01-01T12:00:00Z"), null, "LOT-1",
        null, null, null, null, null, null, null, null,
        new RegisterDoseRequest.ProvisionalLot(declaration, "LOT-1", manufacturer, EXPIRY));
  }

  private UUID createLot() {
    return createLot("Maker");
  }

  private UUID createLot(String manufacturer) {
    UUID lot = UUID.randomUUID();
    return tx.execute(s -> inventory.createLot(actor, institution, lot, vaccine,
        manufacturer, "LOT-1", EXPIRY, 10));
  }

  private UUID declare(UUID declaration) {
    return tx.execute(s -> clinical.resolve(actor, institution, request(declaration, "Maker")));
  }

  private UUID resolved(UUID declaration) {
    return db.queryForObject("SELECT resolved_lot_id FROM app.clinical_provisional_lots WHERE id = ?",
        UUID.class, declaration);
  }

  private void noStockChanges() {
    assertThat(db.queryForObject("SELECT count(*) FROM app.inventory_movements WHERE institution_id = ?",
        Integer.class, institution)).isZero();
    assertThat(db.queryForObject("SELECT coalesce(sum(available_vials), 0) FROM app.inventory_lots "
        + "WHERE institution_id = ?", Integer.class, institution)).isZero();
  }

  @Test
  void declarationFirstAndInventoryFirstBothReconcileWithoutStock() {
    UUID first = UUID.randomUUID();
    assertThat(declare(first)).isEqualTo(first);
    UUID lot = createLot();
    assertThat(resolved(first)).isEqualTo(lot);
    UUID second = UUID.randomUUID();
    assertThat(declare(second)).isEqualTo(lot);
    assertThat(resolved(second)).isEqualTo(lot);
    noStockChanges();
  }

  @Test
  void declarationCannotReuseIdentityWithDifferentEvidence() {
    UUID declaration = UUID.randomUUID();
    declare(declaration);
    assertThatThrownBy(() -> tx.execute(s ->
        clinical.resolve(actor, institution, request(declaration, "Other"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(db.queryForObject("SELECT manufacturer FROM app.clinical_provisional_lots WHERE id = ?",
        String.class, declaration)).isEqualTo("Maker");
  }

  @Test
  void concurrentDeclarationAndInventoryCreationDoNotMissReconciliation() throws Exception {
    UUID declaration = UUID.randomUUID();
    var results = concurrently(() -> declare(declaration), this::createLot);
    assertThat(resolved(declaration)).isEqualTo(results.get(1));
    noStockChanges();
  }

  @Test
  void concurrentDeclarationRetriesCreateOnlyOneDeclaration() throws Exception {
    UUID declaration = UUID.randomUUID();
    concurrently(() -> declare(declaration), () -> declare(declaration));
    assertThat(db.queryForObject("SELECT count(*) FROM app.clinical_provisional_lots WHERE id = ?",
        Integer.class, declaration)).isEqualTo(1);
  }

  @Test
  void ambiguousLotRequiresExplicitAuditedDecisionAndReplayIsStable() {
    UUID first = createLot("Maker A");
    UUID second = createLot("Maker B");
    UUID declaration = UUID.randomUUID();
    assertThat(declare(declaration)).isEqualTo(declaration);
    assertThat(resolved(declaration)).isNull();
    UUID operation = UUID.randomUUID();
    for (int i = 0; i < 2; i++) {
      assertThat(tx.<UUID>execute(s -> resolution.resolve(actor, institution, declaration,
          operation, second, "Etiqueta física verificada"))).isEqualTo(second);
    }
    assertThat(resolved(declaration)).isEqualTo(second);
    assertThat(db.queryForObject("SELECT count(*) FROM app.clinical_lot_resolutions "
        + "WHERE provisional_lot_id = ?", Integer.class, declaration)).isEqualTo(1);
    assertThatThrownBy(() -> tx.execute(s -> resolution.resolve(actor, institution,
        declaration, operation, first, "Etiqueta física verificada")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> db.update("DELETE FROM app.clinical_lot_resolutions "
        + "WHERE operation_id = ?", operation)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    noStockChanges();
  }

  @Test
  void manualResolutionRejectsForeignInstitutionAndMismatchedLot() {
    UUID declaration = UUID.randomUUID();
    declare(declaration);
    UUID wrong = UUID.randomUUID();
    tx.executeWithoutResult(s -> inventory.createLot(actor, institution, wrong, vaccine,
        "Other", "DIFFERENT", EXPIRY, 10));
    assertThatThrownBy(() -> tx.execute(s -> resolution.resolve(actor, institution,
        declaration, UUID.randomUUID(), wrong, "Revisión"))).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> tx.execute(s -> resolution.resolve(actor, UUID.randomUUID(),
        declaration, UUID.randomUUID(), wrong, "Revisión")))
        .isInstanceOf(com.pai.api.shared.exceptions.ScopeViolationException.class);
    assertThat(resolved(declaration)).isNull();
  }

  @Test
  void concurrentOperationRetriesShareCanonicalUuidLockAndWriteOnce() throws Exception {
    UUID operation = UUID.randomUUID();
    UUID aggregate = UUID.randomUUID();
    AtomicInteger bodies = new AtomicInteger();
    var coordinator = new IdempotencyCoordinator(record -> db.update(
        "INSERT INTO public.test_effects VALUES (?, 'AUDIT')", aggregate), processed);
    java.util.function.Function<String, Map> execute = id -> tx.execute(s ->
        coordinator.execute(id, "TEST", Map.class,
            () -> new IdempotencyCoordinator.AuditContext(actor, institution,
                AuditAction.DOSE_REGISTERED, AuditResourceType.APPLIED_DOSE),
            () -> Map.of("dose", aggregate.toString()),
            () -> {
              bodies.incrementAndGet();
              return new IdempotencyCoordinator.WriteResult<>(aggregate, Map.of("id", aggregate.toString()));
            }));
    var results = concurrently(() -> execute.apply(operation.toString()),
        () -> execute.apply(" " + operation.toString().toUpperCase(Locale.ROOT) + " "));
    assertThat(results.get(0)).isEqualTo(results.get(1));
    assertThat(bodies.get()).isEqualTo(1);
    assertThat(db.queryForObject("SELECT count(*) FROM app.processed_operations WHERE operation_id = ?",
        Integer.class, operation)).isEqualTo(1);
    assertThatThrownBy(() -> tx.executeWithoutResult(s -> processed.validateReplay(
        operation.toString(), "TEST", institution, Map.of("dose", "changed"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> tx.executeWithoutResult(s -> processed.validateIdentity(
        operation.toString(), "TEST", aggregate, UUID.randomUUID())))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private <T> List<T> concurrently(Callable<T> first, Callable<T> second) throws Exception {
    try (var executor = Executors.newFixedThreadPool(2)) {
      var barrier = new CyclicBarrier(2);
      var one = executor.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return first.call(); });
      var two = executor.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return second.call(); });
      return Arrays.asList(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
    }
  }
}
