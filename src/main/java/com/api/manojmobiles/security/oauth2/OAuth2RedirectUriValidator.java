package com.api.manojmobiles.security.oauth2;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Validates frontend OAuth2 callback redirect URIs against an explicit allowlist
 * so open-redirect attacks are prevented while allowing both production and local dev origins.
 */
@Slf4j
@Component
public class OAuth2RedirectUriValidator {

    private final String defaultRedirectUri;
    private final String defaultFailureUri;
    private final List<String> authorizedRedirectUris;

    public OAuth2RedirectUriValidator(
            @Value("${app.oauth2.default-redirect-uri:https://emistore.in/auth/google/callback}") String defaultRedirectUri,
            @Value("${app.oauth2.default-failure-uri:https://emistore.in/auth}") String defaultFailureUri,
            @Value("${app.oauth2.authorized-redirect-uris:https://emistore.in/auth/google/callback,https://www.emistore.in/auth/google/callback,http://localhost:3000/auth/google/callback,http://localhost:5173/auth/google/callback}") String authorizedRedirectUrisCsv) {
        this.defaultRedirectUri = defaultRedirectUri != null && !defaultRedirectUri.isBlank()
                ? defaultRedirectUri.trim()
                : "https://emistore.in/auth/google/callback";
        this.defaultFailureUri = defaultFailureUri != null && !defaultFailureUri.isBlank()
                ? defaultFailureUri.trim()
                : "https://emistore.in/auth";
        this.authorizedRedirectUris = Arrays.stream((authorizedRedirectUrisCsv != null ? authorizedRedirectUrisCsv : "").split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toList());
    }

    public boolean isAuthorizedRedirectUri(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        try {
            URI clientUri = URI.create(candidate.trim());
            if (clientUri.getScheme() == null || clientUri.getHost() == null) {
                return false;
            }
            for (String allowed : authorizedRedirectUris) {
                URI allowedUri = URI.create(allowed);
                if (matchesOriginAndPath(clientUri, allowedUri)) {
                    return true;
                }
            }
        } catch (IllegalArgumentException ex) {
            log.warn("Invalid redirect_uri provided in OAuth2 request: {}", candidate);
        }
        return false;
    }

    public String resolveAuthorizedRedirectUri(Optional<String> candidate) {
        if (candidate != null && candidate.isPresent()) {
            String trimmed = candidate.get().trim();
            if (isAuthorizedRedirectUri(trimmed)) {
                return trimmed;
            }
            log.warn("Rejected unauthorized OAuth2 redirect_uri '{}', falling back to default '{}'",
                    trimmed, defaultRedirectUri);
        }
        return defaultRedirectUri;
    }

    public String resolveFailureRedirectUri(Optional<String> candidateRedirectUri) {
        if (candidateRedirectUri != null && candidateRedirectUri.isPresent()) {
            String trimmed = candidateRedirectUri.get().trim();
            if (isAuthorizedRedirectUri(trimmed)) {
                try {
                    URI uri = URI.create(trimmed);
                    StringBuilder origin = new StringBuilder();
                    origin.append(uri.getScheme().toLowerCase(Locale.ROOT)).append("://").append(uri.getHost());
                    if (uri.getPort() != -1) {
                        origin.append(":").append(uri.getPort());
                    }
                    origin.append("/auth");
                    return origin.toString();
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return defaultFailureUri;
    }

    private boolean matchesOriginAndPath(URI clientUri, URI allowedUri) {
        if (!clientUri.getScheme().equalsIgnoreCase(allowedUri.getScheme())) {
            return false;
        }
        if (!clientUri.getHost().equalsIgnoreCase(allowedUri.getHost())) {
            return false;
        }
        int clientPort = effectivePort(clientUri);
        int allowedPort = effectivePort(allowedUri);
        if (clientPort != allowedPort) {
            return false;
        }
        String clientPath = normalizePath(clientUri.getPath());
        String allowedPath = normalizePath(allowedUri.getPath());
        return clientPath.equals(allowedPath);
    }

    private int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private String normalizePath(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        if (path.length() > 1 && path.endsWith("/")) {
            return path.substring(0, path.length() - 1);
        }
        return path;
    }
}
