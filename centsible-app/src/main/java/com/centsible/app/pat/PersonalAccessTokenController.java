package com.centsible.app.pat;

import com.centsible.app.pat.PatDtos.CreateTokenRequest;
import com.centsible.app.pat.PatDtos.CreatedTokenResponse;
import com.centsible.app.pat.PatDtos.TokenSummaryResponse;
import com.centsible.app.security.CurrentUser;
import com.centsible.app.security.SessionOnly;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Token management. Requires a session token; a PAT cannot mint or revoke PATs. */
@SessionOnly
@RestController
@RequestMapping("/api/tokens")
public class PersonalAccessTokenController {

    private final PersonalAccessTokenService tokenService;

    public PersonalAccessTokenController(PersonalAccessTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedTokenResponse create(@Valid @RequestBody CreateTokenRequest request, Authentication authentication) {
        return CreatedTokenResponse.from(tokenService.create(CurrentUser.id(authentication),
                request.name(), request.scopes(), request.expiresInDays()));
    }

    @GetMapping
    public List<TokenSummaryResponse> list(Authentication authentication) {
        return tokenService.list(CurrentUser.id(authentication)).stream()
                .map(TokenSummaryResponse::from)
                .toList();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID id, Authentication authentication) {
        tokenService.revoke(CurrentUser.id(authentication), id);
    }
}
