package com.api.manojmobiles.service.shiprocket;

import com.api.manojmobiles.config.ShiprocketProperties;
import com.api.manojmobiles.exception.BadRequestException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Map;

/**
 * Authenticates with Shiprocket API v2 (/auth/login) and caches the Bearer token in Redis
 * (with an in-memory fallback) for 9 days (Shiprocket tokens expire after 10 days).
 */
@Slf4j
@Service
public class ShiprocketAuthService {

    private static final String REDIS_TOKEN_KEY = "shiprocket:auth:token";
    private static final Duration TOKEN_TTL = Duration.ofDays(9);

    private final ShiprocketProperties properties;
    private final StringRedisTemplate stringRedisTemplate;
    private final RestTemplate restTemplate;

    private volatile String cachedTokenFallback;

    public ShiprocketAuthService(ShiprocketProperties properties, StringRedisTemplate stringRedisTemplate) {
        this.properties = properties;
        this.stringRedisTemplate = stringRedisTemplate;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(15_000);
        this.restTemplate = new RestTemplate(factory);
    }

    public boolean isConfigured() {
        return properties.isEnabled()
                && properties.getEmail() != null && !properties.getEmail().isBlank()
                && properties.getPassword() != null && !properties.getPassword().isBlank();
    }

    public String getToken() {
        if (!isConfigured()) {
            throw new BadRequestException("Shiprocket integration is disabled or credentials are not configured");
        }

        try {
            if (stringRedisTemplate != null) {
                String redisToken = stringRedisTemplate.opsForValue().get(REDIS_TOKEN_KEY);
                if (redisToken != null && !redisToken.isBlank()) {
                    return redisToken;
                }
            }
        } catch (Exception ex) {
            log.warn("Redis read failed for Shiprocket token, using in-memory/login: {}", ex.getMessage());
        }

        if (cachedTokenFallback != null && !cachedTokenFallback.isBlank()) {
            return cachedTokenFallback;
        }

        return loginAndCacheToken();
    }

    public synchronized String refreshToken() {
        invalidateToken();
        return loginAndCacheToken();
    }

    public void invalidateToken() {
        cachedTokenFallback = null;
        try {
            if (stringRedisTemplate != null) {
                stringRedisTemplate.delete(REDIS_TOKEN_KEY);
            }
        } catch (Exception ex) {
            log.warn("Redis delete failed for Shiprocket token: {}", ex.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private synchronized String loginAndCacheToken() {
        String url = properties.getBaseUrl() + "/auth/login";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, String> body = Map.of(
                "email", properties.getEmail().trim(),
                "password", properties.getPassword()
        );

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(url, new HttpEntity<>(body, headers), Map.class);
            Map<String, Object> respBody = response.getBody();
            if (respBody == null || respBody.get("token") == null) {
                throw new BadRequestException("Shiprocket auth succeeded without a token in response");
            }
            String token = respBody.get("token").toString();
            cachedTokenFallback = token;
            try {
                if (stringRedisTemplate != null) {
                    stringRedisTemplate.opsForValue().set(REDIS_TOKEN_KEY, token, TOKEN_TTL);
                }
            } catch (Exception ex) {
                log.warn("Failed to cache Shiprocket token in Redis: {}", ex.getMessage());
            }
            log.info("Authenticated with Shiprocket API v2 and cached bearer token");
            return token;
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Shiprocket login failed: {}", ex.getMessage());
            throw new BadRequestException("Failed to authenticate with Shiprocket: " + ex.getMessage());
        }
    }
}
