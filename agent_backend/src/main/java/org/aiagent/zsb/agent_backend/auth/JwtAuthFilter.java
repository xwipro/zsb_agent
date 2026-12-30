package org.aiagent.zsb.agent_backend.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.aiagent.zsb.agent_backend.user.UserAccount;
import org.aiagent.zsb.agent_backend.user.UserAccountRepository;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 每个接口请求都验一遍 JWT：签名、过期、登出黑名单、token 版本。
 * 有效期固定 12 小时，不做滑动续期——到期就是 401，前端直接踢回登录页。
 * 只有登出会把该 token 的 jti 记进黑名单，其余靠到期自然失效。
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String HEADER = "Authorization";
    public static final String ATTR_USER = "currentUser";

    private static final Set<String> WHITELIST = Set.of(
            "/api/auth/login",
            "/api/auth/forgot-password",
            "/api/auth/reset-password",
            "/error");
    private final JwtService jwtService;
    private final TokenStore tokenStore;
    private final UserAccountRepository users;

    public JwtAuthFilter(JwtService jwtService, TokenStore tokenStore, UserAccountRepository users) {
        this.jwtService = jwtService;
        this.tokenStore = tokenStore;
        this.users = users;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String path = request.getRequestURI();
        // 头像这类静态资源由 img 标签直接取，带不了 Authorization
        return WHITELIST.contains(path) || path.startsWith("/upload/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        String header = request.getHeader(HEADER);
        if (header == null || !header.startsWith("Bearer ")) {
            unauthorized(response, "未登录或登录信息已失效");
            return;
        }

        String token = header.substring(7).trim();
        Claims claims;
        try {
            claims = jwtService.parse(token);
        } catch (JwtException | IllegalArgumentException e) {
            unauthorized(response, "登录已过期，请重新登录");
            return;
        }

        String jti = claims.getId();
        if (jti == null || tokenStore.isBlacklisted(jti)) {
            unauthorized(response, "登录已失效，请重新登录");
            return;
        }

        long userId;
        try {
            userId = Long.parseLong(claims.getSubject());
        } catch (NumberFormatException e) {
            unauthorized(response, "登录信息不合法");
            return;
        }

        UserAccount user = users.findById(userId).orElse(null);
        int ver = claims.get("ver", Integer.class) == null ? 0 : claims.get("ver", Integer.class);
        if (user == null || !"ACTIVE".equals(user.getStatus()) || user.getTokenVersion() != ver) {
            unauthorized(response, "账号状态已变化，请重新登录");
            return;
        }

        request.setAttribute(ATTR_USER, user);
        chain.doFilter(request, response);
    }

    private void unauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":401,\"message\":\"" + message + "\"}");
    }
}
