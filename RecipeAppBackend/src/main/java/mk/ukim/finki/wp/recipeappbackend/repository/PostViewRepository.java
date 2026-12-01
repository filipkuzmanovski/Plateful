package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.PostView;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostViewId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

public interface PostViewRepository extends JpaRepository<PostView, PostViewId> {

    /** Returns the rows inserted, 0 or 1: seeing a post twice is harmless and race-free. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "INSERT INTO post_views (user_id, post_id) "
            + "VALUES (:userId, :postId) ON CONFLICT (user_id, post_id) DO NOTHING")
    int insertIfAbsent(@Param("userId") UUID userId, @Param("postId") UUID postId);
}
