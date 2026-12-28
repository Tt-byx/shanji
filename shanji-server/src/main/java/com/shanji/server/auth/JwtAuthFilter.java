package com.shanji.server.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/** 解析 Bearer token，principal = 用户 id（Long），供 SyncController 使用 */
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final org.springframework.core.env.Environment environment;
    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain chain
    ) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            var claim = jwtService.parse(header.substring(7));
            if (claim != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                Long userId = userRepository.findByUsername(claim.username())
                    .map(User::getId)
                    .filter(id -> matchesAccount(claim, id, environment.matchesProfiles("public")))
                    .orElse(null);
                if (userId != null) {
                    var auth = new UsernamePasswordAuthenticationToken(
                        userId, null, List.of()
                    );
                    auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            }
        }
        chain.doFilter(request, response);
    }

    static boolean matchesAccount(JwtService.Identity claim, Long currentId, boolean publicService) {
        return claim.userId() == null ? !publicService : claim.userId().equals(currentId);
    }
}
