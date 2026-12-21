package com.pai.api.inventory.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.inventory.service.DoseConsumptionService;
import com.pai.api.shared.exceptions.GlobalExceptionHandler;
import com.pai.api.shared.security.AuthorizationService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

/** Permisos y contrato HTTP del consumo de dosis (doc 19). */
class ConsumptionControllerTest {
  @Configuration
  @EnableMethodSecurity
  static class Config {
    @Bean DoseConsumptionService consumption() { return mock(DoseConsumptionService.class); }
    @Bean ConsumptionController controller(DoseConsumptionService consumption) {
      return new ConsumptionController(consumption);
    }
    @Bean(name = "authorization") AuthorizationService authorization() { return new AuthorizationService(); }
  }

  private final UUID institution = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private final UUID dose = UUID.randomUUID();
  private final String base = "/api/v1/institutions/" + institution + "/inventory";
  private AnnotationConfigApplicationContext context;
  private DoseConsumptionService consumption;
  private ConsumptionController controller;
  private MockMvc mvc;
  private Authentication auth;

  @BeforeEach
  void setUp() {
    context = new AnnotationConfigApplicationContext(Config.class);
    consumption = context.getBean(DoseConsumptionService.class);
    controller = context.getBean(ConsumptionController.class);
    mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    authorize("INVENTORY_READ", "INVENTORY_WRITE");
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
    context.close();
  }

  private void authorize(String... permissions) {
    var user = mock(AuthorizedUser.class);
    when(user.getId()).thenReturn(actor);
    when(user.hasPermission(any())).thenAnswer(call -> List.of(permissions).contains(call.getArgument(0)));
    auth = UsernamePasswordAuthenticationToken.authenticated(user, "", List.of());
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @Test
  void onlyInventoryWritersActivateOrDecide() {
    for (String permission : List.of("INVENTORY_READ", "ATTENTION_CREATE", "INSTITUTION_WRITE")) {
      authorize(permission);
      assertThatThrownBy(() -> controller.activate(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
      assertThatThrownBy(() -> controller.act(auth, institution, dose, null)).isInstanceOf(AccessDeniedException.class);
    }
    verifyNoInteractions(consumption);
  }

  @Test
  void vaccinatorsSeeOnlyTheirOwnIncidents() {
    authorize("ATTENTION_CREATE");
    controller.mine(auth, institution);
    verify(consumption).mine(actor, institution);
    assertThatThrownBy(() -> controller.reconciliation(auth, institution, "all", null))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.activation(auth, institution)).isInstanceOf(AccessDeniedException.class);
  }

  @Test
  void activationIsNoContentUntilScheduledAndAcceptsAnInstantOrNow() throws Exception {
    mvc.perform(get(base + "/consumption/activation").principal(auth)).andExpect(status().isNoContent());
    // La web envía la hora de Colombia con su desplazamiento.
    mvc.perform(put(base + "/consumption/activation").principal(auth).contentType(MediaType.APPLICATION_JSON)
        .content("{\"enabledAt\":\"2027-01-01T08:00:00-05:00\"}")).andExpect(status().isOk());
    verify(consumption).activate(actor, institution, Instant.parse("2027-01-01T13:00:00Z"));
    mvc.perform(put(base + "/consumption/activation").principal(auth)).andExpect(status().isOk());
    verify(consumption).activate(actor, institution, null);
  }

  @Test
  void decisionsRequireIdActionAndNote() throws Exception {
    UUID id = UUID.randomUUID();
    mvc.perform(post(base + "/consumption/reconciliation/" + dose + "/actions").principal(auth)
        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + id + "\",\"action\":\"DOCUMENT\",\"note\":\" \"}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(consumption);
    mvc.perform(post(base + "/consumption/reconciliation/" + dose + "/actions").principal(auth)
        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"" + id + "\",\"action\":\"DOCUMENT\",\"note\":\"Revisada\"}"))
        .andExpect(status().isCreated());
    verify(consumption).act(actor, institution, id, dose, "DOCUMENT", "Revisada");
  }

  @Test
  void theInboxDefaultsToPendingAndConflictsAreReported() throws Exception {
    mvc.perform(get(base + "/consumption/reconciliation").principal(auth)).andExpect(status().isOk());
    verify(consumption).reconciliation(actor, institution, "pending", null);
    when(consumption.act(any(), any(), any(), any(), any(), any())).thenThrow(new DataIntegrityViolationException("x"));
    mvc.perform(post(base + "/consumption/reconciliation/" + dose + "/actions").principal(auth)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"id\":\"" + UUID.randomUUID() + "\",\"action\":\"KEEP\",\"note\":\"Usado\"}"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("INVENTORY_CONFLICT"));
  }
}
