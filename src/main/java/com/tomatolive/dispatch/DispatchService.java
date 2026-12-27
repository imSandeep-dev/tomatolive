package com.tomatolive.dispatch;

import static com.tomatolive.order.OrderStatus.*;

import com.tomatolive.common.ApiException;
import com.tomatolive.location.LocationService;
import com.tomatolive.order.*;
import com.tomatolive.tracking.TrackingService;
import com.tomatolive.user.User;
import com.tomatolive.user.UserRepository;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DispatchService {
    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);
    static final int RADIUS_KM = 5, OFFER_SECONDS = 30, WORKERS = 4, SKIP_SECONDS = 120;

    private final OrderRepository orders;
    private final OfferRepository offers;
    private final UserRepository users;
    private final LocationService location;
    private final DispatchQueue queue;
    private final TransactionTemplate tx;
    private final TrackingService tracking;

    DispatchService(OrderRepository orders, OfferRepository offers, UserRepository users,
                    LocationService location, DispatchQueue queue, PlatformTransactionManager tm,
                    TrackingService tracking) {
        this.orders = orders; this.offers = offers; this.users = users;
        this.location = location; this.queue = queue;
        this.tx = new TransactionTemplate(tm);
        this.tracking = tracking;
    }

    @EventListener(ApplicationReadyEvent.class)
    void startWorkers() {
        for (int i = 0; i < WORKERS; i++)
            Thread.ofPlatform().daemon().name("dispatch-" + i).start(this::loop);
    }

    private void loop() {
        while (true) {
            try {
                Long id = queue.pop();
                if (id != null) {
                    try { dispatch(id); } finally { queue.done(id); }
                }
            } catch (Exception e) {
                log.warn("dispatch worker error: {}", e.toString());
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    /** Offers the order to the nearest eligible rider who has not recently been offered it. */
    void dispatch(Long orderId) {
        var order = orders.findById(orderId).orElse(null);
        if (order == null || order.status != READY || order.riderId != null || order.pickupLat == null) return;

        // A rider who let an offer lapse is skipped for 2 minutes, then becomes eligible again.
        Instant recent = Instant.now().minusSeconds(SKIP_SECONDS);
        Set<Long> tried = offers.findByOrderId(orderId).stream()
                .filter(o -> o.createdAt.isAfter(recent))
                .map(o -> o.riderId).collect(Collectors.toSet());

        var near = location.nearby(order.pickupLat, order.pickupLng, RADIUS_KM, 20);
        if (near.isEmpty()) return;
        var ids = near.stream().map(LocationService.Nearby::riderId).toList();
        Map<Long, Long> load = new HashMap<>();
        orders.loads(ids, List.of(READY, PICKED_UP)).forEach(r -> load.merge((Long) r[0], (Long) r[1], Long::sum));
        offers.liveOffers(ids, OfferStatus.OFFERED, Instant.now())
                .forEach(r -> load.merge((Long) r[0], (Long) r[1], Long::sum));
        Map<Long, Integer> cap = users.findAllById(ids).stream().collect(Collectors.toMap(
                User::getId, u -> u.getCapacity() == null ? 0 : u.getCapacity()));
        for (var c : near) {
            Long rid = c.riderId();
            if (tried.contains(rid) || load.getOrDefault(rid, 0L) >= cap.getOrDefault(rid, 0)) continue;
            if (Boolean.TRUE.equals(tx.execute(s -> tryOffer(orderId, rid)))) return;
        }
    }

    /** Lock order, then rider (always this order), so parallel workers cannot deadlock or double-offer. */
    private boolean tryOffer(Long orderId, Long riderId) {
        var order = orders.lockById(orderId).orElse(null);
        if (order == null || order.status != READY || order.riderId != null) return false;
        Instant now = Instant.now();
        if (offers.existsByOrderIdAndStatusAndExpiresAtAfter(orderId, OfferStatus.OFFERED, now)) return false;
        var rider = users.lockById(riderId).orElse(null);
        if (rider == null || rider.getCapacity() == null) return false;
        long load = orders.countByRiderIdAndStatusIn(riderId, List.of(READY, PICKED_UP))
                + offers.countByRiderIdAndStatusAndExpiresAtAfter(riderId, OfferStatus.OFFERED, now);
        if (load >= rider.getCapacity()) return false;
        var offer = new Offer();
        offer.orderId = orderId;
        offer.riderId = riderId;
        offer.expiresAt = now.plusSeconds(OFFER_SECONDS);
        offers.save(offer);
        return true;
    }

    @Transactional
    public Long accept(Long riderId, Long offerId) {
        var offer = offers.lockById(offerId).filter(o -> o.riderId.equals(riderId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offer not found"));
        var order = orders.lockById(offer.orderId).orElseThrow(OrderService::notFound);
        if (offer.status != OfferStatus.OFFERED)
            throw new ApiException(HttpStatus.CONFLICT, "Offer is no longer available");
        if (!Instant.now().isBefore(offer.expiresAt))
            throw new ApiException(HttpStatus.CONFLICT, "Offer expired");
        if (order.status != READY || order.riderId != null)
            throw new ApiException(HttpStatus.CONFLICT, "Order already taken");
        offer.status = OfferStatus.ACCEPTED;
        order.riderId = riderId;
        order.assignedAt = Instant.now();
        tracking.publishAfterCommit(order.id);
        return order.id;
    }

    /** Expires stale offers and re-queues every READY order that has no live offer. */
    @Scheduled(fixedDelay = 3000)
    void sweep() {
        Instant now = Instant.now();
        offers.expireOld(OfferStatus.OFFERED, OfferStatus.EXPIRED, now);
        orders.findDispatchable(READY, OfferStatus.OFFERED, now).forEach(queue::pushOnce);
    }
}