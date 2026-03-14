package com.observability.api.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "services")
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class ServiceRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(unique = true, nullable = false, length = 255) private String  name;
    @Column(nullable = false, length = 255)                private String  host;
    @Column(length = 50)                                   private String  environment;
    @Column(name = "last_seen")                            private Instant lastSeen;
    @Column(name = "created_at", updatable = false)        private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
        if (lastSeen  == null) lastSeen  = Instant.now();
    }
}
