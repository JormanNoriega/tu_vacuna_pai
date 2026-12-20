package com.pai.api.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pai.api.catalog.controller.VaccineStorageConditionController;
import com.pai.api.catalog.service.VaccineStorageConditionService;
import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.inventory.service.DepotService;
import com.pai.api.shared.exceptions.GlobalExceptionHandler;
import com.pai.api.shared.security.AuthorizationService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Permisos, contrato HTTP y traducción de errores del depósito y de la conservación por biológico. */
class DepotControllerTest {
  @Configuration
  @EnableMethodSecurity
  static class Config {
    @Bean DepotService service() { return mock(DepotService.class); }
    @Bean VaccineStorageConditionService storage() { return mock(VaccineStorageConditionService.class); }
    @Bean DepotController controller(DepotService service) { return new DepotController(service); }
    @Bean VaccineStorageConditionController storageController(VaccineStorageConditionService storage) {
      return new VaccineStorageConditionController(storage);
    }
    @Bean(name = "authorization") AuthorizationService authorization() { return new AuthorizationService(); }
  }

  private final UUID institution = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private AnnotationConfigApplicationContext context;
  private DepotService service;
  private VaccineStorageConditionService storage;
  private DepotController controller;
  private VaccineStorageConditionController storageController;
  private MockMvc mvc;
  private Authentication auth;

  @BeforeEach
  void setUp() {
    context = new AnnotationConfigApplicationContext(Config.class);
    service = context.getBean(DepotService.class);
    storage = context.getBean(VaccineStorageConditionService.class);
    controller = context.getBean(DepotController.class);
    storageController = context.getBean(VaccineStorageConditionController.class);
    mvc = MockMvcBuilders.standaloneSetup(controller, storageController)
        .setControllerAdvice(new GlobalExceptionHandler()).build();
    authorize("INVENTORY_READ", "INVENTORY_WRITE");
  }

  private void authorize(String... permissions) {
    var user = mock(AuthorizedUser.class);
    when(user.getId()).thenReturn(actor);
    when(user.hasPermission(any())).thenAnswer(call -> List.of(permissions).contains(call.getArgument(0)));
    auth = UsernamePasswordAuthenticationToken.authenticated(user, "", List.of());
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
    context.close();
  }

  private String base() { return "/api/v1/institutions/" + institution + "/inventory/depot"; }

  private static final String INTAKE = """
      {"id":"%s","source":"SECRETARIA_SALUD","supplier":"Secretaría","documentNumber":"R-1",
       "receivedAt":"2026-12-20T15:00:00Z","arrivalTemperature":5.0,
       "lines":[{"movementId":"%s","newLot":{"id":"%s","vaccineId":"%s","manufacturer":"Lab",
         "lotNumber":"L1","expiresOn":"2028-01-01","dosesPerVial":1},"vials":4}]}
      """;

  @Test
  void superAdminPermissionsCannotReadOrWriteTheDepot() {
    // Tras V43 el superadmin solo conserva instituciones, usuarios y catálogo.
    authorize("INSTITUTION_WRITE", "CATALOG_GLOBAL_READ", "CATALOG_GLOBAL_WRITE");
    assertThatThrownBy(() -> controller.lots(auth, institution)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.intakes(auth, institution)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.writeOff(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
    verify(service, never()).listDepotLots(any(), any());
  }

  @Test
  void readPermissionDoesNotAllowWrites() {
    authorize("INVENTORY_READ");
    assertThatThrownBy(() -> controller.registerIntake(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.quarantine(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.release(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.startCount(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.closeCount(auth, institution, UUID.randomUUID(), null))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  void intakeIsMappedToTheServiceAndAnsweredWith201() throws Exception {
    UUID id = UUID.randomUUID(), movement = UUID.randomUUID(), lot = UUID.randomUUID(), vaccine = UUID.randomUUID();
    when(service.registerIntake(eq(actor), eq(institution), any())).thenReturn(new DepotService.IntakeView(id,
        "SECRETARIA_SALUD", "Secretaría", "R-1", Instant.parse("2026-12-20T15:00:00Z"), null, null, null, null,
        null, actor, Instant.parse("2026-12-20T15:00:01Z"), 4, List.of(), List.of("El lote L1 vence en 20 días.")));
    mvc.perform(post(base() + "/intakes").principal(auth).contentType(MediaType.APPLICATION_JSON)
            .content(INTAKE.formatted(id, movement, lot, vaccine)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.warnings[0]").value("El lote L1 vence en 20 días."));
    var command = ArgumentCaptor.forClass(DepotService.IntakeCommand.class);
    verify(service).registerIntake(eq(actor), eq(institution), command.capture());
    var line = command.getValue().lines().getFirst();
    assertThat(line.movementId()).isEqualTo(movement);
    assertThat(line.lotId()).isNull();
    assertThat(line.newLot().id()).isEqualTo(lot);
    assertThat(line.newLot().expiresOn()).isEqualTo(LocalDate.of(2028, 1, 1));
    assertThat(command.getValue().arrivalTemperature()).isEqualByComparingTo("5.0");
  }

  @Test
  void invalidBodiesAreRejectedBeforeReachingTheService() throws Exception {
    mvc.perform(post(base() + "/intakes").principal(auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\"" + UUID.randomUUID() + "\",\"source\":\"COMPRA\",\"supplier\":\"X\","
                + "\"receivedAt\":\"2026-12-20T15:00:00Z\",\"lines\":[]}"))
        .andExpect(status().isBadRequest());
    mvc.perform(post(base() + "/write-offs").principal(auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\"" + UUID.randomUUID() + "\",\"lotId\":\"" + UUID.randomUUID()
                + "\",\"balance\":\"AVAILABLE\",\"vials\":0,\"reason\":\"BROKEN\",\"note\":\"x\","
                + "\"occurredAt\":\"2026-12-20T15:00:00Z\"}"))
        .andExpect(status().isBadRequest());
    verify(service, never()).registerIntake(any(), any(), any());
    verify(service, never()).writeOff(any(), any(), any(), any(), any(), any(int.class), any(), any(), any(), any());
  }

  @Test
  void businessRulesAnswer400AndDataConflictsAnswer409() throws Exception {
    String writeOff = "{\"id\":\"" + UUID.randomUUID() + "\",\"lotId\":\"" + UUID.randomUUID()
        + "\",\"balance\":\"AVAILABLE\",\"vials\":9,\"reason\":\"BROKEN\",\"note\":\"Rotura\","
        + "\"occurredAt\":\"2026-12-20T15:00:00Z\"}";
    when(service.writeOff(any(), any(), any(), any(), any(), any(int.class), any(), any(), any(), any()))
        .thenThrow(new IllegalArgumentException("La cantidad supera los frascos disponibles del lote."));
    mvc.perform(post(base() + "/write-offs").principal(auth).contentType(MediaType.APPLICATION_JSON).content(writeOff))
        .andExpect(status().isBadRequest());
    doThrow(new DataIntegrityViolationException("duplicado")).when(service)
        .writeOff(any(), any(), any(), any(), any(), any(int.class), any(), any(), any(), any());
    mvc.perform(post(base() + "/write-offs").principal(auth).contentType(MediaType.APPLICATION_JSON).content(writeOff))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("INVENTORY_CONFLICT"));
  }

  @Test
  void countLinesUsePutAndCloseAcceptsDecisions() throws Exception {
    UUID count = UUID.randomUUID(), lot = UUID.randomUUID();
    mvc.perform(put(base() + "/counts/" + count + "/lines/" + lot).principal(auth)
            .contentType(MediaType.APPLICATION_JSON).content("{\"countedAvailable\":3,\"countedQuarantined\":0}"))
        .andExpect(status().isOk());
    verify(service).recordCount(actor, institution, count, lot, 3, 0);
    mvc.perform(post(base() + "/counts/" + count + "/close").principal(auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"decisions\":[{\"lotId\":\"" + lot + "\",\"reason\":\"UNRECORDED_LOSS\",\"note\":\"Faltan\"}]}"))
        .andExpect(status().isOk());
    verify(service).closeCount(actor, institution, count,
        List.of(new DepotService.CountDecision(lot, "UNRECORDED_LOSS", "Faltan")));
  }

  @Test
  void onlyGlobalCatalogWritersDefineStorageConditions() throws Exception {
    // El admin institucional consulta la condición (la necesita para el ingreso) pero no la cambia.
    authorize("CATALOG_GLOBAL_READ", "INVENTORY_WRITE");
    assertThatThrownBy(() -> storageController.update(auth, UUID.randomUUID(), null))
        .isInstanceOf(AccessDeniedException.class);
    when(storage.list(actor)).thenReturn(new VaccineStorageConditionService.Conditions(
        new java.math.BigDecimal("2.0"), new java.math.BigDecimal("8.0"), List.of()));
    mvc.perform(get("/api/v1/catalogs/vaccines/storage-conditions").principal(auth))
        .andExpect(status().isOk()).andExpect(jsonPath("$.defaultMaxCelsius").value(8.0));

    authorize("CATALOG_GLOBAL_READ", "CATALOG_GLOBAL_WRITE");
    UUID vaccine = UUID.randomUUID();
    mvc.perform(put("/api/v1/catalogs/vaccines/" + vaccine + "/storage-condition").principal(auth)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"mode\":\"SPECIAL\",\"minCelsius\":-25,\"maxCelsius\":-15,\"source\":\"Ficha técnica\"}"))
        .andExpect(status().isOk());
    verify(storage).update(eq(actor), eq(vaccine), eq("SPECIAL"), any(), any(), eq("Ficha técnica"));
  }
}
