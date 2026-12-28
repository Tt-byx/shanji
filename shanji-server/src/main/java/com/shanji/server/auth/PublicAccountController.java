package com.shanji.server.auth;

import com.shanji.server.ai.AiTaskService;
import com.shanji.server.common.ApiResponse;
import com.shanji.server.common.BizException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;

@RestController
@Profile("public")
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class PublicAccountController {
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final AiTaskService tasks;
    private final AuthRateLimit throttle = new AuthRateLimit();

    public record Confirmation(@NotBlank @Size(min = 6, max = 64) String password) {
        @Override public String toString() { return "Confirmation[redacted]"; }
    }
    public record Result(boolean deleted) {}

    @PostMapping("/delete")
    @Transactional
    public ApiResponse<Result> delete(@AuthenticationPrincipal Long owner,
            @Valid @RequestBody Confirmation body, HttpServletRequest request) {
        throttle.check(request, false);
        var hashes = db.queryForList("SELECT password_hash FROM `user` WHERE id=? FOR UPDATE", String.class, owner);
        if (hashes.isEmpty()) throw new BizException(HttpStatus.UNAUTHORIZED, "请重新登录");
        if (body.password().getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(body.password(), hashes.getFirst())) {
            throw new BizException(HttpStatus.FORBIDDEN, "密码错误，账号未注销");
        }
        // V14 binds every public data table with ON DELETE CASCADE. An obsolete JWT has the old uid.
        if (db.update("DELETE FROM `user` WHERE id=?", owner) != 1) {
            throw new BizException(HttpStatus.CONFLICT, "账号已变更，请重新登录");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { tasks.forget(owner); }
        });
        return ApiResponse.ok(new Result(true));
    }
}
