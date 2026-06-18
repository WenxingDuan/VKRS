package com.vkrs.security;

import com.vkrs.config.VkrsProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ControlAuthorizationService {

    public static final String CONTROL_TOKEN_HEADER = "X-VKRS-Control-Token";

    private final VkrsProperties properties;

    public ControlAuthorizationService(VkrsProperties properties) {
        this.properties = properties;
    }

    public boolean isControlAuthRequired() {
        return configuredToken() != null;
    }

    public void requireAuthorized(HttpServletRequest request) {
        String expectedToken = configuredToken();
        if (expectedToken == null) {
            return;
        }

        String providedToken = providedToken(request);
        if (providedToken == null || !constantTimeEquals(expectedToken, providedToken)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "control password required");
        }
    }

    private String configuredToken() {
        String token = properties.getSecurity().getControlToken();
        if (token == null || token.isBlank()) {
            return null;
        }
        return token.trim();
    }

    private static String providedToken(HttpServletRequest request) {
        String header = request.getHeader(CONTROL_TOKEN_HEADER);
        if (header != null && !header.isBlank()) {
            return header.trim();
        }

        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String bearer = authorization.substring(7).trim();
            if (!bearer.isBlank()) {
                return bearer;
            }
        }
        return null;
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        byte[] actualBytes = actual.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, actualBytes);
    }
}
