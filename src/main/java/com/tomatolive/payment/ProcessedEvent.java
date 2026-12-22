package com.tomatolive.payment;

import jakarta.persistence.*;

@Entity
@Table(name = "processed_events")
public class ProcessedEvent {
    @Id public String id;
}