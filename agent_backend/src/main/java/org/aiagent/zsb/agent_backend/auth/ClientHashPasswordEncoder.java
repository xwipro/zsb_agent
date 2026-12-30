package org.aiagent.zsb.agent_backend.auth;

import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 存库用的编码器：输入是前端已经 SHA-256 过的 64 位 hex，再套一层 Argon2id 加盐存库。
 *
 * <p>库里存的是 {@code {sha256-argon2}$argon2id$v=19$m=...}，两点好处：
 * 1）数据库泄露拿到的既不是明文，也不是能直接当密码提交的散列值；
 * 2）前缀标明算法，老格式（直接对明文做 Argon2）一眼能认出来，交给启动迁移升级。
 */
public class ClientHashPasswordEncoder implements PasswordEncoder {

    public static final String PREFIX = "{sha256-argon2}";

    private final Argon2PasswordEncoder argon2 = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();

    @Override
    public String encode(CharSequence clientHash) {
        return PREFIX + argon2.encode(clientHash);
    }

    @Override
    public boolean matches(CharSequence clientHash, String stored) {
        if (clientHash == null || stored == null || !stored.startsWith(PREFIX)) return false;
        return argon2.matches(clientHash, stored.substring(PREFIX.length()));
    }

    @Override
    public boolean upgradeEncoding(String stored) {
        return stored == null || !stored.startsWith(PREFIX);
    }
}
