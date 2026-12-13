package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bcra.events.messaging.dto.AuthenticatedSupportActor;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

class OidcSupportIdentityTest {
    private static final Instant NOW = Instant.parse("2026-12-13T20:00:00Z");

    @Test
    @DisplayName("Autoriza el sujeto verificado con el rol de soporte")
    void authenticatesSupportRoleFromClaims() {
        JwtDecoder decoder = token -> jwt("support-1", Map.of(
                "roles", List.of("other"),
                "realm_access", Map.of("roles", List.of("support-replay")),
                "scope", List.of("openid")));
        OidcSupportIdentity identity = new OidcSupportIdentity(decoder, "support-replay");

        AuthenticatedSupportActor actor = identity.authenticate("token");

        assertThat(actor.subject()).isEqualTo("support-1");
        assertThat(actor.roles()).contains("support-replay", "openid", "other");
    }

    @Test
    @DisplayName("Rechaza tokens inválidos o sin el rol requerido")
    void rejectsInvalidTokenAndMissingRole() {
        JwtDecoder failing = token -> {
            throw new JwtException("bad token");
        };
        assertThatThrownBy(() -> new OidcSupportIdentity(failing, "support-replay").authenticate("x"))
                .isInstanceOf(SecurityException.class);

        JwtDecoder withoutRole = token -> jwt("user", Map.of("roles", List.of("viewer")));
        assertThatThrownBy(() -> new OidcSupportIdentity(withoutRole, "support-replay").authenticate("x"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("authorization");
    }

    private static Jwt jwt(String subject, Map<String, Object> claims) {
        Jwt.Builder builder = Jwt.withTokenValue("t")
                .header("alg", "none")
                .subject(subject)
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(60));
        claims.forEach(builder::claim);
        return builder.build();
    }
}
