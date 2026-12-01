package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.PostLike;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostLikeId;
import mk.ukim.finki.wp.recipeappbackend.model.projection.PostCount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PostLikeRepository extends JpaRepository<PostLike, PostLikeId> {

    // Posts with no likes do not appear; treat missing as 0.
    @Query("""
            SELECT new mk.ukim.finki.wp.recipeappbackend.model.projection.PostCount(l.id.postId, COUNT(l))
            FROM PostLike l
            WHERE l.id.postId IN :postIds
            GROUP BY l.id.postId
            """)
    List<PostCount> countByPostIds(@Param("postIds") Collection<UUID> postIds);

    @Query("SELECT l.id.postId FROM PostLike l WHERE l.id.userId = :userId AND l.id.postId IN :postIds")
    List<UUID> findLikedPostIds(@Param("userId") UUID userId, @Param("postIds") Collection<UUID> postIds);

    /** Returns the rows inserted, 0 or 1: repeating the request is harmless and race-free. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "INSERT INTO post_likes (user_id, post_id) "
            + "VALUES (:userId, :postId) ON CONFLICT (user_id, post_id) DO NOTHING")
    int insertIfAbsent(@Param("userId") UUID userId, @Param("postId") UUID postId);
}
