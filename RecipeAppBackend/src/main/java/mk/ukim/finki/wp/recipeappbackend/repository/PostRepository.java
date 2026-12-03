package mk.ukim.finki.wp.recipeappbackend.repository;

import jakarta.persistence.LockModeType;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.projection.FeedRow;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PostRepository extends JpaRepository<Post, UUID> {

    // Row lock for writes that must not race on one post: reports (hiding), dismissals, deletion.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Post> findForUpdateById(UUID id);

    // the rolling daily posting limit
    long countByUserIdAndCreatedAtAfter(UUID userId, OffsetDateTime after);

    // Someone else's profile: live posts only, newest first (id breaks ties so paging is stable). A non-null
    // :blockViewer in a block with the author gets nothing (spec 4.5); the service answers 404 before that.
    // A null :blockViewer (admins, anonymous) makes every comparison in the subquery unknown, so NOT EXISTS
    // holds and nothing is filtered.
    @EntityGraph(attributePaths = {"user", "recipe"})
    @Query(value = """
            SELECT p FROM Post p
            WHERE p.user.id = :userId AND p.hiddenAt IS NULL
              AND NOT EXISTS (SELECT 1 FROM Block b
                              WHERE (b.id.blockerId = :blockViewer AND b.id.blockedId = p.user.id)
                                 OR (b.id.blockedId = :blockViewer AND b.id.blockerId = p.user.id))
            ORDER BY p.createdAt DESC, p.id DESC
            """, countQuery = """
            SELECT COUNT(p) FROM Post p
            WHERE p.user.id = :userId AND p.hiddenAt IS NULL
              AND NOT EXISTS (SELECT 1 FROM Block b
                              WHERE (b.id.blockerId = :blockViewer AND b.id.blockedId = p.user.id)
                                 OR (b.id.blockedId = :blockViewer AND b.id.blockerId = p.user.id))
            """)
    Page<Post> findLiveByUserId(@Param("userId") UUID userId,
                                @Param("blockViewer") UUID blockViewer,
                                Pageable pageable);

    // the owner's own list: hidden posts included
    @EntityGraph(attributePaths = {"user", "recipe"})
    Page<Post> findByUserIdOrderByCreatedAtDescIdDesc(UUID userId, Pageable pageable);

    // a page of posts with their authors and linked recipes in one query
    @EntityGraph(attributePaths = {"user", "recipe"})
    @Query("SELECT p FROM Post p WHERE p.id IN :ids")
    List<Post> findWithAuthorByIdIn(@Param("ids") Collection<UUID> ids);

    /**
     * One feed page plus one lookahead row (:limit is the page size plus one): live posts created up to :session, unwatched (group 0) before
     * watched (group 1), newest first, after the cursor when :hasCursor. A view counts as watched only when
     * seen_at < :session, so a view recorded during the visit leaves the post in group 0. The cursor arguments
     * are ignored (but must be non-null) when :hasCursor is false. A non-null :blockViewer leaves out posts by
     * anyone in a block with that person, either direction (spec 4.5); null (admins, signed out) filters nothing.
     * A non-null :followingOf keeps only posts by people that person follows (spec 4.6); null keeps everyone.
     * Both filters sit inside the CTE, before :limit, so the lookahead row and the cursor stay correct.
     */
    @Query(nativeQuery = true, value = """
            WITH f AS (
              SELECT p.id, p.created_at,
                     CASE WHEN v.seen_at IS NOT NULL AND v.seen_at < :session THEN 1 ELSE 0 END AS grp
              FROM posts p
              LEFT JOIN post_views v ON v.post_id = p.id AND v.user_id = :viewer
              WHERE p.hidden_at IS NULL AND p.created_at <= :session
                AND (CAST(:blockViewer AS uuid) IS NULL OR NOT EXISTS (
                      SELECT 1 FROM blocks b
                      WHERE (b.blocker_id = CAST(:blockViewer AS uuid) AND b.blocked_id = p.user_id)
                         OR (b.blocked_id = CAST(:blockViewer AS uuid) AND b.blocker_id = p.user_id)))
                AND (CAST(:followingOf AS uuid) IS NULL OR EXISTS (
                      SELECT 1 FROM follows fo
                      WHERE fo.follower_id = CAST(:followingOf AS uuid) AND fo.followee_id = p.user_id))
            )
            SELECT id, grp, CAST(floor(extract(epoch FROM created_at) * 1000000) AS bigint) AS created
            FROM f
            WHERE :hasCursor = false
               OR grp > :cGroup
               OR (grp = :cGroup AND (created_at < :cCreated OR (created_at = :cCreated AND id < :cId)))
            ORDER BY grp ASC, created_at DESC, id DESC
            LIMIT :limit
            """)
    List<FeedRow> feedPage(@Param("viewer") UUID viewer,
                           @Param("followingOf") UUID followingOf,
                           @Param("blockViewer") UUID blockViewer,
                           @Param("session") OffsetDateTime session,
                           @Param("hasCursor") boolean hasCursor,
                           @Param("cGroup") int cGroup,
                           @Param("cCreated") OffsetDateTime cCreated,
                           @Param("cId") UUID cId,
                           @Param("limit") int limit);
}
