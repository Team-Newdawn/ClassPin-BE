package com.ohpin.onboarding.repository;

import com.ohpin.onboarding.dto.OnboardingRequest;
import com.ohpin.onboarding.dto.OnboardingStatus.Status;
import com.ohpin.shared.infrastructure.SupabaseGateway;
import com.ohpin.shared.security.Caller;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Repository;

@Repository
public class SupabaseOnboardingRepository implements OnboardingRepository {
  private final SupabaseGateway db;

  public SupabaseOnboardingRepository(SupabaseGateway db) {
    this.db = db;
  }

  @Override
  public Status status(Caller c) {
    return Status.valueOf(db.rpc(c, "ohpin_onboarding_status", Map.of()).asText());
  }

  @Override
  public Status finish(Caller c, OnboardingRequest b) {
    var size = b.sessionSize();
    var params = new HashMap<String, Object>();
    params.put("target_session_roles", b.sessionRoles());
    params.put("target_usage_purposes", b.usagePurposes());
    params.put("target_session_size_kind", size == null ? null : size.kind());
    params.put("target_session_size_count", size == null ? null : size.count());
    params.put("target_difficulties", b.difficulties());
    params.put("target_finish_reason", b.finishReason());
    return Status.valueOf(db.rpc(c, "ohpin_finish_onboarding", params).asText());
  }
}
