package com.ecommerce.ordermanagement.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class KeycloakRoleConverterTest {

    private final KeycloakRoleConverter converter = new KeycloakRoleConverter();

    @Test
    void mapsRealmRolesAndScopes() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256")
                .claim("scope", "openid profile")
                .claim("realm_access", Map.of("roles", List.of("admin", "customer", "")))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .build();

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("SCOPE_openid", "SCOPE_profile", "ROLE_ADMIN", "ROLE_CUSTOMER");
    }

    @Test
    void ignoresMissingOrMalformedRoleClaims() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256")
                .claim("realm_access", "not-a-map")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .build();

        assertThat(converter.convert(jwt)).isEmpty();
    }
}
