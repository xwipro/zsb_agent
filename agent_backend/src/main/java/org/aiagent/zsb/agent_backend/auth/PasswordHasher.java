package org.aiagent.zsb.agent_backend.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 前端先把密码散列一次再发，后端拿到的永远不是明文。
 *
 * <p>散列规则：{@code sha256(用户名小写 + ":" + 明文密码)}，输出 64 位小写 hex。
 * 把用户名拼进去当盐，同一个密码在不同账号下散列值不同，
 * 抓到一个散列值不能直接拿去登别的账号，也挡住了通用彩虹表。
 *
 * <p>后端再把这段 hex 交给 Argon2 存库（见 {@link ClientHashPasswordEncoder}），
 * 所以库里既没有明文、也没有能直接当密码用的散列值。
 */
@Component
public class PasswordHasher {

    private static final Pattern HEX64 = Pattern.compile("^[0-9a-f]{64}$");

    /** 前端提交的散列值格式：64 位小写 hex */
    public boolean isClientHash(String value) {
        return value != null && HEX64.matcher(value).matches();
    }

    public String normalize(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    /** 与前端 sha256(`${username.trim().toLowerCase()}:${password}`) 完全一致，服务端只在种子/迁移时用 */
    public String clientHash(String username, String rawPassword) {
        return sha256Hex(normalize(username) + ":" + rawPassword);
    }

    private String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
