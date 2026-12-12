package com.ohpin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.ohpin.onboarding.controller.OnboardingController;
import com.ohpin.onboarding.repository.SupabaseOnboardingRepository;
import com.ohpin.onboarding.service.OnboardingService;
import com.ohpin.shared.infrastructure.SupabaseGateway;
import com.ohpin.shared.security.SecurityConfig;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Controller → service → repository against a mocked Supabase gateway. */
@WebMvcTest(
    controllers = OnboardingController.class,
    properties = "ohpin.allowed-origins=http://localhost:3000")
@Import({SecurityConfig.class, OnboardingService.class, SupabaseOnboardingRepository.class})
class OnboardingApiTest {
  static final String PATH = "/api/me/onboarding";
  static final String EXAMPLE =
      """
      {"sessionRoles":["professor","speaker"],"usagePurposes":["online_lecture","meeting_workshop"],
       "sessionSize":{"kind":"count","count":40},"difficulties":[],"finishReason":"completed"}""";

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @MockitoBean SupabaseGateway gateway;

  private void signIn(boolean instructor) {
    UUID id = UUID.randomUUID();
    when(gateway.json(
            eq("valid-token"), eq("GET"), eq("/auth/v1/user"), anyMap(), isNull(), isNull()))
        .thenReturn(json.valueToTree(Map.of("id", id.toString(), "is_anonymous", !instructor)));
    when(gateway.get(any(), eq("profiles"), anyMap()))
        .thenReturn(json.valueToTree(List.of(Map.of("id", id.toString(), "role", "admin"))));
  }

  private void rpcReturns(String name, String status) {
    when(gateway.rpc(any(), eq(name), any())).thenReturn(TextNode.valueOf(status));
  }

  private MockHttpServletRequestBuilder submit(String body) {
    return put(PATH)
        .header("Authorization", "Bearer valid-token")
        .contentType("application/json")
        .content(body);
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> finishParams() {
    ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
    verify(gateway).rpc(any(), eq("ohpin_finish_onboarding"), params.capture());
    return json.convertValue(params.getValue(), Map.class);
  }

  @Test
  void missingTokenIsUnauthorized() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    mvc.perform(put(PATH).contentType("application/json").content(EXAMPLE))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(gateway);
  }

  @Test
  void anonymousParticipantIsForbidden() throws Exception {
    signIn(false);
    mvc.perform(get(PATH).header("Authorization", "Bearer valid-token"))
        .andExpect(status().isForbidden());
    mvc.perform(submit(EXAMPLE)).andExpect(status().isForbidden());
    verify(gateway, never()).rpc(any(), any(), any());
  }

  @Test
  void newInstructorIsRequiredOnFirstLookup() throws Exception {
    signIn(true);
    rpcReturns("ohpin_onboarding_status", "required");
    mvc.perform(get(PATH).header("Authorization", "Bearer valid-token"))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"status\":\"required\"}", JsonCompareMode.STRICT));
  }

  @Test
  void existingInstructorIsNotRequired() throws Exception {
    signIn(true);
    rpcReturns("ohpin_onboarding_status", "not_required");
    mvc.perform(get(PATH).header("Authorization", "Bearer valid-token"))
        .andExpect(content().json("{\"status\":\"not_required\"}", JsonCompareMode.STRICT));
  }

  @Test
  void lookupAfterSubmissionIsReadFreshEachTime() throws Exception {
    signIn(true);
    when(gateway.rpc(any(), eq("ohpin_onboarding_status"), any()))
        .thenReturn(TextNode.valueOf("required"), TextNode.valueOf("finished"));
    rpcReturns("ohpin_finish_onboarding", "finished");
    mvc.perform(get(PATH).header("Authorization", "Bearer valid-token"))
        .andExpect(content().json("{\"status\":\"required\"}"));
    mvc.perform(submit(EXAMPLE)).andExpect(status().isOk());
    mvc.perform(get(PATH).header("Authorization", "Bearer valid-token"))
        .andExpect(content().json("{\"status\":\"finished\"}"));
  }

  @Test
  void multipleChoicesAreSentAsCodes() throws Exception {
    signIn(true);
    rpcReturns("ohpin_finish_onboarding", "finished");
    mvc.perform(submit(EXAMPLE))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"status\":\"finished\"}", JsonCompareMode.STRICT));
    assertThat(finishParams())
        .containsEntry("target_session_roles", List.of("professor", "speaker"))
        .containsEntry("target_usage_purposes", List.of("online_lecture", "meeting_workshop"))
        .containsEntry("target_session_size_kind", "count")
        .containsEntry("target_session_size_count", 40)
        .containsEntry("target_difficulties", List.of())
        .containsEntry("target_finish_reason", "completed")
        .doesNotContainKey("user_id");
  }

  @Test
  void everyQuestionCanBeSkippedWhenStartingEarly() throws Exception {
    signIn(true);
    rpcReturns("ohpin_finish_onboarding", "finished");
    mvc.perform(submit("{\"sessionSize\":null,\"finishReason\":\"started_early\"}"))
        .andExpect(status().isOk());
    assertThat(finishParams())
        .containsEntry("target_session_roles", List.of())
        .containsEntry("target_usage_purposes", List.of())
        .containsEntry("target_session_size_kind", null)
        .containsEntry("target_session_size_count", null)
        .containsEntry("target_difficulties", List.of())
        .containsEntry("target_finish_reason", "started_early");
  }

  @Test
  void explicitUndecidedAndNoDifficultyAreKept() throws Exception {
    signIn(true);
    rpcReturns("ohpin_finish_onboarding", "finished");
    mvc.perform(
            submit(
                "{\"sessionRoles\":[\"instructor\"],\"sessionSize\":{\"kind\":\"undecided\"},"
                    + "\"difficulties\":[\"none\"],\"finishReason\":\"started_early\"}"))
        .andExpect(status().isOk());
    assertThat(finishParams())
        .containsEntry("target_session_size_kind", "undecided")
        .containsEntry("target_session_size_count", null)
        .containsEntry("target_difficulties", List.of("none"));
  }

  @Test
  void duplicateSubmissionStillReportsFinished() throws Exception {
    signIn(true);
    rpcReturns("ohpin_finish_onboarding", "finished");
    mvc.perform(submit(EXAMPLE)).andExpect(content().json("{\"status\":\"finished\"}"));
    mvc.perform(submit(EXAMPLE)).andExpect(content().json("{\"status\":\"finished\"}"));
  }

  @Test
  void excludedInstructorSubmissionConflicts() throws Exception {
    signIn(true);
    rpcReturns("ohpin_finish_onboarding", "not_required");
    mvc.perform(submit(EXAMPLE)).andExpect(status().isConflict());
  }

  @Test
  void invalidOrContradictoryAnswersAreRejected() throws Exception {
    signIn(true);
    for (String body :
        List.of(
            "{\"sessionRoles\":[\"dean\"],\"finishReason\":\"completed\"}",
            "{\"usagePurposes\":[\"webinar\",\"webinar\"],\"finishReason\":\"completed\"}",
            "{\"sessionRoles\":[null],\"finishReason\":\"completed\"}",
            "{\"sessionSize\":{\"kind\":\"count\",\"count\":35},\"finishReason\":\"completed\"}",
            "{\"sessionSize\":{\"kind\":\"count\",\"count\":300},\"finishReason\":\"completed\"}",
            "{\"sessionSize\":{\"kind\":\"count\",\"count\":0},\"finishReason\":\"completed\"}",
            "{\"sessionSize\":{\"kind\":\"count\"},\"finishReason\":\"completed\"}",
            "{\"sessionSize\":{\"kind\":\"undecided\",\"count\":40},\"finishReason\":\"completed\"}",
            "{\"sessionSize\":{\"kind\":\"at_least_300\",\"count\":300},\"finishReason\":\"completed\"}",
            "{\"sessionSize\":{},\"finishReason\":\"completed\"}",
            "{\"difficulties\":[\"none\",\"other\"],\"finishReason\":\"completed\"}",
            "{\"sessionRoles\":[]}",
            "{\"finishReason\":\"closed\"}",
            "{\"finishReason\":\"completed\",\"userId\":\"" + UUID.randomUUID() + "\"}"))
      mvc.perform(submit(body)).andExpect(status().isBadRequest());
    verify(gateway, never()).rpc(any(), any(), any());
  }
}
