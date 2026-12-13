package com.ohpin.withdrawal;

import com.fasterxml.jackson.databind.JsonNode;
import com.ohpin.shared.api.ApiFailure;
import com.ohpin.shared.infrastructure.SupabaseGateway;
import com.ohpin.shared.security.Caller;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class WithdrawalService {
  private final SupabaseGateway db;

  public WithdrawalService(SupabaseGateway db) {
    this.db = db;
  }

  public void withdraw(Caller caller) {
    if (!caller.instructor()) throw new ApiFailure(403, "Instructor required");
    UUID id = caller.id();
    UUID lease = UUID.randomUUID();
    boolean claimed = false;
    try {
      JsonNode claim = db.withdrawalStep(id, lease, "claim");
      checkStatus(claim, "claimed");
      claimed = true;
      drain(caller, lease);
      // A lost response may mean Auth already committed. Only the independent
      // database check can turn that ambiguous outcome into a successful 204.
      try {
        db.deleteAuthUser(id);
      } catch (ApiFailure ignored) {
        // Verify below even on a timeout.
      }
      if (!db.withdrawalStep(id, lease, "verify").path("complete").asBoolean(false)) {
        throw unavailable();
      }
      claimed = false;
    } catch (ApiFailure e) {
      if (e.status() == 409 || e.status() == 500) throw e;
      throw unavailable();
    } finally {
      if (claimed) {
        try {
          db.withdrawalStep(id, lease, "release");
        } catch (ApiFailure ignored) {
          // Another attempt can reclaim the lease when it expires.
        }
      }
    }
  }

  private void drain(Caller caller, UUID lease) {
    JsonNode previous = null;
    while (true) {
      JsonNode step = db.withdrawalStep(caller.id(), lease, "next");
      if ("ready".equals(step.path("status").asText())) return;
      checkStatus(step, "files");
      JsonNode objects = step.path("objects");
      if (!objects.isArray() || objects.isEmpty() || objects.equals(previous)) throw unavailable();
      var buckets = new LinkedHashMap<String, List<String>>();
      for (var object : objects) {
        String bucket = object.path("bucket_id").asText();
        String path = object.path("name").asText();
        if (!Set.of("course-materials", "lecture-slides").contains(bucket)
            || !path.startsWith(caller.id() + "/")) {
          throw new ApiFailure(409, "Storage ownership conflict");
        }
        buckets.computeIfAbsent(bucket, key -> new ArrayList<>()).add(path);
      }
      // Storage uses the caller's RLS, never the admin key.
      buckets.forEach((bucket, paths) -> db.removeObjects(caller, bucket, paths));
      previous = objects;
    }
  }

  private void checkStatus(JsonNode step, String expected) {
    String status = step.path("status").asText();
    if (expected.equals(status)) return;
    if ("busy".equals(status)) throw new ApiFailure(409, "Withdrawal in progress");
    if ("conflict".equals(status)) throw new ApiFailure(409, "Storage ownership conflict");
    if ("denied".equals(status)) throw new ApiFailure(409, "Account unavailable");
    throw new ApiFailure(500, "Unexpected withdrawal state");
  }

  private ApiFailure unavailable() {
    return new ApiFailure(503, "Withdrawal could not be confirmed");
  }
}
