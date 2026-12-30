package org.aiagent.zsb.agent_backend.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.aiagent.zsb.agent_backend.user.UserAccount;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** 签发与校验 JWT，有效期默认 12 小时。 */
@Service
public class JwtService {

    private final SecretKey key;
    private final long ttlMillis;
    private final String issuer;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.expire-hours:12}") long expireHours,
            @Value("${app.jwt.issuer:zsb-agent}") String issuer) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttlMillis = expireHours * 3600_000L;
        this.issuer = issuer;
    }

    public long getTtlMillis() {
        return ttlMillis;
    }

    public String issue(UserAccount user) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(String.valueOf(user.getId()))
                .issuer(issuer)
                .claim("username", user.getUsername())
                .claim("ver", user.getTokenVersion())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(ttlMillis)))
                .signWith(key)
                .compact();
    }

    /** 校验签名、发行方与过期时间，失败抛 JwtException */
    public Claims parse(String token) {
        Jws<Claims> jws = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(issuer)
                .build()
                .parseSignedClaims(token);
        return jws.getPayload();
    }

    public long ttlSecondsOf(Claims claims) {
        long left = claims.getExpiration().getTime() - System.currentTimeMillis();
        return Math.max(left / 1000, 0);
    }
}
