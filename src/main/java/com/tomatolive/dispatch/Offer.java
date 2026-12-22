package com.tomatolive.dispatch;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "offers", indexes = @Index(columnList = "orderId"))
public class Offer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    public Long orderId;
    public Long riderId;
    @Enumerated(EnumType.STRING)
    public OfferStatus status = OfferStatus.OFFERED;
    public Instant expiresAt;
    public Instant createdAt = Instant.now();
}