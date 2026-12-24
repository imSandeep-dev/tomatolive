package com.tomatolive.support;

import com.tomatolive.order.*;
import java.time.*;

public final class DelayAnalyzer {
    public record Analysis(String reason, String explanation) {}

    private DelayAnalyzer() {}

    static long mins(Instant from, Instant now) {
        return from == null ? 0 : Duration.between(from, now).toMinutes();
    }

    public static Analysis analyze(FoodOrder o, Instant now) {
        return switch (o.status) {
            case DELIVERED, CANCELLED -> new Analysis("NONE", "The order is " + o.status + ".");
            case PLACED -> !o.paid && mins(o.createdAt, now) >= 2
                    ? new Analysis("PAYMENT_PENDING", "We have not received your payment yet.")
                    : o.paid && mins(o.createdAt, now) >= 5
                    ? new Analysis("RESTAURANT_NOT_ACCEPTING", "The restaurant has not accepted the order yet.")
                    : ok(o);
            case ACCEPTED -> mins(o.acceptedAt, now) >= 25
                    ? new Analysis("RESTAURANT_SLOW_PREP", "The restaurant has taken over 25 minutes to prepare the food.")
                    : ok(o);
            case READY -> o.riderId == null && mins(o.readyAt, now) >= 2
                    ? new Analysis("NO_RIDER_AVAILABLE", "The food is ready but no rider has accepted yet.")
                    : o.riderId != null && mins(o.assignedAt, now) >= 15
                    ? new Analysis("RIDER_SLOW_TO_PICKUP", "A rider is assigned but has not picked up the food yet.")
                    : ok(o);
            case PICKED_UP -> mins(o.pickedUpAt, now) >= 40
                    ? new Analysis("SLOW_DELIVERY", "The rider has been on the way for over 40 minutes.")
                    : ok(o);
        };
    }

    private static Analysis ok(FoodOrder o) {
        return new Analysis("ON_TRACK", "No delay detected. The order is " + o.status + ".");
    }
}