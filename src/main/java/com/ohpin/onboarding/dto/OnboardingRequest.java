package com.ohpin.onboarding.dto;

import com.ohpin.shared.domain.Rules;
import java.util.HashSet;
import java.util.List;

/**
 * Final onboarding answers. A missing or empty list (or a null sessionSize) means the question was
 * skipped. Enum constant names are the stored codes, so they stay lower-case on purpose.
 */
public record OnboardingRequest(
    List<SessionRole> sessionRoles,
    List<UsagePurpose> usagePurposes,
    SessionSize sessionSize,
    List<Difficulty> difficulties,
    FinishReason finishReason) {
  public OnboardingRequest {
    sessionRoles = choices(sessionRoles);
    usagePurposes = choices(usagePurposes);
    difficulties = choices(difficulties);
    Rules.check(
        difficulties.size() == 1 || !difficulties.contains(Difficulty.none),
        "'none' cannot be combined with other difficulties");
    Rules.check(finishReason != null, "finishReason is required");
  }

  private static <T> List<T> choices(List<T> values) {
    if (values == null) return List.of();
    Rules.check(!values.contains(null), "Choices cannot contain null");
    Rules.check(new HashSet<>(values).size() == values.size(), "Choices must be unique");
    return List.copyOf(values);
  }

  public record SessionSize(Kind kind, Integer count) {
    public SessionSize {
      Rules.check(kind != null, "sessionSize.kind is required");
      Rules.check(
          kind == Kind.count
              ? count != null && count >= 10 && count <= 290 && count % 10 == 0
              : count == null,
          "count must be 10-290 in steps of 10, and only with kind 'count'");
    }

    public enum Kind {
      count,
      at_least_300,
      undecided
    }
  }

  /** 1/4 설문 역할. 권한(profiles.role)과 무관하다. */
  public enum SessionRole {
    professor, // 교수
    corporate_trainer, // 사내 교육 담당자
    speaker, // 발표자·연사
    lecturer, // 강사·강연자
    event_organizer, // 행사 운영자
    instructor, // 강사
    team_leader, // 팀 리더·조직 관리자
    other // 기타
  }

  /** 2/4 사용 목적. */
  public enum UsagePurpose {
    online_lecture, // 온라인 강의
    corporate_training, // 기업·사내 교육
    webinar, // 웨비나
    seminar_conference, // 세미나·컨퍼런스
    meeting_workshop, // 회의·워크숍
    product_briefing, // 제품·서비스 설명회
    other // 기타
  }

  /** 4/4 어려운 점. none은 단독 선택만 허용한다. */
  public enum Difficulty {
    low_engagement, // 참가자들이 질문이나 의견을 잘 남기지 않음
    question_overload, // 질문이 많아지면 정리하기 어려움
    flow_interruption, // 질문 확인으로 발표 흐름이 끊김
    audience_understanding, // 참가자의 이해도·반응 파악이 어려움
    post_session_sharing, // 세션 후 결과 정리·공유가 어려움
    access_guidance, // 접속 방법·사용법 안내가 번거로움
    none, // 특별히 어려운 점 없음
    other // 기타
  }

  public enum FinishReason {
    completed, // 마지막 화면까지 진행
    started_early // 'Ohpin 바로 시작하기'
  }
}
