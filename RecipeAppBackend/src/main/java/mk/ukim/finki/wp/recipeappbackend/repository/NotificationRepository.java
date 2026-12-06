package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.Notification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reads notifications. Rows are written by {@code NotificationWriter}, not through this repository.
 * <p>
 * The list and the unread count share one filter, {@link #VISIBLE}: only the caller's own rows, never a row whose
 * (latest) actor is in a block with the recipient in either direction, never a row about a comment hidden by
 * reports. It applies to every recipient, admins included: admins skip blocks elsewhere, but these rows are about
 * their own content, so the NOT EXISTS is written here directly instead of through {@code Blocks.viewerForQueries}.
 */
public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    /**
     * The shared WHERE clause; {@code n} is notifications and {@code :me} the signed-in person. It ends with a line
     * break; whatever comes before it must end in whitespace.
     */
    String VISIBLE = """
            n.recipient_id = :me
            AND NOT EXISTS (SELECT 1 FROM blocks b
                             WHERE (b.blocker_id = n.recipient_id AND b.blocked_id = n.actor_id)
                                OR (b.blocker_id = n.actor_id AND b.blocked_id = n.recipient_id))
            AND NOT EXISTS (SELECT 1 FROM recipe_comments hc
                             WHERE hc.id = n.comment_id AND hc.hidden_at IS NOT NULL)
            """;

    /**
     * One notification with what its line needs. Camel-case aliases are quoted: Postgres folds unquoted ones to
     * lowercase and the projection looks names up case-sensitively. {@code postId}/{@code recipeId} fall back to
     * the comment's own post or recipe, so a COMMENT_LIKE row (which stores only comment_id) gets its target too.
     */
    interface NotificationRow {
        UUID getId();

        String getType();

        Instant getCreatedAt();

        boolean getIsRead();

        int getActorCount();

        UUID getActorId();

        String getUsername();

        String getAvatarPath();

        UUID getPostId();

        UUID getRecipeId();

        UUID getCommentId();

        String getRecipeTitle();

        String getCommentBody();
    }

    /** {@code limit} rows from {@code offset}, newest first; id breaks ties so paging is stable. */
    @Query(value = """
            SELECT n.id AS id, n.type AS type, n.created_at AS "createdAt", n.read_at IS NOT NULL AS "isRead",
                   n.actor_count AS "actorCount", n.actor_id AS "actorId", u.username AS username,
                   u.avatar_path AS "avatarPath", coalesce(n.post_id, c.post_id) AS "postId",
                   coalesce(n.recipe_id, c.recipe_id) AS "recipeId", n.comment_id AS "commentId",
                   r.title AS "recipeTitle", c.body AS "commentBody"
              FROM notifications n
              JOIN users u ON u.id = n.actor_id
              LEFT JOIN recipe_comments c ON c.id = n.comment_id
              LEFT JOIN recipes r ON r.id = coalesce(n.recipe_id, c.recipe_id)
             WHERE
            """ + VISIBLE + """
             ORDER BY n.created_at DESC, n.id DESC
             LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<NotificationRow> page(@Param("me") UUID me, @Param("limit") int limit, @Param("offset") long offset);

    /** Unread rows that {@link #page} would show. */
    @Query(value = "SELECT count(*) FROM notifications n WHERE n.read_at IS NULL AND " + VISIBLE,
            nativeQuery = true)
    long countUnread(@Param("me") UUID me);

    /** Marks the caller's unread rows up to {@code upTo} (inclusive) read; returns how many. Idempotent. */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE notifications SET read_at = now()
             WHERE recipient_id = :me AND read_at IS NULL AND created_at <= :upTo
            """, nativeQuery = true)
    int markRead(@Param("me") UUID me, @Param("upTo") Instant upTo);

    /** Retention: deletes every row older than 90 days; returns how many. */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM notifications WHERE created_at < now() - interval '90 days'", nativeQuery = true)
    int deleteOlderThan90Days();
}
