package org.aiagent.zsb.agent_backend.auth;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 登出黑名单放 Redis：key 就是 jti，TTL 等于这枚 token 原本还剩的有效期。
 *
 * <p>不需要清理任务：TTL 到了 key 自己消失，正好等于「这枚 token 本来也过期了」。
 * Redis 开了 AOF，重启后已登出的 token 依然进不来。
 */
@Component
public class RedisTokenStore implements TokenStore {

    private static final String BLACKLIST_PREFIX = "zsb:jwt:blacklist:";

    private final StringRedisTemplate redis;

    public RedisTokenStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void blacklist(String jti, long ttlSeconds) {
        if (jti == null || jti.isBlank()) return;
        redis.opsForValue()
                .set(BLACKLIST_PREFIX + jti, "1", Duration.ofSeconds(Math.max(ttlSeconds, 1)));
    }

    @Override
    public boolean isBlacklisted(String jti) {
        if (jti == null) return false;
        return Boolean.TRUE.equals(redis.hasKey(BLACKLIST_PREFIX + jti));
    }
}
