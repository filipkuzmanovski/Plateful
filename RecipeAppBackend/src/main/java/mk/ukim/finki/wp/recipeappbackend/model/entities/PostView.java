package mk.ukim.finki.wp.recipeappbackend.model.entities;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Maps to public.post_views: the user has seen the post. Rows are written through
 * {@code PostViewRepository.insertIfAbsent}; {@code seen_at} is set by the database.
 */
@Entity
@Table(name = "post_views")
@Getter
@Setter
@NoArgsConstructor
public class PostView {

    @EmbeddedId
    private PostViewId id;

    @Column(name = "seen_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime seenAt;
}
