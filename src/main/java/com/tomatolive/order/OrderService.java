package com.tomatolive.order;

import com.tomatolive.common.ApiException;
import java.time.Instant;
import java.util.Objects;

import com.tomatolive.dispatch.DispatchQueue;
import com.tomatolive.tracking.TrackingService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;

@Service
public class OrderService {

    private final OrderRepository orders;
    private final DispatchQueue queue;
    private final TrackingService tracking;

    OrderService(OrderRepository orders, DispatchQueue queue, TrackingService tracking) {
        this.orders = orders;
        this.queue = queue;
        this.tracking = tracking;
    }

    @Transactional
    public FoodOrder changeStatus(Long id, OrderStatus next, Long userId, String role) {
        var o = orders.lockById(id).orElseThrow(OrderService::notFound);
        requireAccess(o, userId, role);

        boolean restaurant = role.equals("RESTAURANT");
        boolean rider = role.equals("RIDER");
        boolean admin = role.equals("ADMIN");

        boolean legal = switch (next) {
            case ACCEPTED -> o.status == OrderStatus.PLACED;
            case READY -> o.status == OrderStatus.ACCEPTED;
            case PICKED_UP -> o.status == OrderStatus.READY;
            case DELIVERED -> o.status == OrderStatus.PICKED_UP;
            case CANCELLED -> switch (o.status) {
                case PLACED -> !rider;
                case ACCEPTED -> restaurant || admin;
                case READY -> admin;
                default -> false;
            };
            case PLACED -> false;
        };
        if (!legal) throw new ApiException(HttpStatus.CONFLICT,
                "Illegal transition " + o.status + " -> " + next);

        boolean allowed = switch (next) {
            case ACCEPTED, READY -> restaurant || admin;
            case PICKED_UP, DELIVERED -> rider || admin;
            default -> true;
        };
        if (!allowed) throw new ApiException(HttpStatus.FORBIDDEN, "Your role cannot do this");
        if (next == OrderStatus.ACCEPTED && !o.paid)
            throw new ApiException(HttpStatus.CONFLICT, "Payment not received");

        o.status = next;
        Instant now = Instant.now();
        switch (next) {
            case ACCEPTED -> o.acceptedAt = now;
            case READY -> o.readyAt = now;
            case PICKED_UP -> o.pickedUpAt = now;
            case DELIVERED -> o.deliveredAt = now;
            default -> { }
        }
        if (next == OrderStatus.READY) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { queue.push(id); }
            });
        }
        tracking.publishAfterCommit(id);
        return o;
    }

    public void requireAccess(FoodOrder o, Long userId, String role) {
        boolean ok = switch (role) {
            case "ADMIN" -> true;
            case "CUSTOMER" -> Objects.equals(o.customerId, userId);
            case "RESTAURANT" -> Objects.equals(o.restaurantId, userId);
            case "RIDER" -> Objects.equals(o.riderId, userId);
            default -> false;
        };
        if (!ok) throw notFound();
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Order not found");
    }
}