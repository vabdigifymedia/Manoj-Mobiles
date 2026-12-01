package com.api.manojmobiles.security.oauth2;

import com.api.manojmobiles.entity.User;
import com.api.manojmobiles.entity.enums.Role;
import com.api.manojmobiles.entity.enums.UserStatus;
import com.api.manojmobiles.repository.UserRepository;
import com.api.manojmobiles.security.JwtTokenProvider;
import com.api.manojmobiles.service.RefreshTokenService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

/**
 * Completes Google OAuth2/OIDC login by provisioning or matching the User account,
 * minting our standard JWT access + Redis refresh tokens, clearing OAuth cookies,
 * and issuing a 302 redirect back to the validated frontend callback URL.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuth2AuthenticationSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final UserRepository userRepository;
    private final JwtTokenProvider tokenProvider;
    private final RefreshTokenService refreshTokenService;
    private final HttpCookieOAuth2AuthorizationRequestRepository authorizationRequestRepository;
    private final OAuth2RedirectUriValidator redirectUriValidator;

    @Override
    @Transactional
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {

        Optional<String> redirectUriCookie = authorizationRequestRepository.getRedirectUriFromCookie(request);

        try {
            Object principalObj = authentication.getPrincipal();
            if (!(principalObj instanceof OAuth2User oAuth2User)) {
                redirectWithError(request, response, redirectUriCookie, "Unsupported OAuth2 principal");
                return;
            }

            String rawEmail = extractEmail(oAuth2User);
            if (rawEmail == null || rawEmail.isBlank()) {
                redirectWithError(request, response, redirectUriCookie, "Email permission is required from Google");
                return;
            }

            String email = rawEmail.trim().toLowerCase(Locale.ROOT);
            String name = extractName(oAuth2User);
            String picture = extractAttribute(oAuth2User, "picture");

            User user = userRepository.findByEmailIgnoreCase(email).orElse(null);
            if (user == null) {
                user = User.builder()
                        .name(name)
                        .email(email)
                        .phone(null)
                        .passwordHash(null)
                        .role(Role.CUSTOMER)
                        .status(UserStatus.ACTIVE)
                        .emailVerified(true)
                        .avatarUrl(picture)
                        .authProvider("GOOGLE")
                        .createdAt(LocalDateTime.now())
                        .updatedAt(LocalDateTime.now())
                        .build();
                user = userRepository.save(user);
                log.info("Registered new customer via Google OAuth2: {} (userId={})", email, user.getId());
            } else {
                if (user.getStatus() == UserStatus.BLOCKED) {
                    redirectWithError(request, response, redirectUriCookie, "Account is blocked. Please contact support.");
                    return;
                }
                user.setEmailVerified(true);
                if (picture != null && !picture.isBlank()) {
                    user.setAvatarUrl(picture);
                }
                if ((user.getName() == null || user.getName().isBlank() || "Customer".equals(user.getName()))
                        && name != null && !name.isBlank()) {
                    user.setName(name);
                }
                if (user.getAuthProvider() == null || user.getAuthProvider().isBlank()) {
                    user.setAuthProvider("GOOGLE");
                }
                user.setUpdatedAt(LocalDateTime.now());
                user = userRepository.save(user);
                log.info("Authenticated existing user via Google OAuth2: {} (userId={}, role={})",
                        email, user.getId(), user.getRole());
            }

            String identifier = (user.getEmail() != null && !user.getEmail().isBlank())
                    ? user.getEmail()
                    : user.getPhone();
            String jwt = tokenProvider.generateToken(identifier);
            String refreshToken = refreshTokenService.createRefreshToken(user.getId());

            String callbackBase = redirectUriValidator.resolveAuthorizedRedirectUri(redirectUriCookie);
            String separator = callbackBase.contains("?") ? "&" : "?";
            String targetUrl = callbackBase + separator
                    + "token=" + urlEncode(jwt)
                    + "&refreshToken=" + urlEncode(refreshToken)
                    + "&userId=" + urlEncode(user.getId().toString())
                    + "&name=" + urlEncode(user.getName() != null ? user.getName() : "Customer")
                    + "&role=" + urlEncode(user.getRole().name());

            clearCookiesAndAttributes(request, response);
            getRedirectStrategy().sendRedirect(request, response, targetUrl);
        } catch (Exception ex) {
            log.error("Unexpected error during Google OAuth2 success handling: {}", ex.getMessage(), ex);
            redirectWithError(request, response, redirectUriCookie, "Google authentication failed. Please try again.");
        }
    }

    private void redirectWithError(
            HttpServletRequest request,
            HttpServletResponse response,
            Optional<String> redirectUriCookie,
            String message) throws IOException {
        clearCookiesAndAttributes(request, response);
        String failureBase = redirectUriValidator.resolveFailureRedirectUri(redirectUriCookie);
        String separator = failureBase.contains("?") ? "&" : "?";
        String targetUrl = failureBase + separator + "error=" + urlEncode(message);
        getRedirectStrategy().sendRedirect(request, response, targetUrl);
    }

    private void clearCookiesAndAttributes(HttpServletRequest request, HttpServletResponse response) {
        clearAuthenticationAttributes(request);
        authorizationRequestRepository.removeAuthorizationRequestCookies(request, response);
    }

    private String extractEmail(OAuth2User oAuth2User) {
        if (oAuth2User instanceof OidcUser oidcUser && oidcUser.getEmail() != null) {
            return oidcUser.getEmail();
        }
        return extractAttribute(oAuth2User, "email");
    }

    private String extractName(OAuth2User oAuth2User) {
        String name = extractAttribute(oAuth2User, "name");
        if (name != null && !name.isBlank()) {
            return name.trim();
        }
        if (oAuth2User instanceof OidcUser oidcUser && oidcUser.getFullName() != null && !oidcUser.getFullName().isBlank()) {
            return oidcUser.getFullName().trim();
        }
        String given = extractAttribute(oAuth2User, "given_name");
        String family = extractAttribute(oAuth2User, "family_name");
        if (given != null && !given.isBlank()) {
            return (given.trim() + (family != null && !family.isBlank() ? " " + family.trim() : "")).trim();
        }
        return "Customer";
    }

    private String extractAttribute(OAuth2User oAuth2User, String key) {
        Object val = oAuth2User.getAttribute(key);
        return val != null ? val.toString() : null;
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value != null ? value : "", StandardCharsets.UTF_8).replace("+", "%20");
    }
}
