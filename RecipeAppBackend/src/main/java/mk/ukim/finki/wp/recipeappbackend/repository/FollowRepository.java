package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.Follow;
import mk.ukim.finki.wp.recipeappbackend.model.entities.FollowId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface FollowRepository extends JpaRepository<Follow, FollowId> {

    long countByIdFolloweeId(UUID followeeId);

    long countByIdFollowerId(UUID followerId);

    /** Follower counts for several people in one query: rows of {followeeId, count}; people with none are absent. */
    @Query("SELECT f.id.followeeId, COUNT(f) FROM Follow f WHERE f.id.followeeId IN :ids GROUP BY f.id.followeeId")
    List<Object[]> countFollowersByIds(@Param("ids") Collection<UUID> ids);

    long countByIdFollowerIdAndCreatedAtAfter(UUID followerId, OffsetDateTime after);

    /** Removes the follow in both directions; returns the rows deleted (0 to 2). */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            DELETE FROM Follow f
            WHERE (f.id.followerId = :a AND f.id.followeeId = :b)
               OR (f.id.followerId = :b AND f.id.followeeId = :a)
            """)
    int deleteBetween(@Param("a") UUID a, @Param("b") UUID b);

    /** The people who follow {@code userId}, newest follow first. */
    @Query(value = """
            SELECT u FROM Follow f, User u
            WHERE f.id.followeeId = :userId AND u.id = f.id.followerId
            ORDER BY f.createdAt DESC, u.id
            """, countQuery = "SELECT COUNT(f) FROM Follow f WHERE f.id.followeeId = :userId")
    Page<User> findFollowers(@Param("userId") UUID userId, Pageable pageable);

    /** The people {@code userId} follows, newest follow first. */
    @Query(value = """
            SELECT u FROM Follow f, User u
            WHERE f.id.followerId = :userId AND u.id = f.id.followeeId
            ORDER BY f.createdAt DESC, u.id
            """, countQuery = "SELECT COUNT(f) FROM Follow f WHERE f.id.followerId = :userId")
    Page<User> findFollowing(@Param("userId") UUID userId, Pageable pageable);

    /** Which of {@code followeeIds} {@code followerId} follows: one query for a whole page of post authors. */
    @Query("""
            SELECT f.id.followeeId FROM Follow f
            WHERE f.id.followerId = :followerId AND f.id.followeeId IN :followeeIds
            """)
    List<UUID> findFolloweeIds(@Param("followerId") UUID followerId,
                               @Param("followeeIds") Collection<UUID> followeeIds);
}
