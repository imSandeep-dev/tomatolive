package com.tomatolive.eval;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.auth.JwtService;
import com.tomatolive.user.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "app.eval-enabled", havingValue = "true")
public class EvalController {
    record Point(double lat, double lng) {}
    record Request(@Min(0) @Max(1000) int riders, @Min(0) @Max(1000) int restaurants,
                   @Min(0) @Max(1000) int customers, @NotNull Point near,
                   @JsonProperty("rider_capacity") Integer riderCapacity) {}

    private final UserRepository users;
    private final JwtService jwt;

    EvalController(UserRepository users, JwtService jwt) {
        this.users = users;
        this.jwt = jwt;
    }

    @PostMapping("/api/eval/actors")
    Map<String, Object> actors(@Valid @RequestBody Request r) {
        int capacity = r.riderCapacity() == null ? 2 : r.riderCapacity();
        return Map.of(
                "riders", create(r.riders(), User.Role.RIDER, r.near(), capacity),
                "restaurants", create(r.restaurants(), User.Role.RESTAURANT, r.near(), null),
                "customers", create(r.customers(), User.Role.CUSTOMER, r.near(), null));
    }

    private List<Map<String, Object>> create(int n, User.Role role, Point near, Integer capacity) {
        return IntStream.range(0, n).mapToObj(i -> {
            // "!" is not a valid BCrypt hash, so these accounts cannot log in by password
            var u = new User(UUID.randomUUID() + "@eval.local", "!", role);
            u.setCapacity(capacity);
            var random = ThreadLocalRandom.current();
            u.setLocation(near.lat() + random.nextDouble(-0.01, 0.01),
                    near.lng() + random.nextDouble(-0.01, 0.01));
            users.save(u);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", u.getId());
            out.put("token", jwt.issue(u));
            if (capacity != null) out.put("capacity", capacity);
            return out;
        }).toList();
    }
}