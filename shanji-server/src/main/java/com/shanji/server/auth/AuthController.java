package com.shanji.server.auth;

import com.shanji.server.common.ApiResponse;
import com.shanji.server.common.BizException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthRateLimit throttle = new AuthRateLimit();
    private String fallbackHash;
    @org.springframework.beans.factory.annotation.Value("${shanji.registration-enabled:${REGISTRATION_ENABLED:true}}")
    private boolean registrationEnabled = true;

    @jakarta.annotation.PostConstruct
    void init() {
        fallbackHash = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
    }

    @PostMapping("/register")
    public ApiResponse<AuthDtos.AuthResponse> register(@Valid @RequestBody AuthDtos.AuthRequest req,
                                                           jakarta.servlet.http.HttpServletRequest remote) {
        if (!registrationEnabled) {
            throw new BizException(HttpStatus.FORBIDDEN, "此服务器已关闭公开注册，请使用已有账号登录");
        }
        throttle.check(remote, true);
        if (req.getPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new BizException(HttpStatus.BAD_REQUEST, "密码请控制在 72 字节以内");
        }
        if (userRepository.existsByUsername(req.getUsername())) {
            throw new BizException(HttpStatus.CONFLICT, "用户名已存在");
        }
        long now = System.currentTimeMillis();
        User user = User.builder()
            .username(req.getUsername())
            .passwordHash(passwordEncoder.encode(req.getPassword()))
            .createdAt(now)
            .updatedAt(now)
            .build();
        userRepository.save(user);
        return ApiResponse.ok(token(user));
    }

    @PostMapping("/login")
    public ApiResponse<AuthDtos.AuthResponse> login(@Valid @RequestBody AuthDtos.AuthRequest req,
                                                        jakarta.servlet.http.HttpServletRequest remote) {
        throttle.check(remote, false);
        User user = userRepository.findByUsername(req.getUsername()).orElse(null);
        boolean correct = req.getPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72 &&
            passwordEncoder.matches(req.getPassword(), user == null ? fallbackHash : user.getPasswordHash());
        if (!correct || user == null) {
            throw new BizException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }
        return ApiResponse.ok(token(user));
    }

    private AuthDtos.AuthResponse token(User user) {
        return new AuthDtos.AuthResponse(
            jwtService.issue(user.getUsername(), user.getId()),
            jwtService.expireAt(),
            user.getUsername()
        );
    }
}
