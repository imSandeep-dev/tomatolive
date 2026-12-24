package com.tomatolive.tracking;

import com.tomatolive.order.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class TrackingController {
    private final TrackingService tracking;
    private final OrderRepository orders;
    private final OrderService service;

    TrackingController(TrackingService tracking, OrderRepository orders, OrderService service) {
        this.tracking = tracking; this.orders = orders; this.service = service;
    }

    @GetMapping("/api/orders/{id}/track")
    SseEmitter track(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        var o = orders.findById(id).orElseThrow(OrderService::notFound);
        service.requireAccess(o, Long.valueOf(jwt.getSubject()), jwt.getClaimAsString("role"));
        return tracking.subscribe(id);
    }
}