package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.Block;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/** The one-query-per-page block lookup behind a comment's authorInBlock, against the real Postgres. */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class BlockBetweenDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private BlockRepository blocks;

    private UUID newUser() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email, username) VALUES (?, 'Fix', 'Ture', ?, ?)",
                id, "fixture-" + id + "@example.test", "u" + id.toString().replace("-", "").substring(0, 12));
        return id;
    }

    @Test
    void findBetweenViewerAndAny_findsBothDirections_andNothingElse() {
        UUID viewer = newUser();
        UUID blockedByViewer = newUser();
        UUID blockedViewer = newUser();
        UUID unrelated = newUser();
        UUID thirdParty = newUser();
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", viewer, blockedByViewer);
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", blockedViewer, viewer);
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", unrelated, thirdParty);

        List<Block> found = blocks.findBetweenViewerAndAny(viewer,
                List.of(blockedByViewer, blockedViewer, unrelated, thirdParty));

        assertThat(found).hasSize(2);
        assertThat(blocks.findBetweenViewerAndAny(viewer, List.of(unrelated, thirdParty))).isEmpty();
    }
}
