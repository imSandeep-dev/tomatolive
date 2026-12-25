package com.tomatolive.order;

import com.tomatolive.dispatch.OfferStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface OrderRepository extends JpaRepository<FoodOrder, Long> {
    Optional<FoodOrder> findByCustomerIdAndIdempotencyKey(Long customerId, String key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from FoodOrder o where o.id = :id")
    Optional<FoodOrder> lockById(Long id);

    long countByRiderIdAndStatusIn(Long riderId, Collection<OrderStatus> statuses);

    @Query("""
        select o.id from FoodOrder o
        where o.status = :ready and o.riderId is null
          and not exists (select 1 from Offer f where f.orderId = o.id
                          and f.status = :offered and f.expiresAt > :now)""")
    List<Long> findDispatchable(OrderStatus ready, OfferStatus offered, Instant now);

    List<FoodOrder> findByRiderIdAndStatusIn(Long riderId, Collection<OrderStatus> statuses);
    Optional<FoodOrder> findFirstByCustomerIdOrderByIdDesc(Long customerId);
    List<FoodOrder> findTop100ByStatusNotInOrderByIdDesc(Collection<OrderStatus> statuses);

    @Query("select o.riderId, count(o) from FoodOrder o where o.riderId in :ids and o.status in :st group by o.riderId")
    List<Object[]> loads(Collection<Long> ids, Collection<OrderStatus> st);
}