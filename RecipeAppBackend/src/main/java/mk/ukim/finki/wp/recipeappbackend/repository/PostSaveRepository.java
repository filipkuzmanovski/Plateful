package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSave;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSaveId;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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
}
