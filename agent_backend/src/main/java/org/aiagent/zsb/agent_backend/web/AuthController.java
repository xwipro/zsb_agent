package org.aiagent.zsb.agent_backend.web;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Map;
import org.aiagent.zsb.agent_backend.auth.AuthService;
import org.aiagent.zsb.agent_backend.auth.JwtAuthFilter;
import org.aiagent.zsb.agent_backend.auth.LoginThrottle;
import org.aiagent.zsb.agent_backend.auth.MailCodeSender;
import org.aiagent.zsb.agent_backend.auth.PasswordHasher;
import org.aiagent.zsb.agent_backend.user.ProfileService;
import org.aiagent.zsb.agent_backend.user.UserAccount;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final AuthService authService;
    private final LoginThrottle throttle;
    private final PasswordHasher passwordHasher;
    private final MailCodeSender mail;
    private final ProfileService profiles;
    private final boolean returnResetCode;

    public AuthController(
            AuthService authService,
            LoginThrottle throttle,
            PasswordHasher passwordHasher,
            MailCodeSender mail,
            ProfileService profiles,
            @Value("${app.auth.return-reset-code:false}") boolean returnResetCode) {
        this.authService = authService;
        this.throttle = throttle;
        this.passwordHasher = passwordHasher;
        this.mail = mail;
        this.profiles = profiles;
        this.returnResetCode = returnResetCode;
    }

    /** password：值是前端算的 sha256(用户名小写:密码)，字段名保持普通，不对外暴露实现细节 */
    public record LoginRequest(String username, String password) {}

    /** 找回密码只填邮箱：验证码发到该账号绑定的邮箱 */
    public record ForgotRequest(String email) {}

    public record ResetRequest(String email, String code, String newPassword) {}

    public record EmailRequest(String email) {}

    /** 昵称：只改 app_user.display_name，不再塞进设置的那坨 JSON */
    public record ProfileRequest(String displayName) {}

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest req, HttpServletRequest request) {
        if (req.username() == null || req.username().isBlank()
                || req.password() == null || req.password().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("code", 400, "message", "请输入账号和密码"));
        }
        if (!passwordHasher.isClientHash(req.password())) {
            // 长度不对就当作密码错误，不告诉调用方「要散列」
            return ResponseEntity.status(401).body(Map.of("code", 401, "message", "账号或密码不正确"));
        }

        String username = req.username().trim();
        String ipKey = "ip:" + clientIp(request);
        String userKey = "user:" + username.toLowerCase();

        // 先看是否还在锁里，锁着就不放行
        long wait = Math.max(throttle.lockedSeconds(ipKey), throttle.lockedSeconds(userKey));
        if (wait > 0) {
            return tooMany(wait, "登录太频繁");
        }

        // 每次尝试两个维度都计数：同 IP 换账号、同账号换 IP 都绕不过去
        long hitIp = throttle.hit(ipKey);
        long hitUser = throttle.hit(userKey);
        long locked = Math.max(hitIp, hitUser);
        if (locked > 0) {
            return tooMany(locked, "登录太频繁");
        }

        Optional<AuthService.LoginResult> result =
                authService.login(username, req.password());
        if (result.isEmpty()) {
            return ResponseEntity.status(401).body(Map.of("code", 401, "message", "账号或密码不正确"));
        }

        AuthService.LoginResult login = result.get();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", login.token());
        body.put("expiresIn", login.expiresIn());
        body.put("user", profile(login.user()));
        return ResponseEntity.ok(body);
    }

    private ResponseEntity<?> tooMany(long seconds, String what) {
        long minutes = Math.max(1, (seconds + 59) / 60);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 429);
        body.put("message", what + "，请 " + minutes + " 分钟后再试");
        body.put("retryAfter", seconds);
        return ResponseEntity.status(429)
                .header("Retry-After", String.valueOf(seconds))
                .body(body);
    }

    /** 直连取 remoteAddr；经代理时优先 X-Forwarded-For 第一段 */
    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String real = request.getHeader("X-Real-IP");
        if (real != null && !real.isBlank()) return real.trim();
        return request.getRemoteAddr();
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        String header = request.getHeader(JwtAuthFilter.HEADER);
        if (header != null && header.startsWith("Bearer ")) {
            authService.logout(header.substring(7).trim());
        }
        return Map.of("ok", true);
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest request) {
        UserAccount user = (UserAccount) request.getAttribute(JwtAuthFilter.ATTR_USER);
        return Map.of("user", profile(user));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgot(@RequestBody ForgotRequest req, HttpServletRequest request) {
        if (req.email() == null || !EMAIL.matcher(req.email().trim()).matches()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", 400, "message", "请填写完整的邮箱"));
        }

        String email = req.email().trim().toLowerCase();
        String ipKey = "forgot:ip:" + clientIp(request);
        String userKey = "forgot:mail:" + email;

        ResponseEntity<?> blocked = checkThrottle(ipKey, userKey, "请求验证码太频繁");
        if (blocked != null) return blocked;

        AuthService.ForgotResult result = authService.forgot(email);
        Map<String, Object> body = new LinkedHashMap<>();
        switch (result.status()) {
            case "UNKNOWN" -> {
                return ResponseEntity.badRequest()
                        .body(Map.of("code", 400, "message", "该邮箱未绑定账号，请先在设置里绑定邮箱"));
            }
            case "COOLDOWN" -> {
                body.put("code", 429);
                body.put("message", "验证码已发送，请 " + result.retryAfter() + " 秒后再试");
                body.put("retryAfter", result.retryAfter());
                return ResponseEntity.status(429)
                        .header("Retry-After", String.valueOf(result.retryAfter()))
                        .body(body);
            }
            default -> {
                boolean mailed = mail.sendCode(email, result.code(), authService.ttlSeconds());
                log.info("重置密码验证码：邮箱 {}，通道 {}，有效期 {} 秒",
                        maskEmail(email), mailed ? "mail" : "log", authService.ttlSeconds());
                body.put("sent", true);
                body.put("channel", mailed ? "mail" : "log");
                body.put("email", maskEmail(email));
                body.put("expireSeconds", authService.ttlSeconds());
                body.put("retryAfter", authService.resendSeconds());
                body.put("message", mailed
                        ? "验证码已发送到邮箱，请查看收件箱"
                        : "验证码已发送，请查收邮件");
                if (returnResetCode) body.put("devCode", result.code());
                return ResponseEntity.ok(body);
            }
        }
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> reset(@RequestBody ResetRequest req, HttpServletRequest request) {
        if (req.email() == null || !EMAIL.matcher(req.email().trim()).matches()
                || req.code() == null || req.code().isBlank()
                || !passwordHasher.isClientHash(req.newPassword())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", 400, "message", "请填写邮箱、验证码和新密码"));
        }

        String email = req.email().trim().toLowerCase();
        String ipKey = "reset:ip:" + clientIp(request);
        String userKey = "reset:mail:" + email;

        ResponseEntity<?> blocked = checkThrottle(ipKey, userKey, "重置请求太频繁");
        if (blocked != null) return blocked;

        boolean ok = authService.reset(email, req.code().trim(), req.newPassword());
        if (!ok) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", 400, "message", "验证码不正确或已过期"));
        }
        return ResponseEntity.ok(Map.of("ok", true, "message", "密码已重置，请重新登录"));
    }

    /** 登录后给自己绑邮箱或换绑，找回密码才能收到验证码 */
    @PutMapping("/email")
    public ResponseEntity<?> bindEmail(@RequestBody EmailRequest req, HttpServletRequest request) {
        UserAccount user = (UserAccount) request.getAttribute(JwtAuthFilter.ATTR_USER);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("code", 401, "message", "请先登录"));
        }
        AuthService.EmailBindResult result = authService.bindEmail(user.getId(), req.email());
        return switch (result) {
            case INVALID -> ResponseEntity.badRequest()
                    .body(Map.of("code", 400, "message", "邮箱格式不对"));
            case TAKEN -> ResponseEntity.status(409)
                    .body(Map.of("code", 409, "message", "该邮箱已被其他账号使用"));
            case OK -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("ok", true);
                body.put("email", req.email() == null ? null : maskEmail(req.email().trim().toLowerCase()));
                yield ResponseEntity.ok(body);
            }
        };
    }

    /** 登录后改昵称：直接写 app_user.display_name，换设备登录带得走 */
    @PutMapping("/profile")
    public ResponseEntity<?> updateProfile(@RequestBody ProfileRequest req, HttpServletRequest request) {
        UserAccount user = (UserAccount) request.getAttribute(JwtAuthFilter.ATTR_USER);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("code", 401, "message", "请先登录"));
        }
        try {
            String saved = profiles.updateDisplayName(user.getId(), req.displayName());
            return ResponseEntity.ok(Map.of("ok", true, "displayName", saved));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("code", 400, "message", e.getMessage()));
        }
    }

    /** 登录后换头像：文件落 upload 目录，库里只存 /upload/xxx 路径 */
    @PostMapping("/avatar")
    public ResponseEntity<?> uploadAvatar(@RequestParam("file") MultipartFile file,
                                          HttpServletRequest request) {
        UserAccount user = (UserAccount) request.getAttribute(JwtAuthFilter.ATTR_USER);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("code", 401, "message", "请先登录"));
        }
        try {
            String url = profiles.updateAvatar(user.getId(), file);
            return ResponseEntity.ok(Map.of("ok", true, "avatar", url));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("code", 400, "message", e.getMessage()));
        } catch (IOException e) {
            log.warn("头像保存失败：{}", e.getMessage());
            return ResponseEntity.status(500).body(Map.of("code", 500, "message", "头像保存失败，请稍后再试"));
        }
    }

    /** 两个维度都先看锁再计数；返回非 null 就是已经拦下 */
    private ResponseEntity<?> checkThrottle(String ipKey, String userKey, String what) {
        long wait = Math.max(throttle.lockedSeconds(ipKey), throttle.lockedSeconds(userKey));
        if (wait > 0) return tooMany(wait, what);

        long locked = Math.max(throttle.hit(ipKey), throttle.hit(userKey));
        if (locked > 0) return tooMany(locked, what);
        return null;
    }

    private static final java.util.regex.Pattern EMAIL =
            java.util.regex.Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$");

    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return "***" + (at > 0 ? email.substring(at) : "");
        return email.substring(0, 1) + "***" + email.substring(at);
    }

    /** 只回界面要用的字段：邮箱脱敏，角色不下发 */
    private Map<String, Object> profile(UserAccount user) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", user.getId());
        map.put("username", user.getUsername());
        map.put("displayName", user.getDisplayName());
        map.put("avatar", user.getAvatar());
        String email = user.getEmail();
        map.put("email", email == null || email.isBlank() ? null : maskEmail(email));
        return map;
    }
}
