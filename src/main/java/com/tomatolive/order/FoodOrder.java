package com.tomatolive.order;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "orders",
        uniqueConstraints = @UniqueConstraint(columnNames = {"customerId", "idempotencyKey"}))
public class FoodOrder {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    public Long customerId;
    public Long restaurantId;
    public Long riderId;
    @Enumerated(EnumType.STRING)
    public OrderStatus status = OrderStatus.PLACED;
    public boolean paid;
    @Column(precision = 12, scale = 2)
    public BigDecimal total;
    public String idempotencyKey;
    public String requestHash;
    public Double pickupLat, pickupLng, dropLat, dropLng;
    public Instant createdAt = Instant.now();
    public Instant readyAt;
    public Instant acceptedAt, assignedAt, pickedUpAt, deliveredAt;
}