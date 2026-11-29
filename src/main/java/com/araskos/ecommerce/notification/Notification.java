package com.araskos.ecommerce.notification;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/** A message for one staff member, e.g. "Your request was approved". */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "recipient_id", nullable = false)
    private Long recipientId;

    // What happened, so the UI can word it in the reader's language: REQUEST_NEW, REQUEST_APPROVED, REQUEST_REJECTED
    @Column(length = 30)
    private String kind;

    // Who caused it
    @Column(name = "actor_name", length = 130)
    private String actorName;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(length = 300)
    private String body;

    // Where the UI should go when the notification is clicked, e.g. "#/approvals"
    @Column(length = 120)
    private String link;

    @Column(name = "read_datetime")
    private LocalDateTime readAt;

    @CreationTimestamp
    @Column(name = "created_datetime", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
