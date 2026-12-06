package mk.ukim.finki.wp.recipeappbackend.notification;

import jakarta.persistence.EntityManager;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Writes notifications rows (V22) with native SQL. Nothing is written for your own action on your own thing, or
 * when there is nobody to tell (a dataset recipe has no owner).
 * <p>
 * Grouped types (likes and ratings) are one row per (recipient, type, target), kept by the partial unique index
 * {@code notifications_grouped_target}. A new actor bumps that row in one upsert: latest actor, time now, unread
 * again, and the count of distinct people recomputed from the source table (the likes, ratings or comment likes
 * on the target, leaving out the recipient), at least 1. So unlike-and-like-again never counts a person twice,
 * and two people at the same moment end in one row. The same actor again changes nothing.
 */
@Component
public class NotificationWriter {

    // Must match the predicate of notifications_grouped_target in V22, or Postgres cannot infer the index.
    private static final String GROUPED_PREDICATE =
            "type IN ('POST_LIKE', 'RECIPE_LIKE', 'RECIPE_RATING', 'COMMENT_LIKE')";

    private final EntityManager entityManager;

    public NotificationWriter(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** One row for a follow (at most one per recipient and actor) or a comment. The ids that do not apply are null. */
    @Transactional
    public void single(UUID recipientId, NotificationType type, UUID actorId,
                       UUID postId, UUID recipeId, UUID commentId) {
        if (nobodyToTell(recipientId, actorId)) {
            return;
        }
        if (type.grouped()) {
            throw new IllegalArgumentException(type + " is grouped: use grouped()");
        }
        // CAST keeps a null id typed as uuid whatever type the driver binds a null with
        // A follow is written once per (recipient, actor): following again after an unfollow adds nothing.
        String onlyIfNew = type == NotificationType.FOLLOW
                ? " WHERE NOT EXISTS (SELECT 1 FROM notifications n WHERE n.recipient_id = :recipientId "
                + "AND n.actor_id = :actorId AND n.type = 'FOLLOW')"
                : "";
        entityManager.createNativeQuery("""
                        INSERT INTO notifications (recipient_id, type, actor_id, post_id, recipe_id, comment_id)
                        SELECT :recipientId, :type, :actorId,
                               CAST(:postId AS uuid), CAST(:recipeId AS uuid), CAST(:commentId AS uuid)
                        """ + onlyIfNew)
                .setParameter("recipientId", recipientId)
                .setParameter("type", type.name())
                .setParameter("actorId", Objects.requireNonNull(actorId, "actorId"))
                .setParameter("postId", postId)
                .setParameter("recipeId", recipeId)
                .setParameter("commentId", commentId)
                .executeUpdate();
    }

    /**
     * Creates or bumps the grouped row for a like or rating. {@code targetId} is the post (POST_LIKE), the recipe
     * (RECIPE_LIKE, RECIPE_RATING) or the comment (COMMENT_LIKE).
     */
    @Transactional
    public void grouped(UUID recipientId, NotificationType type, UUID actorId, UUID targetId) {
        if (nobodyToTell(recipientId, actorId)) {
            return;
        }
        Source source = Source.of(type);
        entityManager.createNativeQuery("INSERT INTO notifications (recipient_id, type, actor_id, actor_count, "
                        + source.column() + ") "
                        + "VALUES (:recipientId, :type, :actorId, CAST(GREATEST(1, (" + source.countSql() + ")) "
                        + "AS integer), :targetId) "
                        + "ON CONFLICT (recipient_id, type, (coalesce(post_id, recipe_id, comment_id))) "
                        + "WHERE " + GROUPED_PREDICATE + " "
                        + "DO UPDATE SET actor_id = EXCLUDED.actor_id, actor_count = EXCLUDED.actor_count, "
                        + "created_at = now(), read_at = NULL "
                        + "WHERE notifications.actor_id <> EXCLUDED.actor_id")
                .setParameter("recipientId", recipientId)
                .setParameter("type", type.name())
                .setParameter("actorId", Objects.requireNonNull(actorId, "actorId"))
                .setParameter("targetId", Objects.requireNonNull(targetId, "targetId"))
                .executeUpdate();
    }

    private static boolean nobodyToTell(UUID recipientId, UUID actorId) {
        return recipientId == null || recipientId.equals(actorId);
    }

    /** Where a grouped type's target id goes, and how its distinct people are counted (without the recipient). */
    private record Source(String column, String countSql) {

        static Source of(NotificationType type) {
            return switch (type) {
                case POST_LIKE -> new Source("post_id", "SELECT count(DISTINCT s.user_id) FROM post_likes s "
                        + "WHERE s.post_id = :targetId AND s.user_id <> :recipientId");
                case RECIPE_LIKE -> new Source("recipe_id", "SELECT count(DISTINCT s.user_id) FROM recipe_likes s "
                        + "WHERE s.recipe_id = :targetId AND s.user_id <> :recipientId");
                case RECIPE_RATING -> new Source("recipe_id", "SELECT count(DISTINCT s.user_id) "
                        + "FROM recipe_ratings s WHERE s.recipe_id = :targetId AND s.user_id <> :recipientId");
                case COMMENT_LIKE -> new Source("comment_id", "SELECT count(DISTINCT s.user_id) "
                        + "FROM comment_reactions s WHERE s.comment_id = :targetId AND s.is_like "
                        + "AND s.user_id <> :recipientId");
                default -> throw new IllegalArgumentException(type + " is not grouped: use single()");
            };
        }
    }
}
