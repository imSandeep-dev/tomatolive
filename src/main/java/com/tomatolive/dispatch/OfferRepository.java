package com.tomatolive.dispatch;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.transaction.annotation.Transactional;

public interface OfferRepository extends JpaRepository<Offer, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Offer o where o.id = :id")
    Optional<Offer> lockById(Long id);

    List<Offer> findByOrderId(Long orderId);
    List<Offer> findByRiderIdAndStatusAndExpiresAtAfter(Long riderId, OfferStatus s, Instant now);
    long countByRiderIdAndStatusAndExpiresAtAfter(Long riderId, OfferStatus s, Instant now);
    boolean existsByOrderIdAndStatusAndExpiresAtAfter(Long orderId, OfferStatus s, Instant now);

    @Modifying @Transactional
    @Query("update Offer o set o.status = :expired where o.status = :offered and o.expiresAt <= :now")
    int expireOld(OfferStatus offered, OfferStatus expired, Instant now);

    @Query("select o.riderId, count(o) from Offer o where o.riderId in :ids and o.status = :s and o.expiresAt > :now group by o.riderId")
    List<Object[]> liveOffers(Collection<Long> ids, OfferStatus s, Instant now);
}