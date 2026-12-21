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
import com.pai.api.inventory.service.AttentionCampaignService;
import com.pai.api.inventory.service.CampaignPlanService;
import com.pai.api.inventory.service.CampaignPlanService.Plan;
import com.pai.api.inventory.service.CampaignProgressService;
import com.pai.api.inventory.service.CampaignProgressService.Detail;
import com.pai.api.inventory.service.CampaignProgressService.Member;
import com.pai.api.inventory.service.CampaignService;
import com.pai.api.inventory.service.CustodyLedgerService;
import com.pai.api.inventory.service.CustodyWorkflowService;
import com.pai.api.inventory.service.DoseConsumptionService;
import com.pai.api.inventory.service.InventoryReceiptWorkflow;
import com.pai.api.inventory.service.InventoryService;
import com.pai.api.inventory.service.LiquidationService;
import com.pai.api.inventory.service.PlaceService;
import com.pai.api.shared.security.PermissionGuard;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Etapa 5 (doc 21) contra PostgreSQL real: lugares, equipo, progreso, avisos, cuentas y correcciones. */
class CampaignPostgresIntegrationTest {
  private static final ZoneId BOGOTA = ZoneId.of("America/Bogota");
  private static EmbeddedPostgres postgres;
  private static JdbcTemplate db;
  private static TransactionTemplate tx;

  private final LocalDate today = LocalDate.now(BOGOTA);
  private UUID institution;
  private UUID admin;
  private UUID ana;
  private UUID luis;
  private UUID vaccine;
  private UUID municipality;
  private InventoryService inventory;
  private InventoryReceiptWorkflow receipts;
  private DoseConsumptionService consumption;
  private LiquidationService liquidations;
  private CampaignService campaigns;
  private PlaceService places;
  private CampaignPlanService plans;
  private CampaignProgressService progress;
  private AttentionCampaignService links;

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
    tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
  }

  @AfterAll
  static void stop() throws Exception {
    if (postgres != null) postgres.close();
  }

  @BeforeEach
  void fixture() {
    institution = institution();
    admin = user(institution, "Admin");
    ana = user(institution, "Ana");
    luis = user(institution, "Luis");
    vaccine = UUID.randomUUID();
    db.update("INSERT INTO app.vaccines(id, name, code, category, max_doses, created_by, updated_by) "
        + "VALUES (?, 'Prueba', ?, 'TEST', 1, ?, ?)", vaccine, vaccine.toString(), admin, admin);
    db.update("INSERT INTO app.institution_vaccines(institution_id, vaccine_id, is_enabled) VALUES (?, ?, true)",
        institution, vaccine);
    municipality = municipality("Montería");
    var guard = mock(PermissionGuard.class);
    var profile = profile(institution);
    for (UUID user : List.of(admin, ana, luis)) when(guard.require(eq(user), anyString())).thenReturn(profile);
    var scope = new DataScope();
    inventory = new InventoryService(db, guard, scope);
    receipts = new InventoryReceiptWorkflow(inventory, new CustodyWorkflowService(db, guard, scope, true),
        new CustodyLedgerService(db, guard, scope, inventory));
    consumption = new DoseConsumptionService(db, guard, scope);
    liquidations = new LiquidationService(db, guard, scope);
    campaigns = new CampaignService(db, guard, scope);
    places = new PlaceService(db, guard, scope);
    plans = new CampaignPlanService(db, guard, scope);
    progress = new CampaignProgressService(db, guard, scope);
    links = new AttentionCampaignService(db, guard, scope);
  }

  // ------------------------------------------------------------------ apoyo

  private static AuthorizedUser profile(UUID institution) {
    var profile = mock(AuthorizedUser.class);
    var organization = mock(InstitutionEntity.class);
    when(organization.getId()).thenReturn(institution);
    when(profile.getInstitution()).thenReturn(organization);
    when(profile.getPermissions()).thenReturn(List.of("INVENTORY_READ", "INVENTORY_WRITE", "ATTENTION_CREATE"));
    return profile;
  }

  private static UUID institution() {
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO app.institutions (id, code, name) VALUES (?, ?, 'Prueba')", id, id.toString().replace("-", ""));
    return id;
  }

  private static UUID user(UUID institution, String name) {
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO auth.users(id) VALUES (?)", id);
    db.update("INSERT INTO app.users(id, email, full_name, institution_id) VALUES (?, ?, ?, ?)", id, id + "@test.invalid",
        name, institution);
    db.update("INSERT INTO app.user_roles(user_id, role_id) SELECT ?, id FROM app.roles WHERE code = 'VACCINATOR'", id);
    return id;
  }

  private static UUID municipality(String name) {
    UUID country = UUID.randomUUID(), department = UUID.randomUUID(), id = UUID.randomUUID();
    db.update("INSERT INTO app.geo_countries(id, code, name) VALUES (?, ?, 'País')", country, country.toString());
    db.update("INSERT INTO app.geo_departments(id, country_id, code, name) VALUES (?, ?, ?, 'Córdoba')", department, country,
        department.toString());
    db.update("INSERT INTO app.geo_municipalities(id, department_id, code, name) VALUES (?, ?, ?, ?)", id, department,
        id.toString(), name);
    return id;
  }

  private static <T> T inTx(Supplier<T> work) {
    return tx.execute(status -> work.get());
  }

  private static void run(Runnable work) {
    tx.executeWithoutResult(status -> work.run());
  }

  private UUID place(String name) {
    UUID id = UUID.randomUUID();
    run(() -> places.save(admin, institution, id, data("VEREDA", name)));
    return id;
  }

  private PlaceService.Data data(String kind, String name) {
    return new PlaceService.Data(municipality, kind, name, null, null, null, true);
  }

  private UUID campaign(UUID... placeIds) {
    UUID id = UUID.randomUUID();
    save(id, today.minusDays(1), today.plusDays(1), placeIds);
    return id;
  }

  private void save(UUID id, LocalDate from, LocalDate to, UUID... placeIds) {
    run(() -> plans.save(admin, institution, id, new Plan("Jornada", placeIds.length == 0 ? "Sede" : null, from, to, null,
        List.of(placeIds))));
  }

  private void assign(UUID campaign, UUID vaccinator, UUID... placeIds) {
    run(() -> plans.assign(admin, institution, campaign, vaccinator, List.of(placeIds)));
  }

  private UUID patient() {
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO app.patients (id, institution_id, document_type, document_number, first_name, last_name, "
        + "birth_date, sex) VALUES (?, ?, 'CC', ?, 'Test', 'Test', '2000-01-01', 'MALE')", id, institution,
        id.toString().substring(0, 12));
    return id;
  }

  private UUID attention(UUID campaign, UUID place, UUID vaccinator, UUID patient, Instant at, int doses) {
    return attention(campaign, place, vaccinator, patient, at, doses, null);
  }

  /** Atención finalizada con sus dosis y su efecto logístico, como el registro real. */
  private UUID attention(UUID campaign, UUID place, UUID vaccinator, UUID patient, Instant at, int doses, UUID lot) {
    UUID id = UUID.randomUUID();
    run(() -> {
      var link = links.resolve(institution, campaign, place);
      db.update("INSERT INTO app.attentions (id, patient_id, professional_id, institution_id, attention_date, status, "
          + "campaign_id, campaign_place_id, created_at) VALUES (?, ?, ?, ?, ?, 'COMPLETED', ?, ?, clock_timestamp())", id,
          patient, vaccinator, institution, Timestamp.from(at), link.campaignId(), link.placeId());
      if (link.unresolved()) links.recordUnresolved(vaccinator, institution, id, link, campaign, place);
      for (int i = 0; i < doses; i++) {
        UUID dose = UUID.randomUUID();
        db.update("INSERT INTO app.applied_doses (id, attention_id, vaccine_id, lot_id, lot_number, application_date, "
            + "vaccine_name_snapshot, vaccine_code_snapshot, dose_label_snapshot, catalog_version, inventory_lot_id, "
            + "created_at) VALUES (?, ?, ?, ?, 'L', ?, 'Prueba', 'TEST', 'Única', 1, ?, clock_timestamp())", dose, id, vaccine,
            lot, Timestamp.from(at), lot);
        if (lot != null) consumption.settle(vaccinator, new RegisteredDose(dose, institution, vaccinator, vaccine, at,
            new LotReference(lot, lot, null, false), null));
      }
    });
    return id;
  }

  private UUID deliver(UUID campaign, UUID vaccinator, int vials, boolean receive) {
    UUID lot = UUID.randomUUID();
    run(() -> inventory.createLotWithEntry(admin, institution, lot, vaccine, "Laboratorio", "L-" + lot, today.plusYears(1), 1,
        UUID.randomUUID(), vials, Instant.now(), "Ingreso"));
    UUID assignment = UUID.randomUUID();
    run(() -> inventory.dispatch(admin, institution, UUID.randomUUID(), assignment, lot, vaccinator, vials, Instant.now(),
        "Entrega", campaign));
    if (receive) run(() -> receipts.receive(vaccinator, institution, assignment, UUID.randomUUID(), vials, ""));
    return lot;
  }

  /** Cuenta exactamente lo que dice el libro y cierra. */
  private void liquidate(UUID campaign, UUID vaccinator) {
    UUID id = UUID.randomUUID();
    var lines = db.query("SELECT id, held_vials FROM app.inventory_custodies WHERE institution_id = ? AND vaccinator_id = ?",
        (rs, n) -> new LiquidationService.CountedLine(rs.getObject(1, UUID.class), rs.getInt(2), 0, 0, 0, 0), institution,
        vaccinator);
    run(() -> liquidations.countMine(vaccinator, institution, id, campaign, null, lines));
    run(() -> liquidations.close(admin, institution, id, null, List.of()));
  }

  private Detail detail(UUID campaign) {
    return inTx(() -> progress.detail(admin, institution, campaign));
  }

  private Member member(UUID campaign, UUID vaccinator) {
    return detail(campaign).team().stream().filter(m -> m.vaccinatorId().equals(vaccinator)).findFirst().orElseThrow();
  }

  private List<String> notices(UUID campaign) {
    return detail(campaign).notices().stream().map(CampaignProgressService.Notice::kind).toList();
  }

  // ------------------------------------------------------------------ lugares

  @Test
  void aPlaceIsNotRepeatedByAccentsCaseOrSpacing() {
    UUID id = place("El  Salado");
    assertThat(inTx(() -> places.list(admin, institution))).singleElement().satisfies(p -> {
      assertThat(p.name()).isEqualTo("El Salado");
      assertThat(p.municipalityName()).isEqualTo("Montería");
      assertThat(p.used()).isFalse();
    });
    assertThatThrownBy(() -> place("él SALADO")).hasMessageContaining("Ya existe");
    run(() -> places.save(admin, institution, UUID.randomUUID(), data("BARRIO", "El Salado")));
    run(() -> places.save(admin, institution, id, new PlaceService.Data(municipality, "VEREDA", "El Salado", "23001", 8.7,
        -75.8, false)));
    assertThat(inTx(() -> places.list(admin, institution)).getLast()).satisfies(p -> {
      assertThat(p.active()).isFalse();
      assertThat(p.latitude()).isEqualTo(8.7);
    });
    assertThatThrownBy(() -> run(() -> places.save(admin, institution, id, new PlaceService.Data(municipality, "VEREDA", "X",
        null, 8.7, null, true)))).hasMessageContaining("latitud y longitud");
    assertThatThrownBy(() -> campaign(id)).hasMessageContaining("desactivado");
  }

  @Test
  void aUsedPlaceKeepsItsMunicipality() {
    UUID place = place("Uno");
    campaign(place);
    UUID other = municipality("Lorica");
    assertThatThrownBy(() -> run(() -> places.save(admin, institution, place, new PlaceService.Data(other, "VEREDA", "Uno",
        null, null, null, true)))).hasMessageContaining("ya se usó");
  }

  // ------------------------------------------------------------------ preparación

  @Test
  void savingTwiceDoesNotDuplicateAndDerivesTheLocation() {
    UUID a = place("A"), b = place("B"), campaign = UUID.randomUUID();
    save(campaign, today, today, a, b);
    save(campaign, today, today, a, b);
    assertThat(detail(campaign)).satisfies(d -> {
      assertThat(d.location()).isEqualTo("A, B");
      assertThat(d.places()).hasSize(2);
      assertThat(d.accounts()).isEqualTo("OPEN");
    });
    assertThatThrownBy(() -> run(() -> plans.save(admin, institution, UUID.randomUUID(),
        new Plan("X", " ", today, today, null, List.of())))).hasMessageContaining("Elige al menos un lugar");
  }

  @Test
  void aPlaceWithAttentionsStaysAndRemovingOneClearsItsCoverage() {
    UUID a = place("A"), b = place("B"), campaign = campaign(a, b);
    assign(campaign, ana, a, b);
    attention(campaign, a, ana, patient(), Instant.now(), 1);
    assertThatThrownBy(() -> save(campaign, today, today, b)).hasMessageContaining("ya tiene atenciones");
    save(campaign, today, today, a);
    assertThat(member(campaign, ana).placeIds()).containsExactly(a);
  }

  @Test
  void onlyAnUnusedParticipantCanBeRemoved() {
    UUID campaign = campaign();
    assign(campaign, ana);
    assign(campaign, luis);
    assertThat(member(campaign, luis).removable()).isTrue();
    deliver(campaign, ana, 2, false);
    assertThat(member(campaign, ana).removable()).isFalse();
    assertThatThrownBy(() -> run(() -> plans.remove(admin, institution, campaign, ana))).hasMessageContaining("permanece");
    run(() -> plans.remove(admin, institution, campaign, luis));
    assertThat(detail(campaign).team()).extracting(Member::vaccinatorId).containsExactly(ana);
    run(() -> campaigns.finish(admin, institution, campaign));
    assertThatThrownBy(() -> assign(campaign, luis)).hasMessageContaining("finalizo");
    assertThatThrownBy(() -> save(campaign, today, today)).hasMessageContaining("finalizo");
  }

  // ------------------------------------------------------------------ progreso

  @Test
  void progressCountsCompletedAttentionsAndKeepsVialsApart() {
    UUID a = place("A"), campaign = campaign(a), patient = patient();
    assign(campaign, ana, a);
    UUID lot = deliver(campaign, ana, 5, true);
    assertThat(detail(campaign).totals().consumedVials()).as("sin activar no es cero").isNull();
    run(() -> consumption.activate(admin, institution, null));
    attention(campaign, a, ana, patient, Instant.now(), 2, lot);
    attention(campaign, null, ana, patient, Instant.now(), 1, lot);
    UUID cancelled = attention(campaign, a, ana, patient(), Instant.now(), 1);
    db.update("UPDATE app.attentions SET status = 'CANCELLED' WHERE id = ?", cancelled);
    attention(null, null, ana, patient(), Instant.now(), 1, lot);
    var d = detail(campaign);
    assertThat(d.totals()).satisfies(t -> {
      assertThat(t.attentions()).isEqualTo(2);
      assertThat(t.people()).isEqualTo(1);
      assertThat(t.doses()).isEqualTo(3);
      assertThat(t.deliveredVials()).isEqualTo(5);
      assertThat(t.receivedVials()).isEqualTo(5);
      assertThat(t.consumedVials()).isEqualTo(3);
      assertThat(t.pendingIncidents()).isZero();
    });
    assertThat(d.places()).singleElement().satisfies(p -> {
      assertThat(p.attentions()).isEqualTo(1);
      assertThat(p.doses()).isEqualTo(2);
      assertThat(p.vaccinatorIds()).containsExactly(ana);
    });
    assertThat(d.days()).containsExactly(new CampaignProgressService.Day(today, 2, 3));
    assertThat(d.vaccines()).containsExactly(new CampaignProgressService.VaccineDoses("Prueba", 3));
    var mine = inTx(() -> progress.mine(ana, institution));
    assertThat(mine).singleElement().satisfies(m -> {
      assertThat(m.attentions()).isEqualTo(2);
      assertThat(m.doses()).isEqualTo(3);
      assertThat(m.places()).singleElement().satisfies(p -> assertThat(p.mine()).isTrue());
    });
    assertThat(inTx(() -> progress.mine(luis, institution))).isEmpty();
  }

  @Test
  void datesAreEvaluatedInColombia() {
    UUID campaign = UUID.randomUUID();
    save(campaign, today, today);
    assign(campaign, ana);
    // 23:59 en Bogotá ya es el día siguiente en UTC.
    attention(campaign, null, ana, patient(), today.atTime(LocalTime.of(23, 59)).atZone(BOGOTA).toInstant(), 1);
    assertThat(notices(campaign)).isEmpty();
    attention(campaign, null, ana, patient(), today.plusDays(1).atStartOfDay(BOGOTA).toInstant(), 1);
    assertThat(notices(campaign)).containsExactly("OUT_OF_DATES");
  }

  // ------------------------------------------------------------------ atenciones con jornada dudosa

  @Test
  void aLateAttentionFromSomeoneOutsideTheTeamIsKeptWithNotices() {
    UUID campaign = campaign();
    run(() -> campaigns.finish(admin, institution, campaign));
    attention(campaign, UUID.randomUUID(), luis, patient(), Instant.now(), 1);
    assertThat(notices(campaign)).containsExactly("LATE", "NOT_IN_TEAM", "UNKNOWN_PLACE");
    assertThat(detail(campaign).noticeCount()).isEqualTo(3);
    assertThat(member(campaign, luis).inTeam()).isFalse();
    assertThat(detail(campaign).totals().attentions()).isEqualTo(1);
  }

  @Test
  void aCampaignFromAnotherInstitutionIsNeverLinked() {
    UUID other = institution(), foreign = UUID.randomUUID(), author = user(other, "Otra");
    db.update("INSERT INTO app.inventory_campaigns (id, institution_id, name, location, starts_on, ends_on, status, "
        + "created_by) VALUES (?, ?, 'Ajena', 'X', ?, ?, 'ACTIVE', ?)", foreign, other, today, today, author);
    UUID attention = attention(foreign, null, ana, patient(), Instant.now(), 1);
    assertThat(db.queryForObject("SELECT campaign_id FROM app.attentions WHERE id = ?", UUID.class, attention)).isNull();
    assertThat(inTx(() -> progress.unresolved(admin, institution))).singleElement()
        .satisfies(n -> assertThat(n.attentionId()).isEqualTo(attention));
    assertThatThrownBy(() -> detail(foreign)).hasMessageContaining("no encontrada");
    assertThatThrownBy(() -> correct(attention, UUID.randomUUID(), foreign, null)).hasMessageContaining("no encontrada");
    // Una clave compuesta lo impide también en la base.
    assertThatThrownBy(() -> db.update("UPDATE app.attentions SET campaign_id = ? WHERE id = ?", foreign, attention))
        .hasMessageContaining("fk_attention_campaign");
    correct(attention, UUID.randomUUID(), campaign(), null);
    assertThat(inTx(() -> progress.unresolved(admin, institution))).isEmpty();
  }

  // ------------------------------------------------------------------ correcciones

  private AttentionCampaignService.AttentionLink correct(UUID attention, UUID id, UUID campaign, UUID place) {
    return inTx(() -> links.correct(admin, institution, attention, id, campaign, place, "Se eligió mal"));
  }

  @Test
  void aCorrectionKeepsHistoryAndDoesNotTouchTheAttention() {
    UUID a = place("A"), first = campaign(a), second = campaign();
    UUID attention = attention(first, a, ana, patient(), Instant.now(), 1);
    var before = db.queryForMap("SELECT version, updated_at, status FROM app.attentions WHERE id = ?", attention);
    UUID id = UUID.randomUUID();
    correct(attention, id, second, null);
    var link = correct(attention, id, second, null);
    assertThat(link.campaignId()).isEqualTo(second);
    assertThat(link.placeId()).isNull();
    assertThat(link.changes()).singleElement().satisfies(c -> {
      assertThat(c.kind()).isEqualTo("CORRECTION");
      assertThat(c.previousPlaceName()).isEqualTo("A");
    });
    assertThat(db.queryForMap("SELECT version, updated_at, status FROM app.attentions WHERE id = ?", attention))
        .isEqualTo(before);
    assertThatThrownBy(() -> correct(attention, UUID.randomUUID(), second, null)).hasMessageContaining("ya tiene");
    assertThatThrownBy(() -> correct(attention, UUID.randomUUID(), second, a)).hasMessageContaining("no pertenece");
    assertThat(correct(attention, UUID.randomUUID(), null, null).campaignId()).isNull();
    assertThatThrownBy(() -> db.update("DELETE FROM app.attention_campaign_changes WHERE attention_id = ?", attention))
        .hasMessageContaining("no se modifica");
  }

  @Test
  void simultaneousCorrectionsChainTheirHistory() throws Exception {
    UUID origin = campaign(), first = campaign(), second = campaign();
    UUID attention = attention(origin, null, ana, patient(), Instant.now(), 1);
    var go = new CountDownLatch(1);
    var tasks = List.of(first, second).stream().map(target -> CompletableFuture.runAsync(() -> {
      try {
        go.await();
      } catch (InterruptedException e) {
        throw new IllegalStateException(e);
      }
      correct(attention, UUID.randomUUID(), target, null);
    })).toList();
    go.countDown();
    for (var task : tasks) task.get(30, TimeUnit.SECONDS);
    var chain = db.queryForList("SELECT previous_campaign_id, campaign_id FROM app.attention_campaign_changes "
        + "WHERE attention_id = ? ORDER BY sequence", attention);
    assertThat(chain).hasSize(2);
    assertThat(chain.get(0).get("previous_campaign_id")).isEqualTo(origin);
    assertThat(chain.get(1).get("previous_campaign_id")).isEqualTo(chain.get(0).get("campaign_id"));
    assertThat(db.queryForObject("SELECT campaign_id FROM app.attentions WHERE id = ?", UUID.class, attention))
        .isEqualTo(chain.get(1).get("campaign_id"));
  }

  // ------------------------------------------------------------------ concurrencia

  /** Ejecuta {@code second} mientras {@code first} sigue abierta con sus bloqueos, y confirma que espera. */
  private static void whileOpen(Runnable first, Runnable second) throws Exception {
    var holding = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var opened = CompletableFuture.runAsync(() -> run(() -> {
      first.run();
      holding.countDown();
      try {
        release.await(20, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        throw new IllegalStateException(e);
      }
    }));
    assertThat(holding.await(20, TimeUnit.SECONDS)).isTrue();
    var waiting = CompletableFuture.runAsync(second);
    try {
      waiting.get(400, TimeUnit.MILLISECONDS);
      throw new AssertionError("La segunda operación no esperó a la primera");
    } catch (java.util.concurrent.TimeoutException expected) {
      // Espera el bloqueo de la jornada.
    } finally {
      release.countDown();
    }
    opened.get(20, TimeUnit.SECONDS);
    waiting.get(20, TimeUnit.SECONDS);
  }

  @Test
  void anAttentionArrivingWhileTheCampaignFinishesIsKept() throws Exception {
    UUID campaign = campaign();
    assign(campaign, ana);
    UUID patient = patient();
    whileOpen(() -> campaigns.finish(admin, institution, campaign),
        () -> attention(campaign, null, ana, patient, Instant.now(), 1));
    assertThat(detail(campaign).totals().attentions()).isEqualTo(1);
    assertThat(detail(campaign).status()).isEqualTo("FINISHED");
  }

  @Test
  void anAttentionSurvivesItsPlaceBeingRemovedAtTheSameTime() throws Exception {
    UUID a = place("A"), b = place("B"), campaign = campaign(a, b), patient = patient();
    assign(campaign, ana, a);
    whileOpen(() -> plans.save(admin, institution, campaign, new Plan("Jornada", null, today, today, null, List.of(b))),
        () -> attention(campaign, a, ana, patient, Instant.now(), 1));
    assertThat(notices(campaign)).containsExactly("UNKNOWN_PLACE");
  }

  @Test
  void removingSomeoneWaitsForTheDeliveryBeingDispatched() throws Exception {
    UUID campaign = campaign(), lot = UUID.randomUUID();
    assign(campaign, ana);
    run(() -> inventory.createLotWithEntry(admin, institution, lot, vaccine, "Laboratorio", "L", today.plusYears(1), 1,
        UUID.randomUUID(), 3, Instant.now(), "Ingreso"));
    assertThatThrownBy(() -> whileOpen(
        () -> inventory.dispatch(admin, institution, UUID.randomUUID(), UUID.randomUUID(), lot, ana, 2, Instant.now(),
            "Entrega", campaign),
        () -> run(() -> plans.remove(admin, institution, campaign, ana)))).hasMessageContaining("permanece en el equipo");
    assertThat(member(campaign, ana).inTeam()).isTrue();
  }

  // ------------------------------------------------------------------ cuentas

  @Test
  void accountsAreReviewedOnlyWhileNothingContradictsTheCut() {
    run(() -> consumption.activate(admin, institution, null));
    UUID campaign = campaign();
    assign(campaign, ana);
    assign(campaign, luis);
    UUID lot = deliver(campaign, ana, 5, true);
    attention(campaign, null, ana, patient(), Instant.now(), 1, lot);
    assertThat(member(campaign, ana).accounts()).isEqualTo("PENDING");
    assertThat(member(campaign, luis).accounts()).isEqualTo("NOT_NEEDED");
    run(() -> campaigns.finish(admin, institution, campaign));
    assertThat(detail(campaign).accounts()).isEqualTo("PENDING");

    liquidate(null, ana);
    assertThat(detail(campaign).accounts()).as("una liquidación sin la jornada no la revisa").isEqualTo("PENDING");
    liquidate(campaign, ana);
    assertThat(detail(campaign).accounts()).isEqualTo("REVIEWED");

    // Aplicada antes del corte y recibida después: incidencia AFTER_LIQUIDATION hasta que se decida.
    Instant cut = db.queryForObject("SELECT MAX(cut_at) FROM app.inventory_liquidations WHERE vaccinator_id = ?",
        Timestamp.class, ana).toInstant();
    UUID late = attention(campaign, null, ana, patient(), cut.minusMillis(1), 1, lot);
    assertThat(detail(campaign).accounts()).isEqualTo("OUTDATED");
    assertThat(detail(campaign).totals().pendingIncidents()).isEqualTo(1);
    UUID dose = db.queryForObject("SELECT id FROM app.applied_doses WHERE attention_id = ?", UUID.class, late);
    run(() -> consumption.act(admin, institution, UUID.randomUUID(), dose, "DOCUMENT", "Ya estaba contada"));
    assertThat(detail(campaign).accounts()).isEqualTo("REVIEWED");
    assertThat(detail(campaign).totals().dosesWithoutEffect()).isEqualTo(1);

    attention(campaign, null, ana, patient(), Instant.now(), 1, lot);
    assertThat(detail(campaign).accounts()).isEqualTo("OUTDATED");
    liquidate(campaign, ana);
    assertThat(detail(campaign).accounts()).isEqualTo("REVIEWED");
  }

  @Test
  void anUnreceivedDeliveryKeepsTheAccountsPending() {
    UUID campaign = campaign();
    deliver(campaign, ana, 2, false);
    run(() -> campaigns.finish(admin, institution, campaign));
    assertThat(member(campaign, ana).pendingReceipt()).isTrue();
    assertThat(detail(campaign).accounts()).isEqualTo("PENDING");
  }

  // ------------------------------------------------------------------ esquema

  @Test
  void newTablesAreClosedToClients() {
    for (String table : List.of("institution_places", "inventory_campaign_places", "inventory_campaign_place_assignments",
        "attention_campaign_changes")) {
      assertThat(db.queryForObject("SELECT relrowsecurity FROM pg_class WHERE oid = ('app.' || ?)::regclass", Boolean.class,
          table)).as(table).isTrue();
      for (String role : List.of("anon", "authenticated"))
        assertThat(db.queryForObject("SELECT has_table_privilege(?, 'app.' || ?, 'SELECT')", Boolean.class, role, table))
            .as(role + " " + table).isFalse();
    }
  }
}
