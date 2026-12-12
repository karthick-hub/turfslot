package com.turfslot.auth;

import com.turfslot.common.exception.ConflictException;
import com.turfslot.user.Role;
import com.turfslot.user.User;
import com.turfslot.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthController(UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Pattern(regexp = "^[6-9]\\d{9}$", message = "must be a 10-digit Indian mobile number") String phone,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotNull Role role) { }

    public record LoginRequest(@NotBlank String phone, @NotBlank String password) { }

    public record TokenResponse(String accessToken, long expiresInSeconds, Long userId, Role role, String name) { }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public TokenResponse register(@Valid @RequestBody RegisterRequest req) {
        if (req.role() == Role.ADMIN) {
            throw new IllegalArgumentException("ADMIN accounts cannot self-register");
        }
        if (users.existsByPhone(req.phone())) {
            throw new ConflictException("Phone number already registered");
        }
        // Note: two concurrent registrations can both pass existsByPhone(); the DB UNIQUE
        // constraint catches the loser and GlobalExceptionHandler maps it to 409.
        User saved = users.save(new User(req.name(), req.phone(), encoder.encode(req.password()), req.role()));
        return token(saved);
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest req) {
        User user = users.findByPhone(req.phone())
                .filter(u -> encoder.matches(req.password(), u.getPasswordHash()))
                // Same message for "no user" and "wrong password" -> don't leak which phones exist
                .orElseThrow(() -> new BadCredentialsException("Invalid phone or password"));
        return token(user);
    }

    private TokenResponse token(User u) {
        AuthUser au = new AuthUser(u.getId(), u.getRole());
        return new TokenResponse(jwt.generate(au), jwt.expirySeconds(), u.getId(), u.getRole(), u.getName());
    }
}
