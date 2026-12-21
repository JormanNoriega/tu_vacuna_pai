package com.pai.api.inventory.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pai.api.identity.service.AuthorizedUser;
import com.pai.api.inventory.service.AttentionCampaignService;
import com.pai.api.inventory.service.CampaignPlanService;
import com.pai.api.inventory.service.CampaignProgressService;
import com.pai.api.inventory.service.PlaceService;
import com.pai.api.shared.exceptions.GlobalExceptionHandler;
import com.pai.api.shared.security.AuthorizationService;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Permisos y contrato HTTP de jornadas y territorio (doc 21). */
class CampaignPlanControllerTest {
  @Configuration
  @EnableMethodSecurity
  @Import(CampaignPlanController.class)
  static class Config {
    @Bean PlaceService places() { return mock(PlaceService.class); }
    @Bean CampaignPlanService plans() { return mock(CampaignPlanService.class); }
    @Bean CampaignProgressService progress() { return mock(CampaignProgressService.class); }
    @Bean AttentionCampaignService attentions() { return mock(AttentionCampaignService.class); }
    @Bean(name = "authorization") AuthorizationService authorization() { return new AuthorizationService(); }
  }

  private final UUID institution = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private final UUID id = UUID.randomUUID();
  private final UUID other = UUID.randomUUID();
  private final String base = "/api/v1/institutions/" + institution + "/inventory";
  private AnnotationConfigApplicationContext context;
  private CampaignPlanController controller;
  private MockMvc mvc;
  private Authentication auth;

  @BeforeEach
  void setUp() {
    var created = new AnnotationConfigApplicationContext();
    org.springframework.boot.test.util.TestPropertyValues.of("app.inventory.api-enabled=true").applyTo(created);
    created.register(Config.class);
    created.refresh();
    context = created;
    controller = context.getBean(CampaignPlanController.class);
    mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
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

  private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOf(AccessDeniedException.class);
  }

  @Test
  void readersCannotWrite() {
    authorize("INVENTORY_READ", "ATTENTION_READ", "ATTENTION_CREATE");
    denied(() -> controller.savePlace(auth, institution, id, null));
    denied(() -> controller.save(auth, institution, id, null));
    denied(() -> controller.assign(auth, institution, id, other, null));
    denied(() -> controller.remove(auth, institution, id, other));
    denied(() -> controller.correct(auth, institution, id, null));
  }

  @Test
  void vaccinatorsReachOnlyTheirOwnCampaigns() {
    authorize("ATTENTION_CREATE", "ATTENTION_READ");
    controller.mine(auth, institution);
    verify(context.getBean(CampaignProgressService.class)).mine(actor, institution);
    denied(() -> controller.places(auth, institution));
    denied(() -> controller.detail(auth, institution, id));
    denied(() -> controller.attentions(auth, institution, id));
    denied(() -> controller.unresolved(auth, institution));
    denied(() -> controller.link(auth, institution, id));
  }

  @Test
  void correctingAnAttentionAlsoNeedsPermissionToReadIt() {
    authorize("INVENTORY_READ", "INVENTORY_WRITE");
    denied(() -> controller.correct(auth, institution, id, null));
    denied(() -> controller.attentions(auth, institution, id));
    verifyNoInteractions(context.getBean(AttentionCampaignService.class));
  }

  @Test
  void savingSendsThePlanAndRejectsIncompleteBodies() throws Exception {
    authorize("INVENTORY_READ", "INVENTORY_WRITE", "ATTENTION_READ");
    mvc.perform(put(base + "/campaigns/" + id).principal(auth).contentType(MediaType.APPLICATION_JSON)
        .content("{\"name\":\"J\",\"startsOn\":\"2026-12-21\",\"endsOn\":\"2026-12-22\",\"goalPeople\":40,"
            + "\"placeIds\":[\"" + other + "\"]}")).andExpect(status().isNoContent());
    verify(context.getBean(CampaignPlanService.class)).save(actor, institution, id, new CampaignPlanService.Plan("J", null,
        LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 22), 40, List.of(other)));
    mvc.perform(put(base + "/campaigns/" + id).principal(auth).contentType(MediaType.APPLICATION_JSON)
        .content("{\"name\":\"J\",\"startsOn\":\"2026-12-21\",\"endsOn\":\"2026-12-22\",\"goalPeople\":0}"))
        .andExpect(status().isBadRequest());
    mvc.perform(put(base + "/attention-campaigns/" + id).principal(auth).contentType(MediaType.APPLICATION_JSON)
        .content("{\"id\":\"" + other + "\",\"note\":\" \"}")).andExpect(status().isBadRequest());
  }
}
