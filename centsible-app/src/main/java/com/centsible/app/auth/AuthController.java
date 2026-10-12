package com.centsible.app.auth;

import com.centsible.app.auth.AuthDtos.LoginRequest;
import com.centsible.app.auth.AuthDtos.RefreshRequest;
import com.centsible.app.auth.AuthDtos.SignupRequest;
import com.centsible.app.auth.AuthDtos.TokenResponse;
import com.centsible.app.auth.AuthDtos.UserResponse;
import com.centsible.app.security.CurrentUser;
import com.centsible.app.security.PublicEndpoint;
import com.centsible.app.security.SessionOnly;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PublicEndpoint
    @PostMapping("/auth/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse signup(@Valid @RequestBody SignupRequest request) {
        return UserResponse.from(authService.signup(request.email(), request.password()));
    }

    @PublicEndpoint
    @PostMapping("/auth/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return TokenResponse.from(authService.login(request.email(), request.password()));
    }

    @PublicEndpoint
    @PostMapping("/auth/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return TokenResponse.from(authService.refresh(request.refreshToken()));
    }

    @SessionOnly
    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody RefreshRequest request, Authentication authentication) {
        authService.logout(request.refreshToken(), CurrentUser.id(authentication));
    }

    @SessionOnly
    @GetMapping("/me")
    public UserResponse me(Authentication authentication) {
        return UserResponse.from(authService.getUser(CurrentUser.id(authentication)));
    }
}
