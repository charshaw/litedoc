package com.litedoc.security;

import com.litedoc.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

@Service
public class JwtService {
    private final SecretKey key;
    private final int expiryDays;

    public JwtService(AppProperties properties) {
        byte[] secret = properties.getJwtSecret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("JWT_SECRET 长度至少需要 32 字节");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.expiryDays = properties.getJwtExpiryDays();
    }

    public String createUserToken(AuthUser user) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(user.getId())
                .claim("type", "user")
                .claim("login", user.getLoginName())
                .claim("role", user.getSystemRole())
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expiryDays * 24L * 3600L * 1000L))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    public String createShareAccessToken(String shareId, String shareToken) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(shareId)
                .claim("type", "share")
                .claim("token", shareToken)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 2L * 3600L * 1000L))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    public Claims parse(String token) {
        if (token == null || token.trim().isEmpty()) {
            return null;
        }
        try {
            return Jwts.parserBuilder().setSigningKey(key).build().parseClaimsJws(token).getBody();
        } catch (Exception ex) {
            return null;
        }
    }
}

