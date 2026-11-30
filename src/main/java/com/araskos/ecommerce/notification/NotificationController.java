package com.araskos.ecommerce.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** The signed-in person's own notifications. */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Notification")
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

    @io.swagger.v3.oas.annotations.Operation(summary = "Get your notification inbox")
    @GetMapping
    public NotificationService.Inbox inbox() {
        return notificationService.inbox();
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Mark a notification as read")
    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@PathVariable Long id) {
        notificationService.markRead(id);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Mark all your notifications as read")
    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead() {
        notificationService.markAllRead();
    }
}
