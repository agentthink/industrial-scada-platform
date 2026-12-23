package com.industrial.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Date;

/**
 * JWT 令牌签发与校验工具。
 */
@Component
public class JwtTokenProvider {
    private static final Logger log = LoggerFactory.getLogger(JwtTokenProvider.class);
    private static final String DEV_FALLBACK_SECRET = "industrial-platform-dev-jwt-secret-change-me";

    private final SecretKey secretKey;
    private final long expirationSeconds;

    public JwtTokenProvider(String secret, long expirationSeconds) {
        this(secret, expirationSeconds, false);
    }

    @Autowired
    public JwtTokenProvider(
        @Value("${platform.security.jwt-secret:" + DEV_FALLBACK_SECRET + "}") String secret,
        @Value("${platform.security.jwt-expiration-seconds:86400}") long expirationSeconds,
        @Value("${platform.security.auth-enabled:false}") boolean authEnabled
    ) {
        if (secret == null || secret.isBlank() || DEV_FALLBACK_SECRET.equals(secret)) {
            if (authEnabled) {
                throw new IllegalStateException("platform.security.jwt-secret must be explicitly configured when auth-enabled=true");
            }
            log.warn("Using default development jwt-secret; set PLATFORM_JWT_SECRET before production deployment.");
        }
        String effective = (secret == null || secret.isBlank()) ? DEV_FALLBACK_SECRET : secret;
        this.secretKey = Keys.hmacShaKeyFor(sha256(effective));
        this.expirationSeconds = expirationSeconds;
    }

    public String generateToken(String userId, String username, String role) {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(userId)
            .claim("username", username)
            .claim("role", role)
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(expirationSeconds)))
            .signWith(secretKey)
            .compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser()
            .verifyWith(secretKey)
            .build()
            .parseSignedClaims(token)
            .getPayload();
    }

    private static byte[] sha256(String input) {
        try {
            return MessageDigest.getInstance("SHA-256")
                .digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
