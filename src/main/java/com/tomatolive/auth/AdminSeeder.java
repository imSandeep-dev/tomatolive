package com.tomatolive.auth;

import com.tomatolive.user.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
class AdminSeeder implements ApplicationRunner {
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final String email, password;

    AdminSeeder(UserRepository users, PasswordEncoder encoder,
                @Value("${app.admin-email}") String email, @Value("${app.admin-password:}") String password) {
        this.users = users; this.encoder = encoder; this.email = email; this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (password.isBlank() || users.findByEmail(email).isPresent()) return;
        users.save(new User(email, encoder.encode(password), User.Role.ADMIN));
    }
}