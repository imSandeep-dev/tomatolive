package com.tomatolive.support;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tomatolive.order.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class DelayAnalyzerTest {
    @Test
    void readyWithNoRiderForMinutesIsFlagged() {
        var o = new FoodOrder();
        o.status = OrderStatus.READY;
        o.readyAt = Instant.now().minusSeconds(300);
        assertEquals("NO_RIDER_AVAILABLE", DelayAnalyzer.analyze(o, Instant.now()).reason());
    }

    @Test
    void freshAcceptedOrderIsOnTrack() {
        var o = new FoodOrder();
        o.status = OrderStatus.ACCEPTED;
        o.acceptedAt = Instant.now();
        assertEquals("ON_TRACK", DelayAnalyzer.analyze(o, Instant.now()).reason());
    }

    @Test
    void deliveredOrderHasNoDelay() {
        var o = new FoodOrder();
        o.status = OrderStatus.DELIVERED;
        assertEquals("NONE", DelayAnalyzer.analyze(o, Instant.now()).reason());
    }
}