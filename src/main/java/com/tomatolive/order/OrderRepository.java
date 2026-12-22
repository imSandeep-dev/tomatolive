package com.tomatolive.order;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;

public interface OrderRepository extends JpaRepository<FoodOrder, Long> {
    Optional<FoodOrder> findByCustomerIdAndIdempotencyKey(Long customerId, String key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from FoodOrder o where o.id = :id")
    Optional<FoodOrder> lockById(Long id);
}