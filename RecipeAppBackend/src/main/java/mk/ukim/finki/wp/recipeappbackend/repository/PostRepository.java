package mk.ukim.finki.wp.recipeappbackend.repository;

import jakarta.persistence.LockModeType;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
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

    // someone else's profile: live posts only, newest first (id breaks ties so paging is stable)
    Page<Post> findByUserIdAndHiddenAtIsNullOrderByCreatedAtDescIdDesc(UUID userId, Pageable pageable);

    // the owner's own list: hidden posts included
    Page<Post> findByUserIdOrderByCreatedAtDescIdDesc(UUID userId, Pageable pageable);

    // a page of posts with their authors and linked recipes in one query
    @EntityGraph(attributePaths = {"user", "recipe"})
    @Query("SELECT p FROM Post p WHERE p.id IN :ids")
    List<Post> findWithAuthorByIdIn(@Param("ids") Collection<UUID> ids);
}
