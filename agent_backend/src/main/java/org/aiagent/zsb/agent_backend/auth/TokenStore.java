package org.aiagent.zsb.agent_backend.auth;

/**
 * 登出黑名单：只记「已经作废的 jti 还剩多少秒有效」，过期自己消失。
 *
 * <p>有效的 token 不存：签发时间、过期时间都在 JWT 里，验签 + 看时间就够，
 * 库里多存一份只是重复记账。刷新（滑动续期）也不记账，旧 token 到期自然失效。
 */
public interface TokenStore {

    void blacklist(String jti, long ttlSeconds);

    boolean isBlacklisted(String jti);
}
