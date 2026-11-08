package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSave;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSaveId;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PostSaveRepository extends JpaRepository<PostSave, PostSaveId> {

    @Query("SELECT s.id.postId FROM PostSave s WHERE s.id.userId = :userId AND s.id.postId IN :postIds")
    List<UUID> findSavedPostIds(@Param("userId") UUID userId, @Param("postIds") Collection<UUID> postIds);

    // Newest save first, with the post fetched; post_id breaks ties so paging stays stable.
    @EntityGraph(attributePaths = "post")
    @Query(value = "SELECT s FROM PostSave s WHERE s.id.userId = :userId ORDER BY s.createdAt DESC, s.id.postId ASC",
            countQuery = "SELECT COUNT(s) FROM PostSave s WHERE s.id.userId = :userId")
    Page<PostSave> findByUserIdOrderByCreatedAtDesc(@Param("userId") UUID userId, Pageable pageable);

    /** Returns the rows inserted, 0 or 1: repeating the request is harmless and race-free. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "INSERT INTO post_saves (user_id, post_id) "
            + "VALUES (:userId, :postId) ON CONFLICT (user_id, post_id) DO NOTHING")
    int insertIfAbsent(@Param("userId") UUID userId, @Param("postId") UUID postId);

    // The saved list as people see it: live posts only, newest save first, authors and linked recipes in the
    // same query so building the DTOs costs no extra round trips.
    @EntityGraph(attributePaths = {"post", "post.user", "post.recipe"})
    @Query(value = "SELECT s FROM PostSave s JOIN s.post p WHERE s.id.userId = :userId AND p.hiddenAt IS NULL "
            + "ORDER BY s.createdAt DESC, s.id.postId ASC",
            countQuery = "SELECT COUNT(s) FROM PostSave s JOIN s.post p "
                    + "WHERE s.id.userId = :userId AND p.hiddenAt IS NULL")
    Page<PostSave> findLiveByUserId(@Param("userId") UUID userId, Pageable pageable);
}
