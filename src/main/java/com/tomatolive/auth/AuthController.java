package com.tomatolive.auth;

import com.tomatolive.common.ApiException;
import com.tomatolive.user.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    record Register(@NotBlank @Email String email, @NotBlank @Size(min = 8, max = 64) String password,
                    @NotNull User.Role role) {}
    record Login(@NotBlank String email, @NotBlank String password) {}
    record Token(Long id, String token) {}

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    AuthController(UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    @PostMapping("/register")
    Token register(@Valid @RequestBody Register r) {
        if (r.role() == User.Role.ADMIN) throw new ApiException(HttpStatus.FORBIDDEN, "Cannot self-register as admin");
        if (users.findByEmail(r.email()).isPresent()) throw new ApiException(HttpStatus.CONFLICT, "Email already used");
        var user = new User(r.email(), encoder.encode(r.password()), r.role());
        if (r.role() == User.Role.RIDER) user.setCapacity(2);
        users.save(user);
        return new Token(user.getId(), jwt.issue(user));
    }

    @PostMapping("/login")
    Token login(@Valid @RequestBody Login r) {
        var user = users.findByEmail(r.email())
                .filter(u -> encoder.matches(r.password(), u.getPasswordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Wrong email or password"));
        return new Token(user.getId(), jwt.issue(user));
    }
}