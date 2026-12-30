package org.aiagent.zsb.agent_backend.auth;

import io.jsonwebtoken.Claims;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import org.aiagent.zsb.agent_backend.user.UserAccount;
import org.aiagent.zsb.agent_backend.user.UserAccountRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserAccountRepository users;
    private final PasswordResetStore resets;
    private final JwtService jwtService;
    private final TokenStore tokenStore;
    private final PasswordEncoder passwordEncoder;
    private final PasswordHasher passwordHasher;
    private final SecureRandom random = new SecureRandom();
    private final long resetTtlSeconds;
    private final long resendSeconds;

    public AuthService(
            UserAccountRepository users,
            PasswordResetStore resets,
            JwtService jwtService,
            TokenStore tokenStore,
            PasswordEncoder passwordEncoder,
            PasswordHasher passwordHasher,
            @Value("${app.auth.reset-code-ttl-seconds:150}") long resetTtlSeconds,
            @Value("${app.auth.reset-resend-seconds:150}") long resendSeconds) {
        this.users = users;
        this.resets = resets;
        this.jwtService = jwtService;
        this.tokenStore = tokenStore;
        this.passwordEncoder = passwordEncoder;
        this.passwordHasher = passwordHasher;
        this.resetTtlSeconds = Math.max(resetTtlSeconds, 30);
        this.resendSeconds = Math.max(resendSeconds, 30);
    }

    public long ttlSeconds() {
        return resetTtlSeconds;
    }

    /** 两次发码之间要等的秒数，前端倒计时用同一个值 */
    public long resendSeconds() {
        return resendSeconds;
    }

    /**
     * 发送结果：status 为 SENT / COOLDOWN / UNKNOWN。
     * 只有 SENT 带验证码；COOLDOWN 带还需等多少秒。
     */
    public record ForgotResult(String status, String code, String email, long retryAfter) {}

    public record LoginResult(String token, long expiresIn, UserAccount user) {}

    /**
     * @param clientHash 前端算好的 sha256(用户名小写 + ":" + 密码)，明文不会到达这里
     */
    public Optional<LoginResult> login(String username, String clientHash) {
        if (!passwordHasher.isClientHash(clientHash)) return Optional.empty();
        UserAccount user = users.findByUsername(username).orElse(null);
        if (user == null || !"ACTIVE".equals(user.getStatus())) return Optional.empty();
        if (!passwordEncoder.matches(clientHash, user.getPasswordHash())) return Optional.empty();
        return Optional.of(new LoginResult(jwtService.issue(user), jwtService.getTtlMillis() / 1000, user));
    }

    /**
     * 生成 6 位验证码，只存哈希；明文只交给发邮件那条路。
     *
     * <p>找回密码只认邮箱：邮箱必须已经在账号上绑好，没绑过就当查不到，
     * 不通过「第一次输入就绑上」的方式让人试别人的账号。
     * 两次发送之间至少隔 resendSeconds 秒，重发间隔由服务端按 created_at 判定。
     */
    @Transactional
    public ForgotResult forgot(String email) {
        String normalized = normalizeEmail(email);
        if (normalized == null) {
            return new ForgotResult("UNKNOWN", null, null, 0);
        }
        UserAccount user = users.findByEmailIgnoreCase(normalized).orElse(null);
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            return new ForgotResult("UNKNOWN", null, null, 0);
        }

        long wait = resets.cooldownSeconds(user.getId());
        if (wait > 0) {
            return new ForgotResult("COOLDOWN", null, normalized, wait);
        }

        String code = String.format("%06d", random.nextInt(1_000_000));
        resets.save(user.getId(), sha256(user.getId() + ":" + code), resetTtlSeconds, resendSeconds);
        return new ForgotResult("SENT", code, normalized, 0);
    }

    @Transactional
    public boolean reset(String email, String code, String newPasswordHash) {
        if (!passwordHasher.isClientHash(newPasswordHash)) return false;
        String normalized = normalizeEmail(email);
        if (normalized == null || code == null || code.isBlank()) return false;
        UserAccount user = users.findByEmailIgnoreCase(normalized).orElse(null);
        if (user == null) return false;

        // 用掉就删：验证码对得上才往下走，一个码只能改一次密码
        if (!resets.consume(user.getId(), sha256(user.getId() + ":" + code))) return false;

        user.setPasswordHash(passwordEncoder.encode(newPasswordHash));
        // 版本 +1：该账号此前签发的 token 全部作废
        user.setTokenVersion(user.getTokenVersion() + 1);
        user.setUpdatedAt(Instant.now());
        users.save(user);
        return true;
    }



    /** 绑定/换绑邮箱：找回密码只有这一条路，所以邮箱必须能改 */
    public enum EmailBindResult { OK, INVALID, TAKEN }

    @Transactional
    public EmailBindResult bindEmail(long userId, String email) {
        String normalized = normalizeEmail(email);
        if (normalized == null) return EmailBindResult.INVALID;
        UserAccount user = users.findById(userId).orElse(null);
        if (user == null) return EmailBindResult.INVALID;
        if (users.existsByEmailIgnoreCaseAndIdNot(normalized, userId)) return EmailBindResult.TAKEN;
        user.setEmail(normalized);
        user.setUpdatedAt(Instant.now());
        users.save(user);
        return EmailBindResult.OK;
    }

    /** 邮箱统一小写去空格，格式不对返回 null */
    private static String normalizeEmail(String email) {
        if (email == null) return null;
        String value = email.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.length() < 6 || value.length() > 120) return null;
        int at = value.indexOf('@');
        if (at <= 0 || at != value.lastIndexOf('@')) return null;
        int dot = value.indexOf('.', at);
        if (dot <= at + 1 || dot == value.length() - 1) return null;
        return value;
    }

    public void logout(String token) {
        try {
            Claims claims = jwtService.parse(token);
            tokenStore.blacklist(claims.getId(), jwtService.ttlSecondsOf(claims));
        } catch (Exception ignored) {
            // token 已过期或非法，登出视为成功
        }
    }

    private String sha256(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
