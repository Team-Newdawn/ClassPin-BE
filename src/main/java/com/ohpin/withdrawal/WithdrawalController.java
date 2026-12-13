package com.ohpin.withdrawal;

import com.ohpin.shared.api.ApiFailure;
import com.ohpin.shared.security.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class WithdrawalController {
  private final WithdrawalService service;

  public WithdrawalController(WithdrawalService service) {
    this.service = service;
  }

  @DeleteMapping("/api/me")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(summary = "강사 본인 계정과 소유 자료 영구 삭제",
      description = "요청 본문과 쿼리 없이 호출합니다. 중단된 삭제는 같은 계정으로 다시 요청합니다.")
  @ApiResponse(responseCode = "204", description = "파일, 강의 및 계정 삭제 확인 완료")
  @ApiResponse(responseCode = "400", description = "요청 본문 또는 쿼리가 있음")
  @ApiResponse(responseCode = "401", description = "인증 실패")
  @ApiResponse(responseCode = "403", description = "강사 권한 없음")
  @ApiResponse(responseCode = "409", description = "삭제 진행 중 또는 소유권 확인 필요")
  @ApiResponse(responseCode = "500", description = "삭제 상태 검증 실패")
  @ApiResponse(responseCode = "503", description = "삭제 미확인 또는 일시적 장애")
  public void withdraw(@AuthenticationPrincipal Caller caller, HttpServletRequest request)
      throws IOException {
    if (request.getQueryString() != null || request.getInputStream().read() != -1) {
      throw new ApiFailure(400, "Withdrawal does not accept parameters");
    }
    service.withdraw(caller);
  }
}
