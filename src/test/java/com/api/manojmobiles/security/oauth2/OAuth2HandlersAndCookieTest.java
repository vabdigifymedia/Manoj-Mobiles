package com.api.manojmobiles.security.oauth2;

import com.api.manojmobiles.entity.User;
import com.api.manojmobiles.entity.enums.Role;
import com.api.manojmobiles.entity.enums.UserStatus;
import com.api.manojmobiles.repository.UserRepository;
import com.api.manojmobiles.security.JwtTokenProvider;
import com.api.manojmobiles.service.RefreshTokenService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OAuth2HandlersAndCookieTest {

    @Mock private UserRepository userRepository;
    @Mock private JwtTokenProvider tokenProvider;
    @Mock private RefreshTokenService refreshTokenService;

    private OAuth2RedirectUriValidator redirectUriValidator;
    private HttpCookieOAuth2AuthorizationRequestRepository cookieRepository;
    private OAuth2AuthenticationSuccessHandler successHandler;
    private OAuth2AuthenticationFailureHandler failureHandler;

    @BeforeEach
    void setUp() {
        redirectUriValidator = new OAuth2RedirectUriValidator(
                "https://emistore.in/auth/google/callback",
                "https://emistore.in/auth",
                "https://emistore.in/auth/google/callback,http://localhost:3000/auth/google/callback"
        );
        cookieRepository = new HttpCookieOAuth2AuthorizationRequestRepository(
                redirectUriValidator,
                "test-hmac-secret-key-at-least-32-characters-long"
        );
        successHandler = new OAuth2AuthenticationSuccessHandler(
                userRepository, tokenProvider, refreshTokenService, cookieRepository, redirectUriValidator
        );
        failureHandler = new OAuth2AuthenticationFailureHandler(cookieRepository, redirectUriValidator);
    }

    @Test
    @DisplayName("Cookie repository persists signed OAuth2 request + allowed redirect_uri and rejects tampering")
    void cookieRepository_savesLoadsAndValidates() {
        OAuth2AuthorizationRequest authRequest = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .clientId("google-client-id")
                .redirectUri("https://api.emistore.in/login/oauth2/code/google")
                .scopes(Set.of("openid", "profile", "email"))
                .state("state-123")
                .authorizationRequestUri("https://accounts.google.com/o/oauth2/v2/auth?state=state-123")
                .additionalParameters(Map.of("nonce", "hashed-nonce"))
                .attributes(Map.of("registration_id", "google", "nonce", "raw-nonce"))
                .build();

        MockHttpServletRequest saveReq = new MockHttpServletRequest();
        saveReq.addHeader("X-Forwarded-Proto", "https");
        saveReq.setParameter("redirect_uri", "http://localhost:3000/auth/google/callback");
        MockHttpServletResponse saveResp = new MockHttpServletResponse();

        cookieRepository.saveAuthorizationRequest(authRequest, saveReq, saveResp);

        List<String> setCookies = saveResp.getHeaders(HttpHeaders.SET_COOKIE);
        assertEquals(2, setCookies.size());
        assertTrue(setCookies.stream().anyMatch(c ->
                c.startsWith("oauth2_auth_request=") && c.contains("HttpOnly") && c.contains("SameSite=Lax") && c.contains("Secure")));
        assertTrue(setCookies.stream().anyMatch(c ->
                c.startsWith("redirect_uri=http://localhost:3000/auth/google/callback")));

        String rawAuthCookie = extractCookieValue(setCookies, "oauth2_auth_request");
        String rawRedirectCookie = extractCookieValue(setCookies, "redirect_uri");

        MockHttpServletRequest callbackReq = new MockHttpServletRequest();
        callbackReq.setCookies(
                new Cookie("oauth2_auth_request", rawAuthCookie),
                new Cookie("redirect_uri", rawRedirectCookie)
        );
        OAuth2AuthorizationRequest loaded = cookieRepository.loadAuthorizationRequest(callbackReq);

        assertNotNull(loaded);
        assertEquals("state-123", loaded.getState());
        assertEquals("google", loaded.getAttributes().get("registration_id"));
        assertEquals("raw-nonce", loaded.getAttributes().get("nonce"));
        assertEquals("http://localhost:3000/auth/google/callback",
                cookieRepository.getRedirectUriFromCookie(callbackReq).orElse(null));

        // Tampered cookie must fail HMAC check
        MockHttpServletRequest tamperedReq = new MockHttpServletRequest();
        tamperedReq.setCookies(new Cookie("oauth2_auth_request", rawAuthCookie + "tamper"));
        assertNull(cookieRepository.loadAuthorizationRequest(tamperedReq));

        // Unauthorized redirect_uri must be rejected
        assertEquals("https://emistore.in/auth/google/callback",
                redirectUriValidator.resolveAuthorizedRedirectUri(Optional.of("https://evil.example.com/steal")));
    }

    @Test
    @DisplayName("Success handler provisions new OidcUser without phone/password and redirects with JWT + refresh token")
    void successHandler_newOidcUser_createsUserAndRedirects() throws Exception {
        OidcIdToken idToken = new OidcIdToken(
                "google-id-token",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of(
                        "sub", "google-sub-123",
                        "email", "NewBuyer@Gmail.com",
                        "name", "Ankur Sharma",
                        "picture", "https://lh3.googleusercontent.com/avatar.jpg"
                )
        );
        DefaultOidcUser oidcUser = new DefaultOidcUser(
                List.of(new SimpleGrantedAuthority("ROLE_USER")), idToken);
        Authentication auth = new TestingAuthenticationToken(oidcUser, null, "ROLE_USER");

        UUID generatedId = UUID.randomUUID();
        when(userRepository.findByEmailIgnoreCase("newbuyer@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(generatedId);
            return u;
        });
        when(tokenProvider.generateToken("newbuyer@gmail.com")).thenReturn("jwt-access-token");
        when(refreshTokenService.createRefreshToken(generatedId)).thenReturn("redis-refresh-token");

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Forwarded-Proto", "https");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        successHandler.onAuthenticationSuccess(req, resp, auth);

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertEquals("newbuyer@gmail.com", saved.getEmail());
        assertEquals("Ankur Sharma", saved.getName());
        assertNull(saved.getPhone());
        assertNull(saved.getPasswordHash());
        assertEquals(Role.CUSTOMER, saved.getRole());
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertTrue(saved.getEmailVerified());

        assertEquals(302, resp.getStatus());
        assertEquals(
                "https://emistore.in/auth/google/callback?token=jwt-access-token&refreshToken=redis-refresh-token"
                        + "&userId=" + generatedId + "&name=Ankur%20Sharma&role=CUSTOMER",
                resp.getRedirectedUrl()
        );
    }

    @Test
    @DisplayName("Success handler reuses existing email account and honors whitelisted localhost redirect_uri")
    void successHandler_existingOAuth2User_reusesAccountAndLocalhostRedirect() throws Exception {
        DefaultOAuth2User oauth2User = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("sub", "sub-999", "email", "Existing@Example.com", "name", "Existing User"),
                "email"
        );
        Authentication auth = new TestingAuthenticationToken(oauth2User, null, "ROLE_USER");

        UUID existingId = UUID.randomUUID();
        User existing = User.builder()
                .id(existingId)
                .name("Existing User")
                .email("existing@example.com")
                .phone("9876543210")
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .build();

        when(userRepository.findByEmailIgnoreCase("existing@example.com")).thenReturn(Optional.of(existing));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(tokenProvider.generateToken("existing@example.com")).thenReturn("jwt-existing");
        when(refreshTokenService.createRefreshToken(existingId)).thenReturn("refresh-existing");

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setCookies(new Cookie("redirect_uri", "http://localhost:3000/auth/google/callback"));
        MockHttpServletResponse resp = new MockHttpServletResponse();

        successHandler.onAuthenticationSuccess(req, resp, auth);

        assertEquals(302, resp.getStatus());
        assertNotNull(resp.getRedirectedUrl());
        assertTrue(resp.getRedirectedUrl().startsWith("http://localhost:3000/auth/google/callback?token=jwt-existing"));
    }

    @Test
    @DisplayName("Failure handler redirects to frontend /auth?error=... and never /login?error")
    void failureHandler_redirectsToFrontendAuthError() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRequestURI("/login/oauth2/code/google");
        req.setParameter("error", "access_denied");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        failureHandler.onAuthenticationFailure(
                req,
                resp,
                new OAuth2AuthenticationException(new OAuth2Error("authorization_request_not_found"))
        );

        assertEquals(302, resp.getStatus());
        assertEquals("https://emistore.in/auth?error=access_denied", resp.getRedirectedUrl());
    }

    private String extractCookieValue(List<String> setCookieHeaders, String name) {
        return setCookieHeaders.stream()
                .filter(h -> h.startsWith(name + "="))
                .findFirst()
                .map(h -> h.substring(name.length() + 1).split(";", 2)[0])
                .orElseThrow();
    }
}
