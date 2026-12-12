package com.ohpin.onboarding.repository;

import com.ohpin.onboarding.dto.OnboardingRequest;
import com.ohpin.onboarding.dto.OnboardingStatus.Status;
import com.ohpin.shared.security.Caller;

public interface OnboardingRepository {
  Status status(Caller c);

  Status finish(Caller c, OnboardingRequest answers);
}
