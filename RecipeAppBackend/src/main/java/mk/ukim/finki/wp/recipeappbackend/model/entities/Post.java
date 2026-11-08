package mk.ukim.finki.wp.recipeappbackend.model.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Maps to public.posts (V16): a short video post with an optional caption and an optional linked recipe.
 * Hidden while reports are open ({@code hiddenAt} set); the recipe link is cleared if the recipe is deleted.
 */
@Entity
@Table(name = "posts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Post {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "caption", length = 300)
    private String caption;

    @Column(name = "video_path", nullable = false, columnDefinition = "text")
    private String videoPath;

    @Column(name = "video_poster_path", nullable = false, columnDefinition = "text")
    private String videoPosterPath;

    // The column is SMALLINT (1-60). Without the JDBC type hint, ddl-auto=validate expects INTEGER for
    // an Integer field and fails at startup (see V2__widen_smallint_columns.sql).
    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "video_duration_seconds", nullable = false)
    private Integer videoDurationSeconds;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recipe_id")
    private Recipe recipe;

    @Column(name = "hidden_at")
    private OffsetDateTime hiddenAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public boolean isLive() {
        return hiddenAt == null;
    }
}
