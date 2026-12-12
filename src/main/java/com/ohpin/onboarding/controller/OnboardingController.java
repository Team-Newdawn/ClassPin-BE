package com.ohpin.onboarding.controller;

import com.ohpin.onboarding.dto.OnboardingRequest;
import com.ohpin.onboarding.dto.OnboardingStatus;
import com.ohpin.onboarding.service.OnboardingService;
import com.ohpin.shared.security.Caller;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class OnboardingController {
  private final OnboardingService service;

  public OnboardingController(OnboardingService service) {
    this.service = service;
  }

  @Operation(
      summary = "Onboarding status of the signed-in instructor",
      description = "Read fresh from the database on every call. Open the survey only when required.")
  @GetMapping("/api/me/onboarding")
  OnboardingStatus status(@AuthenticationPrincipal Caller c) {
    return service.status(c);
  }

  @Operation(
      summary = "Finish onboarding with the final answers",
      description =
          "Idempotent: retries and concurrent tabs keep the first stored answers and still return"
              + " finished. 409 when the account is not an onboarding target.")
  @PutMapping("/api/me/onboarding")
  OnboardingStatus finish(@AuthenticationPrincipal Caller c, @RequestBody OnboardingRequest body) {
    return service.finish(c, body);
  }
}
