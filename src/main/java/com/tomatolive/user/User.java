package com.tomatolive.user;

import jakarta.persistence.*;

@Entity
@Table(name = "users")
public class User {
    public enum Role { CUSTOMER, RESTAURANT, RIDER, ADMIN }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(unique = true, nullable = false)
    private String email;
    @Column(nullable = false)
    private String passwordHash;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Role role;
    private Integer capacity;
    private Double lat;
    private Double lng;

    protected User() {}

    public User(String email, String passwordHash, Role role) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
    }

    public Double getLat() { return lat; }
    public Double getLng() { return lng; }
    public Long getId() { return id; }
    public String getPasswordHash() { return passwordHash; }
    public Role getRole() { return role; }
    public Integer getCapacity() { return capacity; }
    public void setCapacity(Integer capacity) { this.capacity = capacity; }
    public void setLocation(double lat, double lng) { this.lat = lat; this.lng = lng; }
}