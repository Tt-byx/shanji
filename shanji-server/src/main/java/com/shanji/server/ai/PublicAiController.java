package com.shanji.server.ai;

import com.shanji.server.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("public")
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class PublicAiController {
    private final PublicQuota quota;

    public record Feedback(@NotBlank @Size(max = 1000) String message) {
        @Override public String toString() { return "Feedback[redacted]"; }
    }
    public record Receipt(String ticket) {}

    @GetMapping("/quota")
    public ApiResponse<PublicQuota.Status> status(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(quota.status(userId));
    }

    @PostMapping("/feedback")
    public ApiResponse<Receipt> feedback(@AuthenticationPrincipal Long userId, @Valid @RequestBody Feedback body) {
        return ApiResponse.ok(new Receipt(quota.feedback(userId, body.message())));
    }
}
