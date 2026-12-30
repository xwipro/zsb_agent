package org.aiagent.zsb.agent_backend.auth;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 忘记密码的验证码放 Redis，两个 key：
 *
 * <ul>
 *   <li>`zsb:reset:code:&lt;userId&gt;`：验证码的哈希，TTL = 验证码有效期（默认 150 秒）；</li>
 *   <li>`zsb:reset:cd:&lt;userId&gt;`：重发冷却，TTL = 重发间隔（默认 150 秒），
 *       key 还在就说明还没到能重发的时候，剩余 TTL 就是要等的秒数。</li>
 * </ul>
 *
 * 不用定时任务清理：TTL 到点 key 自己消失，正好等于「验证码自动失效」。
 */
@Component
public class PasswordResetStore {

    private static final String CODE_PREFIX = "zsb:reset:code:";
    private static final String COOLDOWN_PREFIX = "zsb:reset:cd:";

    private final StringRedisTemplate redis;

    public PasswordResetStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 还差多少秒才能重发；0 表示现在就能发 */
    public long cooldownSeconds(long userId) {
        Long ttl = redis.getExpire(COOLDOWN_PREFIX + userId, TimeUnit.SECONDS);
        return ttl == null || ttl < 0 ? 0 : ttl;
    }

    /** 存一份新验证码，同时压上重发冷却 */
    public void save(long userId, String codeHash, long ttlSeconds, long resendSeconds) {
        String codeKey = CODE_PREFIX + userId;
        redis.opsForValue()
                .set(codeKey, codeHash, Duration.ofSeconds(Math.max(ttlSeconds, 30)));
        redis.opsForValue()
                .set(COOLDOWN_PREFIX + userId, "1", Duration.ofSeconds(Math.max(resendSeconds, 30)));
    }

    /** 验证码对得上就删掉（一个码只能改一次密码），对不上返回 false */
    public boolean consume(long userId, String codeHash) {
        String codeKey = CODE_PREFIX + userId;
        String saved = redis.opsForValue().get(codeKey);
        if (saved == null || !saved.equals(codeHash)) return false;
        redis.delete(codeKey);
        redis.delete(COOLDOWN_PREFIX + userId);
        return true;
    }

    public void clear(long userId) {
        redis.delete(CODE_PREFIX + userId);
        redis.delete(COOLDOWN_PREFIX + userId);
    }
}
