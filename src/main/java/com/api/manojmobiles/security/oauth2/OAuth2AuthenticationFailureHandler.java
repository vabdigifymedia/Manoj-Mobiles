package com.api.manojmobiles.security.oauth2;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Handles Google OAuth2 failures without ever falling back to Spring Security's default /login?error.
 * Always logs the full exception and 302-redirects to the frontend /auth?error=... URL.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuth2AuthenticationFailureHandler extends SimpleUrlAuthenticationFailureHandler {

    private final HttpCookieOAuth2AuthorizationRequestRepository authorizationRequestRepository;
    private final OAuth2RedirectUriValidator redirectUriValidator;

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {

        log.error("Google OAuth2 authentication failed for URI [{}]: {}",
                request.getRequestURI(), exception.getMessage(), exception);

        Optional<String> redirectUriCookie = authorizationRequestRepository.getRedirectUriFromCookie(request);
        String failureBase = redirectUriValidator.resolveFailureRedirectUri(redirectUriCookie);

        String errorMessage = resolveErrorMessage(request, exception);
        String encodedError = URLEncoder.encode(errorMessage, StandardCharsets.UTF_8).replace("+", "%20");
        String separator = failureBase.contains("?") ? "&" : "?";
        String targetUrl = failureBase + separator + "error=" + encodedError;

        authorizationRequestRepository.removeAuthorizationRequestCookies(request, response);
        getRedirectStrategy().sendRedirect(request, response, targetUrl);
    }

    private String resolveErrorMessage(HttpServletRequest request, AuthenticationException exception) {
        String queryErrorDesc = request.getParameter("error_description");
        if (queryErrorDesc != null && !queryErrorDesc.isBlank()) {
            return queryErrorDesc;
        }
        String queryErr = request.getParameter("error");
        if (queryErr != null && !queryErr.isBlank()) {
            return queryErr;
        }
        if (exception instanceof OAuth2AuthenticationException oauthEx && oauthEx.getError() != null) {
            String desc = oauthEx.getError().getDescription();
            if (desc != null && !desc.isBlank()) {
                return desc;
            }
            String code = oauthEx.getError().getErrorCode();
            if (code != null && !code.isBlank()) {
                return code;
            }
        }
        if (exception.getLocalizedMessage() != null && !exception.getLocalizedMessage().isBlank()) {
            return exception.getLocalizedMessage();
        }
        return "Google login failed";
    }
}
