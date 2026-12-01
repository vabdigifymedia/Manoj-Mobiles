package com.api.manojmobiles.security.oauth2;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Stateless cookie-backed AuthorizationRequestRepository for OAuth2 login.
 * Eliminates reliance on in-memory JSESSIONID HTTP sessions across redirects and restarts,
 * while also persisting and HMAC-signing the OAuth2 state and validated frontend redirect_uri.
 */
@Slf4j
@Component
public class HttpCookieOAuth2AuthorizationRequestRepository
        implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    public static final String OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME = "oauth2_auth_request";
    public static final String REDIRECT_URI_PARAM_COOKIE_NAME = "redirect_uri";
    private static final int COOKIE_EXPIRE_SECONDS = 180;

    private final OAuth2RedirectUriValidator redirectUriValidator;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final byte[] hmacSecretBytes;

    public HttpCookieOAuth2AuthorizationRequestRepository(
            OAuth2RedirectUriValidator redirectUriValidator,
            @Value("${app.jwt.secret:defaultSecretKeyForDevelopmentWhichShouldBeLongEnoughForHS256AndNotBeUsedInProd}") String hmacSecret) {
        this.redirectUriValidator = redirectUriValidator;
        String effectiveSecret = (hmacSecret != null && !hmacSecret.isBlank())
                ? hmacSecret
                : "default-oauth2-cookie-hmac-secret";
        this.hmacSecretBytes = effectiveSecret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        return getCookieValue(request, OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME)
                .map(this::deserializeAuthorizationRequest)
                .orElse(null);
    }

    @Override
    public void saveAuthorizationRequest(
            OAuth2AuthorizationRequest authorizationRequest,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (authorizationRequest == null) {
            removeAuthorizationRequestCookies(request, response);
            return;
        }

        String serialized = serializeAuthorizationRequest(authorizationRequest);
        addCookie(request, response, OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME, serialized, COOKIE_EXPIRE_SECONDS);

        String redirectUriAfterLogin = request.getParameter(REDIRECT_URI_PARAM_COOKIE_NAME);
        if (StringUtils.hasText(redirectUriAfterLogin)
                && redirectUriValidator.isAuthorizedRedirectUri(redirectUriAfterLogin)) {
            addCookie(request, response, REDIRECT_URI_PARAM_COOKIE_NAME, redirectUriAfterLogin.trim(), COOKIE_EXPIRE_SECONDS);
        } else {
            deleteCookie(request, response, REDIRECT_URI_PARAM_COOKIE_NAME);
        }
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(
            HttpServletRequest request,
            HttpServletResponse response) {
        OAuth2AuthorizationRequest authorizationRequest = loadAuthorizationRequest(request);
        deleteCookie(request, response, OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME);
        // Keep redirect_uri cookie intact until success/failure handler finishes reading it
        return authorizationRequest;
    }

    public Optional<String> getRedirectUriFromCookie(HttpServletRequest request) {
        return getCookieValue(request, REDIRECT_URI_PARAM_COOKIE_NAME);
    }

    public void removeAuthorizationRequestCookies(HttpServletRequest request, HttpServletResponse response) {
        deleteCookie(request, response, OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME);
        deleteCookie(request, response, REDIRECT_URI_PARAM_COOKIE_NAME);
    }

    private Optional<String> getCookieValue(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && StringUtils.hasText(cookie.getValue())) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    private void addCookie(
            HttpServletRequest request,
            HttpServletResponse response,
            String name,
            String value,
            int maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .path("/")
                .httpOnly(true)
                .secure(isSecureRequest(request))
                .sameSite("Lax")
                .maxAge(maxAgeSeconds)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void deleteCookie(HttpServletRequest request, HttpServletResponse response, String name) {
        ResponseCookie cookie = ResponseCookie.from(name, "")
                .path("/")
                .httpOnly(true)
                .secure(isSecureRequest(request))
                .sameSite("Lax")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private boolean isSecureRequest(HttpServletRequest request) {
        if (request.isSecure()) {
            return true;
        }
        String forwardedProto = request.getHeader("X-Forwarded-Proto");
        return "https".equalsIgnoreCase(forwardedProto);
    }

    private String serializeAuthorizationRequest(OAuth2AuthorizationRequest authRequest) {
        try {
            StoredOAuth2Request payload = new StoredOAuth2Request(
                    authRequest.getAuthorizationUri(),
                    authRequest.getClientId(),
                    authRequest.getRedirectUri(),
                    authRequest.getScopes(),
                    authRequest.getState(),
                    authRequest.getAuthorizationRequestUri(),
                    authRequest.getAdditionalParameters(),
                    authRequest.getAttributes()
            );
            String json = objectMapper.writeValueAsString(payload);
            String encodedPayload = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(json.getBytes(StandardCharsets.UTF_8));
            String sig = sign(encodedPayload);
            return encodedPayload + "." + sig;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize OAuth2 authorization request", ex);
        }
    }

    private OAuth2AuthorizationRequest deserializeAuthorizationRequest(String cookieValue) {
        try {
            String[] parts = cookieValue.split("\\.", 2);
            if (parts.length != 2) {
                log.warn("Malformed OAuth2 cookie value");
                return null;
            }
            String encodedPayload = parts[0];
            String providedSig = parts[1];
            String expectedSig = sign(encodedPayload);
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    providedSig.getBytes(StandardCharsets.UTF_8))) {
                log.warn("OAuth2 cookie signature mismatch");
                return null;
            }

            byte[] jsonBytes = Base64.getUrlDecoder().decode(encodedPayload);
            StoredOAuth2Request dto = objectMapper.readValue(jsonBytes, new TypeReference<>() {});
            return OAuth2AuthorizationRequest.authorizationCode()
                    .authorizationUri(dto.getAuthorizationUri())
                    .clientId(dto.getClientId())
                    .redirectUri(dto.getRedirectUri())
                    .scopes(dto.getScopes() != null ? dto.getScopes() : Collections.emptySet())
                    .state(dto.getState())
                    .authorizationRequestUri(dto.getAuthorizationRequestUri())
                    .additionalParameters(dto.getAdditionalParameters() != null ? dto.getAdditionalParameters() : Collections.emptyMap())
                    .attributes(dto.getAttributes() != null ? dto.getAttributes() : Collections.emptyMap())
                    .build();
        } catch (Exception ex) {
            log.warn("Failed to deserialize OAuth2 authorization request cookie: {}", ex.getMessage());
            return null;
        }
    }

    private String sign(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(hmacSecretBytes, "HmacSHA256"));
        byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    private static class StoredOAuth2Request {
        private String authorizationUri;
        private String clientId;
        private String redirectUri;
        private Set<String> scopes;
        private String state;
        private String authorizationRequestUri;
        private Map<String, Object> additionalParameters;
        private Map<String, Object> attributes;
    }
}
