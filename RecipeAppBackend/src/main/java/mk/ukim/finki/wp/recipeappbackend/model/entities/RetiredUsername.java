package mk.ukim.finki.wp.recipeappbackend.model.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/** Maps to public.retired_usernames (V17): a username an admin reset, which nobody can pick again. */
@Entity
@Table(name = "retired_usernames")
@Getter
@Setter
@NoArgsConstructor
public class RetiredUsername {

    @Id
    @Column(name = "username", length = 20)
    private String username;

    @Column(name = "retired_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime retiredAt;
}
