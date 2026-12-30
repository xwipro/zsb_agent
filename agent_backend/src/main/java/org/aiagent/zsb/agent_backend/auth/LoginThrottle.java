package org.aiagent.zsb.agent_backend.auth;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 登录类接口的频率限制：同一来源（IP）与同一账号（或邮箱），一分钟最多 N 次。
 *
 * <p>全放 Redis：
 * <ul>
 *   <li>分钟计数 `zsb:rl:c:&lt;key&gt;`：INCR + 60 秒 TTL，窗口自己滚；</li>
 *   <li>锁定 `zsb:rl:l:&lt;key&gt;`：key 存在就是锁着，TTL 就是还剩多少秒；
 *       超限第一次 180 秒，反复撞按 2 倍往上加，封顶 3600；</li>
 *   <li>等级 `zsb:rl:v:&lt;key&gt;`：记连续撞了几轮，24 小时没再撞自动归零。</li>
 * </ul>
 * 不需要任何清理任务，也没有一张表。
 */
@Component
public class LoginThrottle {

    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);

    private static final String COUNT_PREFIX = "zsb:rl:c:";
    private static final String LOCK_PREFIX = "zsb:rl:l:";
    private static final String LEVEL_PREFIX = "zsb:rl:v:";

    private final StringRedisTemplate redis;
    private final int perMinute;
    private final int baseLockSeconds;
    private final int maxLockSeconds;
    private final int levelResetHours;

    public LoginThrottle(StringRedisTemplate redis,
                         @Value("${app.login-limit.per-minute:10}") int perMinute,
                         @Value("${app.login-limit.base-lock-seconds:180}") int baseLockSeconds,
                         @Value("${app.login-limit.max-lock-seconds:3600}") int maxLockSeconds,
                         @Value("${app.login-limit.level-reset-hours:24}") int levelResetHours) {
        this.redis = redis;
        this.perMinute = Math.max(perMinute, 1);
        this.baseLockSeconds = Math.max(baseLockSeconds, 30);
        this.maxLockSeconds = Math.max(maxLockSeconds, baseLockSeconds);
        this.levelResetHours = Math.max(levelResetHours, 1);
    }

    /** 还差多少秒解锁；0 表示当前没被锁 */
    public long lockedSeconds(String key) {
        if (key == null) return 0;
        Long ttl = redis.getExpire(LOCK_PREFIX + key, TimeUnit.SECONDS);
        return ttl == null || ttl < 0 ? 0 : ttl;
    }

    /**
     * 记一次尝试。返回 0 表示放行；大于 0 表示本次触发（或仍处于）锁定，值是剩余秒数。
     */
    public long hit(String key) {
        if (key == null) return 0;

        long locked = lockedSeconds(key);
        if (locked > 0) return locked;

        String countKey = COUNT_PREFIX + key;
        Long count = redis.opsForValue().increment(countKey);
        if (count != null && count == 1L) {
            redis.expire(countKey, Duration.ofMinutes(1));
        }
        if (count == null || count <= perMinute) return 0;

        // 超限：本分钟重新数，按连续撞的轮数翻倍上锁
        redis.delete(countKey);
        String levelKey = LEVEL_PREFIX + key;
        Long level = redis.opsForValue().increment(levelKey);
        if (level != null && level == 1L) {
            redis.expire(levelKey, Duration.ofHours(levelResetHours));
        }
        int step = level == null ? 0 : (int) Math.min(level - 1, 10);
        long seconds = Math.min(maxLockSeconds, (long) baseLockSeconds << step);

        redis.opsForValue().set(LOCK_PREFIX + key, "1", Duration.ofSeconds(seconds));
        log.warn("请求超限锁定：{}，第 {} 轮，锁定 {} 秒（一分钟 {} 次上限）",
                key, level, seconds, perMinute);
        return seconds;
    }
}
