package mk.ukim.finki.wp.recipeappbackend.model.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Maps to public.notifications (V22): something that happened involving the recipient. Rows are written by
 * {@code NotificationWriter} with native SQL (grouped types are upserted); {@code created_at} is set by the
 * database. Ids are plain columns: the rows are listed, never navigated.
 */
@Entity
@Table(name = "notifications")
@Getter
@Setter
@NoArgsConstructor
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id")
    private UUID id;

    @Column(name = "recipient_id", nullable = false)
    private UUID recipientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 20)
    private NotificationType type;

    /** The latest person; for a grouped row, {@link #actorCount} counts everyone. */
    @Column(name = "actor_id", nullable = false)
    private UUID actorId;

    @Column(name = "actor_count", nullable = false)
    private int actorCount;

    @Column(name = "post_id")
    private UUID postId;

    @Column(name = "recipe_id")
    private UUID recipeId;

    @Column(name = "comment_id")
    private UUID commentId;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "read_at")
    private OffsetDateTime readAt;
}
