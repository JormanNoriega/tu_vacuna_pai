package com.pai.api.inventory.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.inventory.service.LiquidationService;
import com.pai.api.inventory.service.LiquidationService.Adjustment;
import com.pai.api.inventory.service.LiquidationService.CountedLine;
import com.pai.api.shared.exceptions.GlobalExceptionHandler;
import com.pai.api.shared.security.AuthorizationService;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Permisos y contrato HTTP de las liquidaciones (doc 20). */
class LiquidationControllerTest {
  @Configuration
  @EnableMethodSecurity
  static class Config {
    @Bean LiquidationService service() { return mock(LiquidationService.class); }
    @Bean LiquidationController controller(LiquidationService service) { return new LiquidationController(service); }
    @Bean(name = "authorization") AuthorizationService authorization() { return new AuthorizationService(); }
  }

  private final UUID institution = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private final UUID id = UUID.randomUUID();
  private final UUID custody = UUID.randomUUID();
  private final String base = "/api/v1/institutions/" + institution + "/inventory";
  private AnnotationConfigApplicationContext context;
  private LiquidationService service;
  private LiquidationController controller;
  private MockMvc mvc;
  private Authentication auth;

  @BeforeEach
  void setUp() {
    context = new AnnotationConfigApplicationContext(Config.class);
    service = context.getBean(LiquidationService.class);
    controller = context.getBean(LiquidationController.class);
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

  private ResultActions send(String path, String body) throws Exception {
    return mvc.perform(post(base + path).principal(auth).contentType(MediaType.APPLICATION_JSON).content(body));
  }

  @Test
  void onlyInventoryWritersCountForOthersCloseCancelOrExplain() {
    for (String permission : List.of("INVENTORY_READ", "ATTENTION_CREATE")) {
      authorize(permission);
      assertThatThrownBy(() -> controller.count(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
      assertThatThrownBy(() -> controller.sheet(auth, institution, actor)).isInstanceOf(AccessDeniedException.class);
      assertThatThrownBy(() -> controller.close(auth, institution, id, null)).isInstanceOf(AccessDeniedException.class);
      assertThatThrownBy(() -> controller.cancel(auth, institution, id, null)).isInstanceOf(AccessDeniedException.class);
      assertThatThrownBy(() -> controller.explain(auth, institution, id, null)).isInstanceOf(AccessDeniedException.class);
    }
    verifyNoInteractions(service);
  }

  @Test
  void vaccinatorsReachOnlyTheirOwnLiquidations() throws Exception {
    authorize("ATTENTION_CREATE");
    controller.mine(auth, institution);
    controller.mySheet(auth, institution);
    controller.getMine(auth, institution, id);
    verify(service).listMine(actor, institution);
    verify(service).mySheet(actor, institution);
    verify(service).getMine(actor, institution, id);
    assertThatThrownBy(() -> controller.list(auth, institution, null, null)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.get(auth, institution, id)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.vaccinators(auth, institution)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.unexplained(auth, institution)).isInstanceOf(AccessDeniedException.class);

    send("/my-liquidations", "{\"id\":\"" + id + "\",\"lines\":[{\"custodyId\":\"" + custody + "\",\"closedVials\":3}]}")
        .andExpect(status().isCreated());
    verify(service).countMine(actor, institution, id, null, null, List.of(new CountedLine(custody, 3, 0, 0, 0, 0)));
    send("/my-liquidations", "{\"id\":\"" + id + "\",\"vaccinatorId\":\"" + UUID.randomUUID()
        + "\",\"lines\":[{\"custodyId\":\"" + custody + "\",\"closedVials\":3}]}").andExpect(status().isBadRequest());
  }

  @Test
  void aCountNeedsEveryClosedVialQuantity() throws Exception {
    UUID vaccinator = UUID.randomUUID();
    String head = "{\"id\":\"" + id + "\",\"vaccinatorId\":\"" + vaccinator + "\",\"note\":\"En sede\",\"lines\":";
    send("/liquidations", head + "[]}").andExpect(status().isBadRequest());
    send("/liquidations", head + "[{\"custodyId\":\"" + custody + "\"}]}").andExpect(status().isBadRequest());
    send("/liquidations", head + "[{\"custodyId\":\"" + custody + "\",\"closedVials\":-1}]}").andExpect(status().isBadRequest());
    verifyNoInteractions(service);
    send("/liquidations", head + "[{\"custodyId\":\"" + custody + "\",\"closedVials\":2,\"openVials\":1}]}")
        .andExpect(status().isCreated());
    verify(service).countFor(actor, institution, id, vaccinator, null, "En sede",
        List.of(new CountedLine(custody, 2, 1, 0, 0, 0)));
  }

  @Test
  void closingSendsSignedAdjustmentsAndReportsConflicts() throws Exception {
    String path = "/liquidations/" + id + "/close";
    send(path, "{\"adjustments\":[{\"custodyId\":\"" + custody + "\",\"reason\":\"BROKEN\",\"signedVials\":-1,\"note\":\" \"}]}")
        .andExpect(status().isBadRequest());
    verifyNoInteractions(service);
    send(path, "{\"adjustments\":[{\"custodyId\":\"" + custody + "\",\"reason\":\"BROKEN\",\"signedVials\":-1,\"note\":\"Cayó\"}]}")
        .andExpect(status().isOk());
    verify(service).close(actor, institution, id, null, List.of(new Adjustment(custody, "BROKEN", -1, "Cayó")));
    when(service.close(any(), any(), any(), any(), any())).thenThrow(new DataIntegrityViolationException("x"));
    send(path, "{}").andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("INVENTORY_CONFLICT"));
  }

  @Test
  void literalRoutesAreNotTakenAsIdentifiers() throws Exception {
    mvc.perform(get(base + "/liquidations/vaccinators").principal(auth)).andExpect(status().isOk());
    mvc.perform(get(base + "/liquidations/unexplained").principal(auth)).andExpect(status().isOk());
    mvc.perform(get(base + "/liquidations/" + id).principal(auth)).andExpect(status().isOk());
    verify(service).vaccinators(actor, institution);
    verify(service).unexplained(actor, institution);
    verify(service).get(actor, institution, id);
  }
}
