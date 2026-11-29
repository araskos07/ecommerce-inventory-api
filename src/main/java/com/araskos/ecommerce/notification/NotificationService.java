package com.araskos.ecommerce.notification;

import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository repository;
    private final UserRepository userRepository;

    @Transactional
    public void notify(Long recipientId, String kind, String title, String body, String link) {
        if (recipientId == null) {
            return;
        }
        Notification n = new Notification();
        n.setRecipientId(recipientId);
        n.setKind(kind);
        n.setActorName(Actor.name());
        n.setTitle(title);
        n.setBody(body != null && body.length() > 300 ? body.substring(0, 300) : body);
        n.setLink(link);
        repository.save(n);
    }

    /** Tells everyone who can decide approvals, except the person who caused the event. */
    @Transactional
    public void notifyDeciders(String kind, String title, String body, String link) {
        List<Role> roles = Arrays.stream(Role.values()).filter(r -> r.can(Permission.APPROVALS_DECIDE)).toList();
        Long actor = Actor.id();
        userRepository.findAllByRoleInAndDeletedAtIsNull(roles).stream()
                .filter(u -> !Objects.equals(u.getId(), actor))
                .forEach(u -> notify(u.getId(), kind, title, body, link));
    }

    @Transactional(readOnly = true)
    public Inbox inbox() {
        Long me = Actor.id();
        return new Inbox(repository.countByRecipientIdAndReadAtIsNull(me),
                repository.findByRecipientIdOrderByCreatedAtDescIdDesc(me, PageRequest.of(0, 30)).stream()
                        .map(Item::from).toList());
    }

    @Transactional
    public void markRead(Long id) {
        repository.findByIdAndRecipientId(id, Actor.id())
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found: " + id))
                .setReadAt(LocalDateTime.now());
    }

    @Transactional
    public void markAllRead() {
        repository.markAllRead(Actor.id(), LocalDateTime.now());
    }

    public record Inbox(long unread, List<Item> items) {
    }

    public record Item(Long id, String kind, String actorName, String title, String body, String link, boolean read,
                       LocalDateTime createdAt) {
        static Item from(Notification n) {
            return new Item(n.getId(), n.getKind(), n.getActorName(), n.getTitle(), n.getBody(), n.getLink(),
                    n.getReadAt() != null, n.getCreatedAt());
        }
    }
}
