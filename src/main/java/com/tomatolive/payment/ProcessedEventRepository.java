package com.tomatolive.payment;

import org.springframework.data.jpa.repository.*;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, String> {
    @Modifying
    @Query(value = "insert into processed_events(id) values (:id) on conflict do nothing",
            nativeQuery = true)
    int claim(String id);
}