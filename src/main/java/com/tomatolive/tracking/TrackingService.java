package com.tomatolive.tracking;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.location.LocationService;
import com.tomatolive.order.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class TrackingService {
    public record Rider(double lat, double lng) {}
    public record Snapshot(@JsonProperty("order_id") Long orderId, OrderStatus status, Rider rider,
                           @JsonProperty("eta_seconds") Long etaSeconds) {}

    static final double KMH = 20, HANDOVER_SECONDS = 300;
    private final Map<Long, Set<SseEmitter>> subs = new ConcurrentHashMap<>();
    private final OrderRepository orders;
    private final LocationService location;

    TrackingService(OrderRepository orders, LocationService location) {
        this.orders = orders;
        this.location = location;
    }

    public Snapshot snapshot(Long orderId) {
        var o = orders.findById(orderId).orElseThrow(OrderService::notFound);
        double[] pos = o.riderId == null ? null : location.position(o.riderId);
        Rider rider = pos == null ? null : new Rider(pos[0], pos[1]);
        Long eta = null;
        if (pos != null && o.pickupLat != null && o.dropLat != null) {
            if (o.status == OrderStatus.READY) {
                double km = km(pos[0], pos[1], o.pickupLat, o.pickupLng)
                        + km(o.pickupLat, o.pickupLng, o.dropLat, o.dropLng);
                eta = Math.round(km / KMH * 3600 + HANDOVER_SECONDS);
            } else if (o.status == OrderStatus.PICKED_UP) {
                eta = Math.round(km(pos[0], pos[1], o.dropLat, o.dropLng) / KMH * 3600);
            }
        }
        return new Snapshot(o.id, o.status, rider, eta);
    }

    public SseEmitter subscribe(Long orderId) {
        var emitter = new SseEmitter(30 * 60 * 1000L);
        var set = subs.computeIfAbsent(orderId, k -> ConcurrentHashMap.newKeySet());
        set.add(emitter);
        Runnable cleanup = () -> {
            set.remove(emitter);
            if (set.isEmpty()) subs.remove(orderId, set);
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(e -> cleanup.run());
        send(emitter, snapshot(orderId), cleanup);
        return emitter;
    }

    public void publish(Long orderId) {
        var set = subs.get(orderId);
        if (set == null || set.isEmpty()) return;
        var snap = snapshot(orderId);
        for (var e : set) send(e, snap, () -> set.remove(e));
    }

    public void publishAfterCommit(Long orderId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { publish(orderId); }
        });
    }

    /** Called on every rider ping; does no database work unless someone is watching. */
    public void onLocation(Long riderId) {
        if (subs.isEmpty()) return;
        for (var o : orders.findByRiderIdAndStatusIn(riderId, List.of(OrderStatus.READY, OrderStatus.PICKED_UP)))
            if (subs.containsKey(o.id)) publish(o.id);
    }

    private void send(SseEmitter e, Snapshot s, Runnable onFail) {
        try {
            e.send(SseEmitter.event().name("update").data(s, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            onFail.run();
        }
    }

    static double km(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1), dLng = Math.toRadians(lng2 - lng1);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLng / 2), 2);
        return 6371 * 2 * Math.asin(Math.sqrt(a));
    }
}