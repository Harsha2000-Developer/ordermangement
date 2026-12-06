package com.ecommerce.ordermanagement.security;

import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

/** Reads the calling user's ID from the authenticated token. */
public final class CurrentUser {

    private CurrentUser() {}

    /**
     * Returns the caller's user ID, which is the token's {@code sub} claim.
     *
     * @param authentication the authenticated caller
     * @return the caller's user ID
     * @throws AccessDeniedException if the subject is not a UUID
     */
    public static UUID id(Authentication authentication) {
        try {
            return UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException exception) {
            throw new AccessDeniedException("Token subject is not a user ID");
        }
    }

    /**
     * Whether the caller has the {@code admin} realm role.
     *
     * @param authentication the authenticated caller
     * @return {@code true} for admins
     */
    public static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }
}
