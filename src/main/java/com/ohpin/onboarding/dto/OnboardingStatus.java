package com.ohpin.onboarding.dto;

public record OnboardingStatus(Status status) {
  public enum Status {
    not_required,
    required,
    finished
  }
}
