package com.pai.api.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.inventory.service.CustodyLedgerService;
import com.pai.api.inventory.service.DeliveryActService;
import com.pai.api.shared.exceptions.GlobalExceptionHandler;
import com.pai.api.shared.security.AuthorizationService;
import java.time.Instant;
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

/** Permisos y contrato HTTP de custodias, adopción histórica y actas de entrega (doc 18). */
class CustodyControllerTest {
  @Configuration
  @EnableMethodSecurity
  static class Config {
    @Bean CustodyLedgerService ledger() { return mock(CustodyLedgerService.class); }
    @Bean DeliveryActService acts() { return mock(DeliveryActService.class); }
    @Bean CustodyController controller(CustodyLedgerService ledger, DeliveryActService acts) {
      return new CustodyController(ledger, acts);
    }
    @Bean(name = "authorization") AuthorizationService authorization() { return new AuthorizationService(); }
  }

  private final UUID institution = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private AnnotationConfigApplicationContext context;
  private CustodyLedgerService ledger;
  private DeliveryActService acts;
  private CustodyController controller;
  private MockMvc mvc;
  private Authentication auth;

  @BeforeEach
  void setUp() {
    context = new AnnotationConfigApplicationContext(Config.class);
    ledger = context.getBean(CustodyLedgerService.class);
    acts = context.getBean(DeliveryActService.class);
    controller = context.getBean(CustodyController.class);
    mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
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

  private String base() { return "/api/v1/institutions/" + institution + "/inventory"; }

  @Test
  void superAdminCannotReadOrOperateCustodies() {
    authorize("INSTITUTION_WRITE", "CATALOG_GLOBAL_READ", "CATALOG_GLOBAL_WRITE");
    assertThatThrownBy(() -> controller.custodies(auth, institution)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.adopt(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.createDeliveryAct(auth, institution, null))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> controller.myCustody(auth, institution)).isInstanceOf(AccessDeniedException.class);
    verify(ledger, never()).listCustodies(any(), any());
  }

  @Test
  void readOnlyAdminsAndVaccinatorsCannotAdoptCorrectOrDeliver() {
    for (String permission : List.of("INVENTORY_READ", "ATTENTION_CREATE")) {
      authorize(permission);
      assertThatThrownBy(() -> controller.adopt(auth, institution, null)).isInstanceOf(AccessDeniedException.class);
      assertThatThrownBy(() -> controller.correct(auth, institution, UUID.randomUUID(), null))
          .isInstanceOf(AccessDeniedException.class);
      assertThatThrownBy(() -> controller.createDeliveryAct(auth, institution, null))
          .isInstanceOf(AccessDeniedException.class);
    }
  }

  @Test
  void vaccinatorReadsOnlyTheirOwnCustody() {
    authorize("ATTENTION_CREATE");
    controller.myCustody(auth, institution);
    verify(ledger).listMine(actor, institution);
    assertThatThrownBy(() -> controller.custodies(auth, institution)).isInstanceOf(AccessDeniedException.class);
  }

  @Test
  void adoptionIsMappedAndAnsweredWith201() throws Exception {
    UUID id = UUID.randomUUID(), assignment = UUID.randomUUID();
    when(ledger.adopt(actor, institution, id, assignment, 3, "Conteo")).thenReturn(new CustodyLedgerService.Adoption(
        id, assignment, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 5, 1, 4, 3, 3, "Conteo", actor,
        Instant.parse("2026-12-20T15:00:00Z")));
    mvc.perform(post(base() + "/custodies/adoptions").principal(auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\"%s\",\"assignmentId\":\"%s\",\"vials\":3,\"note\":\"Conteo\"}".formatted(id, assignment)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.residueVials").value(4))
        .andExpect(jsonPath("$.adoptedVials").value(3));
  }

  @Test
  void invalidBodiesAreRejectedBeforeTheService() throws Exception {
    mvc.perform(post(base() + "/custodies/adoptions").principal(auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\"%s\",\"assignmentId\":\"%s\",\"vials\":-1}".formatted(UUID.randomUUID(), UUID.randomUUID())))
        .andExpect(status().isBadRequest());
    mvc.perform(post(base() + "/custodies/adoptions/" + UUID.randomUUID() + "/corrections").principal(auth)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\"%s\",\"direction\":\"OUT\",\"vials\":1}".formatted(UUID.randomUUID())))
        .andExpect(status().isBadRequest());
    mvc.perform(post(base() + "/delivery-acts").principal(auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\"%s\",\"vaccinatorId\":\"%s\",\"deliveredAt\":\"2026-12-20T15:00:00Z\",\"note\":\"x\",\"lines\":[]}"
                .formatted(UUID.randomUUID(), UUID.randomUUID())))
        .andExpect(status().isBadRequest());
    verify(ledger, never()).adopt(any(), any(), any(), any(), anyInt(), any());
    verify(acts, never()).create(any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void deliveryActLinesReachTheServiceAndConflictsAre409() throws Exception {
    UUID id = UUID.randomUUID(), vaccinator = UUID.randomUUID(), lotA = UUID.randomUUID(), lotB = UUID.randomUUID();
    String body = ("{\"id\":\"%s\",\"vaccinatorId\":\"%s\",\"deliveredAt\":\"2026-12-20T15:00:00Z\",\"note\":\"Acta\","
        + "\"lines\":[{\"lotId\":\"%s\",\"vials\":2},{\"lotId\":\"%s\",\"vials\":5}]}").formatted(id, vaccinator, lotA, lotB);
    mvc.perform(post(base() + "/delivery-acts").principal(auth).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isCreated());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<DeliveryActService.Line>> lines = ArgumentCaptor.forClass(List.class);
    verify(acts).create(eq(actor), eq(institution), eq(id), eq(vaccinator), eq(null), any(), eq("Acta"), lines.capture());
    assertThat(lines.getValue()).containsExactly(new DeliveryActService.Line(lotA, 2), new DeliveryActService.Line(lotB, 5));

    when(acts.create(any(), any(), any(), any(), any(), any(), any(), any()))
        .thenThrow(new DataIntegrityViolationException("duplicado"));
    mvc.perform(post(base() + "/delivery-acts").principal(auth).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("INVENTORY_CONFLICT"));
  }
}
