package com.tomatolive.order;

import com.fasterxml.jackson.annotation.*;
import com.tomatolive.common.ApiException;
import com.tomatolive.user.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    record Item(@NotBlank String name, @NotNull @Positive BigDecimal price,
                @JsonAlias("qty") @Min(1) @Max(100) int quantity) {}
    record Point(double lat, double lng) {}
    record NewOrder(@JsonProperty("restaurant_id") @JsonAlias("restaurantId") @NotNull Long restaurantId,
                    @NotEmpty List<@Valid Item> items, Point drop) {}
    record StatusChange(@NotNull OrderStatus status) {}
    record View(Long id, OrderStatus status, BigDecimal total, boolean paid,
                @JsonProperty("restaurant_id") Long restaurantId,
                @JsonProperty("rider_id") Long riderId) {
        static View of(FoodOrder o) {
            return new View(o.id, o.status, o.total, o.paid, o.restaurantId, o.riderId);
        }
    }

    private final OrderRepository orders;
    private final OrderService service;
    private final UserRepository users;

    OrderController(OrderRepository orders, OrderService service, UserRepository users) {
        this.orders = orders;
        this.service = service;
        this.users = users;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    View create(@AuthenticationPrincipal Jwt jwt,
                @RequestHeader("Idempotency-Key") String key,
                @Valid @RequestBody NewOrder req) {
        if (!"CUSTOMER".equals(jwt.getClaimAsString("role")))
            throw new ApiException(HttpStatus.FORBIDDEN, "Only customers can order");
        if (key.isBlank() || key.length() > 100)
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");

        Long customerId = Long.valueOf(jwt.getSubject());
        String hash = sha256(req.toString());
        var existing = orders.findByCustomerIdAndIdempotencyKey(customerId, key);
        if (existing.isPresent()) return replay(existing.get(), hash);

        var restaurant = users.findById(req.restaurantId())
                .filter(u -> u.getRole() == User.Role.RESTAURANT)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Unknown restaurant"));
        var customer = users.findById(customerId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Unknown user"));

        var o = new FoodOrder();
        o.customerId = customerId;
        o.restaurantId = restaurant.getId();
        o.idempotencyKey = key;
        o.requestHash = hash;
        o.total = req.items().stream()
                .map(i -> i.price().multiply(BigDecimal.valueOf(i.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        o.pickupLat = restaurant.getLat();
        o.pickupLng = restaurant.getLng();
        o.dropLat = req.drop() != null ? Double.valueOf(req.drop().lat()) : customer.getLat();
        o.dropLng = req.drop() != null ? Double.valueOf(req.drop().lng()) : customer.getLng();
        try {
            return View.of(orders.saveAndFlush(o));
        } catch (DataIntegrityViolationException e) {
            // a parallel request with the same key won the insert
            return replay(orders.findByCustomerIdAndIdempotencyKey(customerId, key)
                    .orElseThrow(() -> e), hash);
        }
    }

    @GetMapping("/{id}")
    View get(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        var o = orders.findById(id).orElseThrow(OrderService::notFound);
        service.requireAccess(o, Long.valueOf(jwt.getSubject()), jwt.getClaimAsString("role"));
        return View.of(o);
    }

    @PostMapping("/{id}/status")
    View status(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
                @Valid @RequestBody StatusChange req) {
        return View.of(service.changeStatus(id, req.status(),
                Long.valueOf(jwt.getSubject()), jwt.getClaimAsString("role")));
    }

    private View replay(FoodOrder o, String hash) {
        if (!o.requestHash.equals(hash))
            throw new ApiException(HttpStatus.CONFLICT, "Idempotency-Key reused with a different body");
        return View.of(o);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}