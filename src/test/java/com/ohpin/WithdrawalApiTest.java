package com.ohpin;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ohpin.shared.api.ApiFailure;
import com.ohpin.shared.api.ProfileController;
import com.ohpin.shared.infrastructure.SupabaseGateway;
import com.ohpin.shared.security.SecurityConfig;
import com.ohpin.withdrawal.WithdrawalController;
import com.ohpin.withdrawal.WithdrawalService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = {WithdrawalController.class, ProfileController.class},
    properties = "ohpin.allowed-origins=http://localhost:3000")
@Import({SecurityConfig.class, WithdrawalService.class})
class WithdrawalApiTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @MockitoBean SupabaseGateway db;
  final UUID id = UUID.randomUUID();
  final String token = "test-" + id;

  private MockHttpServletRequestBuilder request() {
    return delete("/api/me").header("Authorization", "Bearer " + token);
  }

  private JsonNode state(String status) {
    return json.createObjectNode().put("status", status);
  }

  private JsonNode page(UUID owner, String key) {
    var node = json.createObjectNode().put("status", "files");
    node.putArray("objects").addObject().put("bucket_id", "course-materials")
        .put("name", owner + "/" + key);
    return node;
  }

  private void login(boolean anonymous, String role) {
    when(db.json(eq(token), eq("GET"), eq("/auth/v1/user"), anyMap(), isNull(), isNull()))
        .thenReturn(json.createObjectNode().put("id", id.toString()).put("is_anonymous", anonymous));
    when(db.get(any(), eq("profiles"), anyMap())).thenReturn(
        json.createArrayNode().add(json.createObjectNode().put("id", id.toString()).put("role", role)));
  }

  private void instructor() {
    login(false, "admin");
    when(db.withdrawalStep(eq(id), any(), eq("claim"))).thenReturn(state("claimed"));
    when(db.withdrawalStep(eq(id), any(), eq("verify")))
        .thenReturn(json.createObjectNode().put("complete", true));
  }

  @Test
  void requiresVerifiedInstructorAndRejectsTargets() throws Exception {
    mvc.perform(delete("/api/me")).andExpect(status().isUnauthorized());
    when(db.json(anyString(), anyString(), anyString(), anyMap(), isNull(), isNull()))
        .thenThrow(new ApiFailure(401, "expired"));
    mvc.perform(request()).andExpect(status().isUnauthorized());
    reset(db);
    login(true, "admin");
    mvc.perform(request()).andExpect(status().isForbidden());
    login(false, "participant");
    mvc.perform(request()).andExpect(status().isForbidden());
    login(false, "admin");
    mvc.perform(request().content("{\"user_id\":\"other\"}")).andExpect(status().isBadRequest());
    mvc.perform(request().queryParam("id", "other")).andExpect(status().isBadRequest());
    verify(db, never()).withdrawalStep(any(), any(), anyString());
    verify(db, never()).deleteAuthUser(any());
  }

  @Test
  void removesEveryPageBeforeDeletingAndVerifyingAuth() throws Exception {
    instructor();
    when(db.withdrawalStep(eq(id), any(), eq("next")))
        .thenReturn(page(id, "a"), page(id, "b"), state("ready"));
    mvc.perform(request()).andExpect(status().isNoContent()).andExpect(content().string(""));
    var order = inOrder(db);
    order.verify(db).removeObjects(any(), eq("course-materials"), eq(List.of(id + "/a")));
    order.verify(db).removeObjects(any(), eq("course-materials"), eq(List.of(id + "/b")));
    order.verify(db).withdrawalStep(eq(id), any(), eq("next"));
    order.verify(db).deleteAuthUser(id);
    order.verify(db).withdrawalStep(eq(id), any(), eq("verify"));
  }

  @Test
  void conflictingClaimDoesNotReleaseSomeoneElsesLease() throws Exception {
    instructor();
    when(db.withdrawalStep(eq(id), any(), eq("claim"))).thenReturn(state("busy"));
    mvc.perform(request()).andExpect(status().isConflict());
    verify(db, never()).withdrawalStep(any(), any(), eq("release"));
    verify(db, never()).deleteAuthUser(any());
  }

  @Test
  void refusesForeignPaths() throws Exception {
    instructor();
    when(db.withdrawalStep(eq(id), any(), eq("next"))).thenReturn(page(UUID.randomUUID(), "file"));
    mvc.perform(request()).andExpect(status().isConflict());
    verify(db, never()).removeObjects(any(), any(), any());
    verify(db, never()).deleteAuthUser(any());
  }

  @Test
  void repeatedStoragePageIsNotSuccess() throws Exception {
    instructor();
    when(db.withdrawalStep(eq(id), any(), eq("next"))).thenReturn(page(id, "stuck"));
    mvc.perform(request()).andExpect(status().isServiceUnavailable());
    verify(db).removeObjects(any(), any(), any());
    verify(db, never()).deleteAuthUser(any());
  }

  @Test
  void partialStorageFailureThenDatabaseFailureCanBeRetried() throws Exception {
    instructor();
    when(db.withdrawalStep(eq(id), any(), eq("next")))
        .thenReturn(page(id, "a"), page(id, "b"))
        .thenThrow(new ApiFailure(502, "database timeout")).thenReturn(state("ready"));
    doNothing().doThrow(new ApiFailure(502, "storage timeout"))
        .when(db).removeObjects(any(), any(), any());
    mvc.perform(request()).andExpect(status().isServiceUnavailable());
    mvc.perform(request()).andExpect(status().isServiceUnavailable());
    verify(db, times(2)).withdrawalStep(eq(id), any(), eq("release"));
    verify(db, never()).deleteAuthUser(any());
    mvc.perform(request()).andExpect(status().isNoContent());
  }

  @Test
  void authTimeoutRequiresIndependentConfirmation() throws Exception {
    instructor();
    when(db.withdrawalStep(eq(id), any(), eq("next"))).thenReturn(state("ready"));
    doThrow(new ApiFailure(502, "timeout")).when(db).deleteAuthUser(id);
    when(db.withdrawalStep(eq(id), any(), eq("verify")))
        .thenReturn(json.createObjectNode().put("complete", false),
            json.createObjectNode().put("complete", true));
    mvc.perform(request()).andExpect(status().isServiceUnavailable());
    verify(db).withdrawalStep(eq(id), any(), eq("release"));
    mvc.perform(request()).andExpect(status().isNoContent());
  }
}
