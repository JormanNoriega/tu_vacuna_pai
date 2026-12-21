package com.pai.api.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pai.api.attentions.controller.AttentionController;
import com.pai.api.attentions.controller.AttentionRegistrationController;
import com.pai.api.attentions.service.AttentionRegistrationService;
import com.pai.api.synchronization.service.command.RegisterAttentionCommandHandler;
import jakarta.validation.Validation;
import com.pai.api.attentions.repository.AppliedDoseRepository;
import com.pai.api.attentions.repository.AttentionRepository;
import com.pai.api.attentions.service.AttentionMapper;
import com.pai.api.attentions.service.AttentionService;
import com.pai.api.attentions.service.DoseCommandPayloadFactory;
import com.pai.api.attentions.service.PatientScopePolicy;
import com.pai.api.attentions.service.VaccineCatalogPolicy;
import com.pai.api.audit.repository.AuditEventRepository;
import com.pai.api.audit.service.AuditEventMapper;
import com.pai.api.audit.service.AuditService;
import com.pai.api.catalog.service.VaccineFlyweightFactory;
import com.pai.api.identity.entity.InstitutionEntity;
import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.identity.service.DataScope;
import com.pai.api.identity.service.IdentityService;
import com.pai.api.inventory.service.ClinicalLotService;
import com.pai.api.inventory.service.CustodyLedgerService;
import com.pai.api.inventory.service.CustodyWorkflowService;
import com.pai.api.inventory.service.DoseConsumptionService;
import com.pai.api.inventory.service.InventoryReceiptWorkflow;
import com.pai.api.inventory.service.InventoryService;
import com.pai.api.patients.service.PatientMergeRequestService;
import com.pai.api.shared.application.IdempotencyCoordinator;
import com.pai.api.shared.exceptions.GlobalExceptionHandler;
import com.pai.api.shared.json.JsonSerializer;
import com.pai.api.shared.security.PermissionGuard;
import com.pai.api.synchronization.dto.SyncOperation;
import com.pai.api.synchronization.dto.SyncPushRequest;
import com.pai.api.synchronization.repository.ProcessedOperationRepository;
import com.pai.api.synchronization.service.ProcessedOperationsService;
import com.pai.api.synchronization.service.SyncPushService;
import com.pai.api.synchronization.service.command.RegisterDoseCommandHandler;
import com.pai.api.synchronization.service.command.SyncPayloadConverter;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Registro real de la dosis (doc 19) contra PostgreSQL embebido: controlador REST y {@code /sync/push}
 * → {@code AttentionService} → JPA + consumo por JDBC, con las transacciones declaradas en los
 * servicios. El catálogo, los permisos y la identidad son dobles.
 */
class DoseRegistrationPostgresIntegrationTest {
  private static EmbeddedPostgres postgres;
  private static JdbcTemplate db;
  private static EntityManagerFactory emf;
  private static JpaTransactionManager transactions;

  private final UUID institution = UUID.randomUUID();
  private final UUID user = UUID.randomUUID();
  private final UUID vaccine = UUID.randomUUID();
  private final UUID doseOption = UUID.randomUUID();
  private final UUID attention = UUID.randomUUID();
  private final UUID patient = UUID.randomUUID();
  private InventoryService inventory;
  private InventoryReceiptWorkflow receipts;
  private DoseConsumptionService consumption;
  private SyncPushService sync;
  private MockMvc rest;
  private UsernamePasswordAuthenticationToken auth;

  @BeforeAll
  static void start() throws Exception {
    postgres = EmbeddedPostgres.builder().setServerConfig("listen_addresses", "127.0.0.1").start();
    var dataSource = postgres.getPostgresDatabase();
    db = new JdbcTemplate(dataSource);
    for (String role : List.of("anon", "authenticated", "service_role")) db.execute("CREATE ROLE " + role + " NOLOGIN");
    db.execute("CREATE SCHEMA auth");
    db.execute("CREATE TABLE auth.users (id uuid PRIMARY KEY, email text, "
        + "raw_app_meta_data jsonb, created_at timestamptz DEFAULT now())");
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(dataSource);
    factory.setPackagesToScan("com.pai.api.synchronization.entity", "com.pai.api.attentions.entity",
        "com.pai.api.audit.entity");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none"));
    factory.afterPropertiesSet();
    emf = factory.getObject();
    transactions = new JpaTransactionManager(emf);
  }

  @AfterAll
  static void stop() throws Exception {
    if (emf != null) emf.close();
    if (postgres != null) postgres.close();
  }

  /** Aplica las anotaciones {@code @Transactional} reales del servicio, como el contenedor. */
  @SuppressWarnings("unchecked")
  private static <T> T transactional(T target) {
    var proxy = new ProxyFactory(target);
    proxy.setProxyTargetClass(true);
    proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
    return (T) proxy.getProxy();
  }

  @BeforeEach
  void fixture() {
    db.update("INSERT INTO app.institutions (id, code, name) VALUES (?, ?, 'Prueba')",
        institution, institution.toString().replace("-", ""));
    db.update("INSERT INTO auth.users(id) VALUES (?)", user);
    db.update("INSERT INTO app.users(id, email, full_name, institution_id) VALUES (?, ?, 'Vacunadora', ?)",
        user, user + "@test.invalid", institution);
    db.update("INSERT INTO app.user_roles(user_id, role_id) SELECT ?, id FROM app.roles WHERE code = 'VACCINATOR'", user);
    db.update("INSERT INTO app.vaccines(id, name, code, category, max_doses, created_by, updated_by) "
        + "VALUES (?, 'Prueba', ?, 'TEST', 1, ?, ?)", vaccine, vaccine.toString(), user, user);
    db.update("INSERT INTO app.institution_vaccines(institution_id, vaccine_id, is_enabled) VALUES (?, ?, true)",
        institution, vaccine);
    db.update("INSERT INTO app.vaccine_options(id, vaccine_id, field_type, value, display_name, created_by, updated_by) "
        + "VALUES (?, ?, 'dose', '1', 'Única', ?, ?)", doseOption, vaccine, user, user);
    db.update("INSERT INTO app.patients (id, institution_id, document_type, document_number, first_name, last_name, "
        + "birth_date, sex) VALUES (?, ?, 'CC', '1234567', 'Test', 'Test', '2000-01-01', 'MALE')", patient, institution);
    db.update("INSERT INTO app.attentions (id, patient_id, professional_id, institution_id, attention_date) "
        + "VALUES (?, ?, ?, ?, now())", attention, patient, user, institution);

    var organization = mock(InstitutionEntity.class);
    when(organization.getId()).thenReturn(institution);
    var profile = mock(AuthorizedUser.class);
    when(profile.getId()).thenReturn(user);
    when(profile.getInstitution()).thenReturn(organization);
    when(profile.hasPermission(any())).thenReturn(true);
    when(profile.getPermissions()).thenReturn(List.of("INVENTORY_READ", "INVENTORY_WRITE", "ATTENTION_CREATE"));
    var guard = mock(PermissionGuard.class);
    when(guard.require(eq(user), anyString())).thenReturn(profile);
    var identity = mock(IdentityService.class);
    when(identity.resolve(user)).thenReturn(profile);
    var catalog = mock(VaccineCatalogPolicy.class);
    when(catalog.resolve(any())).thenReturn(new VaccineCatalogPolicy.DoseSelection(vaccine,
        new VaccineFlyweightFactory().getFlyweight("TEST", "Prueba", "PAI", false, false), 1L, doseOption, "Única", "1",
        null, null, null, null, null, null, null, null, null, null));

    var scope = new DataScope();
    inventory = transactional(new InventoryService(db, guard, scope));
    receipts = transactional(new InventoryReceiptWorkflow(inventory, new CustodyWorkflowService(db, guard, scope, true),
        new CustodyLedgerService(db, guard, scope, inventory)));
    consumption = transactional(new DoseConsumptionService(db, guard, scope));
    // Igual que application.yml: default-property-inclusion: non_null.
    var mapper = JsonMapper.builder().changeDefaultPropertyInclusion(i ->
        i.withValueInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)).build();
    var json = new JsonSerializer(mapper);
    var repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
    var processed = new ProcessedOperationsService(repositories.getRepository(ProcessedOperationRepository.class), json, db);
    var audit = new AuditService(repositories.getRepository(AuditEventRepository.class), new AuditEventMapper(), json);
    var patients = mock(PatientScopePolicy.class);
    when(patients.existsInInstitution(patient, institution)).thenReturn(true);
    var service = transactional(new AttentionService(repositories.getRepository(AttentionRepository.class),
        repositories.getRepository(AppliedDoseRepository.class), patients, catalog, identity, scope,
        new IdempotencyCoordinator(audit, processed), new AttentionMapper(), new DoseCommandPayloadFactory(mapper),
        new ClinicalLotService(db, identity, scope), consumption,
        new com.pai.api.inventory.service.AttentionCampaignService(db, guard, scope)));
    var registrations = transactional(new AttentionRegistrationService(service,
        new IdempotencyCoordinator(audit, processed), identity, scope,
        Validation.buildDefaultValidatorFactory().getValidator()));
    sync = new SyncPushService(identity, mock(PatientMergeRequestService.class), processed,
        List.of(new RegisterDoseCommandHandler(service, new SyncPayloadConverter(json)),
            new RegisterAttentionCommandHandler(registrations, new SyncPayloadConverter(json))));
    rest = MockMvcBuilders.standaloneSetup(new AttentionController(service),
            new AttentionRegistrationController(registrations))
        .setControllerAdvice(new GlobalExceptionHandler()).build();
    auth = UsernamePasswordAuthenticationToken.authenticated(profile, "", List.of());
  }

  @AfterEach
  void ledgersStillAgree() throws Exception {
    for (String check : List.of("custody_ledger_check", "ledger_balance_check", "consumption_check")) {
      assertThat(db.queryForList(new ClassPathResource("inventory/" + check + ".sql")
          .getContentAsString(StandardCharsets.UTF_8))).as(check).isEmpty();
    }
  }

  // ------------------------------------------------------------------ apoyo

  private UUID custody(int vials, int dosesPerVial, LocalDate expires) {
    UUID lot = UUID.randomUUID(), assignment = UUID.randomUUID();
    inventory.createLotWithEntry(user, institution, lot, vaccine, "Lab", "L-1", expires, dosesPerVial,
        UUID.randomUUID(), vials, Instant.now(), "Ingreso");
    inventory.dispatch(user, institution, UUID.randomUUID(), assignment, lot, user, vials, Instant.now(), "Entrega");
    receipts.receive(user, institution, assignment, UUID.randomUUID(), vials, "");
    return lot;
  }

  private Map<String, Object> body(UUID lot, Instant appliedAt) {
    return new HashMap<>(Map.of("vaccineId", vaccine.toString(), "doseOptionId", doseOption.toString(),
        "lotId", lot.toString(), "lotNumber", "L-1", "applicationDate", appliedAt.toString()));
  }

  private SyncOperation operation(UUID dose, UUID lot, Instant appliedAt) {
    var payload = body(lot, appliedAt);
    payload.put("attentionId", attention.toString());
    // Textos locales que envía el móvil y el servidor descarta.
    payload.put("vaccineName", "Prueba");
    payload.put("doseLabel", "Única");
    return new SyncOperation(dose, "REGISTER_APPLIED_DOSE", dose, payload, List.of());
  }

  private void push(SyncOperation operation) {
    var response = sync.push(user, new SyncPushRequest(List.of(operation)));
    assertThat(response.rejected()).isEmpty();
    assertThat(response.accepted()).containsExactly(operation.operationId());
  }

  private int postDose(UUID operation, UUID lot, Instant appliedAt) throws Exception {
    return rest.perform(post("/api/v1/attentions/{id}/doses", attention).principal(auth)
        .header("Idempotency-Key", operation.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(JsonMapper.builder().build().writeValueAsString(body(lot, appliedAt)))).andReturn().getResponse().getStatus();
  }

  private int held(UUID lot) {
    return db.queryForObject("SELECT held_vials FROM app.inventory_custodies WHERE lot_id = ?", Integer.class, lot);
  }

  private List<String> outcomes() {
    return db.queryForList("SELECT r.outcome || COALESCE(':' || r.reason, '') FROM app.inventory_dose_resolutions r "
        + "JOIN app.applied_doses d ON d.id = r.dose_id WHERE d.attention_id = ?", String.class, attention);
  }

  private long doses() {
    return db.queryForObject("SELECT COUNT(*) FROM app.applied_doses WHERE attention_id = ?", Long.class, attention);
  }

  // ------------------------------------------------------------------ pruebas

  private SyncOperation registration(UUID id, UUID lot, UUID firstDose, UUID secondDose) {
    Instant at = Instant.now();
    return new SyncOperation(id, "REGISTER_ATTENTION", id, Map.of(
        "attention", Map.of("patientId", patient, "attentionDate", at,
            "paiwebRegistered", true),
        "doses", List.of(
            Map.of("id", firstDose, "data", body(lot, at)),
            Map.of("id", secondDose, "data", body(lot, at)))), List.of());
  }

  @Test
  void completeRegistrationIsAtomicAndReplaysWithoutConsumingAgain() {
    UUID lot = custody(3, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    UUID id = UUID.randomUUID();
    var operation = registration(id, lot, UUID.randomUUID(), UUID.randomUUID());
    var repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
    var attentionRepository = repositories.getRepository(AttentionRepository.class);
    var doseRepository = repositories.getRepository(AppliedDoseRepository.class);
    assertThat(attentionRepository.countDistinctPatientsByInstitutionId(institution,
        com.pai.api.attentions.state.AttentionState.COMPLETED)).isZero();
    push(operation);
    push(operation);
    assertThat(db.queryForObject("SELECT status FROM app.attentions WHERE id = ?", String.class, id))
        .isEqualTo("COMPLETED");
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.applied_doses WHERE attention_id = ?", Long.class, id))
        .isEqualTo(2);
    assertThat(held(lot)).isEqualTo(1);
    assertThat(attentionRepository.countDistinctPatientsByInstitutionId(institution,
        com.pai.api.attentions.state.AttentionState.COMPLETED)).isEqualTo(1);
    assertThat(doseRepository.countByInstitutionId(institution,
        com.pai.api.attentions.entity.AppliedDoseEntity.Status.CANCELLED)).isEqualTo(2);
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.processed_operations WHERE institution_id = ?",
        Long.class, institution)).isEqualTo(1);
    // Reutilizar el id para otro contenido se rechaza y conserva el registro.
    var changed = new HashMap<>(operation.payload());
    changed.put("attention", Map.of("patientId", patient, "observations", "cambio"));
    assertThat(sync.push(user, new SyncPushRequest(List.of(new SyncOperation(id,
        "REGISTER_ATTENTION", id, changed, List.of())))).rejected()).hasSize(1);
    assertThat(held(lot)).isEqualTo(1);
  }

  private UUID campaign(String status) {
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO app.inventory_campaigns (id, institution_id, name, location, starts_on, ends_on, status, "
        + "created_by, finished_by, finished_at) VALUES (?, ?, 'Jornada', 'Sede', current_date, current_date, ?, ?, ?, ?)",
        id, institution, status, user, status.equals("FINISHED") ? user : null,
        status.equals("FINISHED") ? java.sql.Timestamp.from(Instant.now()) : null);
    return id;
  }

  @SuppressWarnings("unchecked")
  private static SyncOperation withCampaign(SyncOperation operation, UUID campaign, UUID place) {
    var payload = new HashMap<>(operation.payload());
    var data = new HashMap<>((Map<String, Object>) payload.get("attention"));
    data.put("campaignId", campaign.toString());
    if (place != null) data.put("campaignPlaceId", place.toString());
    payload.put("attention", data);
    return new SyncOperation(operation.operationId(), operation.commandType(), operation.aggregateId(), payload, List.of());
  }

  @Test
  void theCampaignNeverRejectsAnAttentionNorChangesItsConsumption() {
    UUID lot = custody(8, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    UUID finished = campaign("FINISHED"), unknown = UUID.randomUUID();
    UUID late = UUID.randomUUID(), lost = UUID.randomUUID(), wrongPlace = UUID.randomUUID();
    var operations = List.of(
        withCampaign(registration(late, lot, UUID.randomUUID(), UUID.randomUUID()), finished, null),
        withCampaign(registration(lost, lot, UUID.randomUUID(), UUID.randomUUID()), unknown, UUID.randomUUID()),
        withCampaign(registration(wrongPlace, lot, UUID.randomUUID(), UUID.randomUUID()), finished, UUID.randomUUID()));
    for (var operation : operations) {
      push(operation);
      push(operation);
    }
    assertThat(held(lot)).isEqualTo(2);
    assertThat(campaignOf(late)).isEqualTo(finished);
    assertThat(campaignOf(lost)).isNull();
    assertThat(campaignOf(wrongPlace)).isEqualTo(finished);
    assertThat(db.queryForList("SELECT attention_id FROM app.attention_campaign_changes WHERE institution_id = ? "
        + "AND kind = 'UNRESOLVED'", UUID.class, institution)).containsExactlyInAnyOrder(lost, wrongPlace);
  }

  private UUID campaignOf(UUID attentionId) {
    return db.queryForObject("SELECT campaign_id FROM app.attentions WHERE id = ?", UUID.class, attentionId);
  }

  @Test
  void restReturnsTheCampaignAndCancellingKeepsACorrection() throws Exception {
    UUID lot = custody(3, 1, LocalDate.now().plusYears(1));
    UUID first = campaign("ACTIVE"), second = campaign("ACTIVE"), id = UUID.randomUUID();
    var operation = withCampaign(registration(id, lot, UUID.randomUUID(), UUID.randomUUID()), first, null);
    rest.perform(post("/api/v1/attentions/{id}/registration", id).principal(auth)
            .header("Idempotency-Key", id.toString()).contentType(MediaType.APPLICATION_JSON)
            .content(JsonMapper.builder().build().writeValueAsString(operation.payload())))
        .andExpect(status().isCreated())
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.campaignId")
            .value(first.toString()));
    // La entidad no reescribe la jornada: una anulación posterior conserva la corrección administrativa.
    db.update("UPDATE app.attentions SET campaign_id = ? WHERE id = ?", second, id);
    rest.perform(post("/api/v1/attentions/{id}/cancel", id).principal(auth)
        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Error\"}")).andExpect(status().isOk());
    assertThat(campaignOf(id)).isEqualTo(second);
  }

  @Test
  void failureOfSecondDoseRollsBackTheWholeRegistrationIncludingInventory() {
    UUID lot = custody(3, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    UUID id = UUID.randomUUID(), second = UUID.randomUUID();
    var operation = registration(id, lot, UUID.randomUUID(), second);
    db.execute("CREATE FUNCTION app.test_registration_fail() RETURNS trigger LANGUAGE plpgsql AS $$ "
        + "BEGIN RAISE EXCEPTION 'second dose failure'; END; $$");
    db.execute("CREATE TRIGGER trg_registration_fail BEFORE INSERT ON app.inventory_dose_resolutions "
        + "FOR EACH ROW WHEN (NEW.dose_id = '" + second + "'::uuid) EXECUTE FUNCTION app.test_registration_fail()");
    try {
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> push(operation))
          .hasStackTraceContaining("second dose failure");
    } finally {
      db.execute("DROP TRIGGER trg_registration_fail ON app.inventory_dose_resolutions");
      db.execute("DROP FUNCTION app.test_registration_fail()");
    }
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.attentions WHERE id = ?", Long.class, id)).isZero();
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.applied_doses WHERE attention_id = ?", Long.class, id)).isZero();
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.processed_operations WHERE operation_id = ?", Long.class, id))
        .isZero();
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.audit_events WHERE resource_id = ?", Long.class, id)).isZero();
    assertThat(held(lot)).isEqualTo(3);
    push(operation);
    assertThat(held(lot)).isEqualTo(1);
  }

  @Test
  void registrationRejectsEmptyDosesBeforeCreatingAnAttention() {
    UUID id = UUID.randomUUID();
    var operation = new SyncOperation(id, "REGISTER_ATTENTION", id,
        Map.of("attention", Map.of("patientId", patient), "doses", List.of()), List.of());
    assertThat(sync.push(user, new SyncPushRequest(List.of(operation))).rejected()).hasSize(1);
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.attentions WHERE id = ?", Long.class, id)).isZero();
  }

  @Test
  void restRegistersTheWholeAttentionAndReplaysItsResponse() throws Exception {
    UUID lot = custody(3, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    UUID id = UUID.randomUUID();
    var operation = registration(id, lot, UUID.randomUUID(), UUID.randomUUID());
    String content = JsonMapper.builder().build().writeValueAsString(operation.payload());
    for (int attempt = 0; attempt < 2; attempt++) {
      rest.perform(post("/api/v1/attentions/{id}/registration", id).principal(auth)
          .header("Idempotency-Key", id.toString()).contentType(MediaType.APPLICATION_JSON)
          .content(content)).andExpect(status().isCreated());
    }
    assertThat(held(lot)).isEqualTo(1);
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.applied_doses WHERE attention_id = ?", Long.class, id))
        .isEqualTo(2);
  }

  @Test
  void restRegistrationConsumesOnceEvenWhenRetried() throws Exception {
    UUID lot = custody(3, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    UUID operation = UUID.randomUUID();
    Instant at = Instant.now();
    assertThat(postDose(operation, lot, at)).isEqualTo(201);
    assertThat(postDose(operation, lot, at)).isEqualTo(201);
    assertThat(doses()).isEqualTo(1);
    assertThat(outcomes()).containsExactly("CONSUMED");
    assertThat(held(lot)).isEqualTo(2);
    assertThat(db.queryForObject("SELECT inventory_lot_id FROM app.applied_doses WHERE attention_id = ?",
        UUID.class, attention)).isEqualTo(lot);
  }

  @Test
  void syncedDoseConsumesOnceEvenWhenTheOutboxResendsIt() {
    UUID lot = custody(3, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    var operation = operation(UUID.randomUUID(), lot, Instant.now());
    push(operation);
    push(operation);
    assertThat(doses()).isEqualTo(1);
    assertThat(outcomes()).containsExactly("CONSUMED");
    assertThat(held(lot)).isEqualTo(2);
  }

  @Test
  void syncedDoseWithAnExpiredLotIsAcceptedAsACriticalIncident() {
    UUID lot = custody(2, 1, LocalDate.now().plusDays(1));
    consumption.activate(user, institution, null);
    db.update("UPDATE app.inventory_lots SET expires_on = current_date - 5 WHERE id = ?", lot);
    push(operation(UUID.randomUUID(), lot, Instant.now()));
    assertThat(outcomes()).containsExactly("INCIDENT:EXPIRED_LOT");
    assertThat(held(lot)).isEqualTo(2);
  }

  @Test
  void syncedMultidoseIsPendingWithoutDiscount() {
    UUID lot = custody(2, 10, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    push(operation(UUID.randomUUID(), lot, Instant.now()));
    assertThat(outcomes()).containsExactly("MULTIDOSE_PENDING");
    assertThat(held(lot)).isEqualTo(2);
  }

  @Test
  void aLogisticFailureRollsBackDoseAuditAndIdempotencySoTheRetryWorks() throws Exception {
    UUID lot = custody(2, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    UUID operation = UUID.randomUUID();
    Instant at = Instant.now();
    db.execute("CREATE FUNCTION app.test_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fallo'; END; $$");
    db.execute("CREATE TRIGGER trg_test_fail BEFORE INSERT ON app.inventory_dose_resolutions "
        + "FOR EACH ROW EXECUTE FUNCTION app.test_fail()");
    try {
      try {
        assertThat(postDose(operation, lot, at)).isGreaterThanOrEqualTo(400);
      } catch (jakarta.servlet.ServletException unhandled) {
        assertThat(unhandled).hasStackTraceContaining("fallo");
      }
    } finally {
      db.execute("DROP TRIGGER trg_test_fail ON app.inventory_dose_resolutions");
      db.execute("DROP FUNCTION app.test_fail()");
    }
    assertThat(doses()).isZero();
    assertThat(held(lot)).isEqualTo(2);
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.processed_operations WHERE operation_id = ?",
        Long.class, operation)).isZero();
    assertThat(db.queryForObject("SELECT COUNT(*) FROM app.audit_events WHERE client_operation_id = ?",
        Long.class, operation)).isZero();
    assertThat(postDose(operation, lot, at)).isEqualTo(201);
    assertThat(held(lot)).isEqualTo(1);
  }

  @Test
  void cancellingTheWholeAttentionSendsItsConsumptionToReview() throws Exception {
    UUID lot = custody(2, 1, LocalDate.now().plusYears(1));
    consumption.activate(user, institution, null);
    postDose(UUID.randomUUID(), lot, Instant.now());
    rest.perform(post("/api/v1/attentions/{id}/cancel", attention).principal(auth)
        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Error de registro\"}")).andExpect(status().isOk());
    assertThat(held(lot)).isEqualTo(1);
    var inbox = consumption.reconciliation(user, institution, "pending", null);
    assertThat(inbox).singleElement().satisfies(r -> {
      assertThat(r.state()).isEqualTo("CANCELLED_REVIEW");
      assertThat(r.doseCancelled()).isTrue();
    });
    consumption.act(user, institution, UUID.randomUUID(), inbox.getFirst().doseId(), "REVERSE", "El frasco sigue cerrado");
    assertThat(held(lot)).isEqualTo(2);
    assertThat(consumption.reconciliation(user, institution, "pending", null)).isEmpty();
  }
}
