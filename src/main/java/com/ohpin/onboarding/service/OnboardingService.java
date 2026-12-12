package com.ohpin.onboarding.service;

import com.ohpin.onboarding.dto.OnboardingRequest;
import com.ohpin.onboarding.dto.OnboardingStatus;
import com.ohpin.onboarding.dto.OnboardingStatus.Status;
import com.ohpin.onboarding.repository.OnboardingRepository;
import com.ohpin.shared.api.ApiFailure;
import com.ohpin.shared.security.Caller;
import org.springframework.stereotype.Service;

@Service
public class OnboardingService {
  private final OnboardingRepository repository;

  public OnboardingService(OnboardingRepository repository) {
    this.repository = repository;
  }

  public OnboardingStatus status(Caller c) {
    return new OnboardingStatus(repository.status(c));
  }

  public OnboardingStatus finish(Caller c, OnboardingRequest answers) {
    Status status = repository.finish(c, answers);
    if (status == Status.not_required)
      throw new ApiFailure(409, "Onboarding is not required for this account");
    return new OnboardingStatus(status);
  }
}
