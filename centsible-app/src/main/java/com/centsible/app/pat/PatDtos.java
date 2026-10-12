package com.centsible.app.pat;

import com.centsible.core.auth.Scope;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Request and response records for {@link PersonalAccessTokenController}. */
public final class PatDtos {

    private PatDtos() {
    }

    public record CreateTokenRequest(
            @NotBlank @Size(max = 100) String name,
            @NotEmpty Set<@NotBlank String> scopes,
            @NotNull @Min(1) @Max(365) Integer expiresInDays) {
    }

    /** The only response that ever contains the raw token. */
    public record CreatedTokenResponse(UUID id, String name, String token, List<String> scopes, Instant expiresAt) {
        static CreatedTokenResponse from(PersonalAccessTokenService.CreatedToken created) {
            PersonalAccessToken token = created.token();
            return new CreatedTokenResponse(token.getId(), token.getName(), created.rawToken(),
                    scopeValues(token.getScopes()), token.getExpiresAt());
        }

        @Override
        public String toString() {
            return "CreatedTokenResponse[id=" + id + ", name=" + name + ", token=<redacted>]";
        }
    }

    public record TokenSummaryResponse(UUID id, String name, String tokenPrefix, List<String> scopes,
                                       Instant createdAt, Instant expiresAt, Instant lastUsedAt, boolean revoked) {
        static TokenSummaryResponse from(PersonalAccessToken token) {
            return new TokenSummaryResponse(token.getId(), token.getName(), token.getTokenPrefix(),
                    scopeValues(token.getScopes()), token.getCreatedAt(), token.getExpiresAt(),
                    token.getLastUsedAt(), token.getRevokedAt() != null);
        }
    }

    private static List<String> scopeValues(Set<Scope> scopes) {
        return scopes.stream().sorted().map(Scope::value).toList();
    }
}
