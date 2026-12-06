package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * The people-search query against the real Postgres. Every fixture username carries a random token, and the
 * searches use that token, so the live users table cannot change what these tests see. Fixture names are
 * lowercase, so the test also runs before V18 is live. Writes stay in the rolled-back transaction.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class UserSearchDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserRepository users;

    private final String token = UUID.randomUUID().toString().replace("-", "").substring(0, 8);

    private UUID newUser(String username) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email, username) VALUES (?, 'Fix', 'Ture', ?, ?)",
                id, "search-" + id + "@example.test", username);
        return id;
    }

    private List<UUID> search(String q, UUID blockViewer) {
        String escaped = mk.ukim.finki.wp.recipeappbackend.service.UserService.likeEscape(q.toLowerCase());
        return users.searchByUsername("%" + escaped + "%", escaped + "%", blockViewer, PageRequest.of(0, 20))
                .stream().map(User::getId).toList();
    }

    @Test
    void startsWithFirst_thenAlphabetical_matchingIgnoringCase() {
        UUID startsB = newUser(token + "b");
        UUID startsA = newUser(token + "a");
        UUID containsC = newUser("c" + token + "z");
        UUID containsA = newUser("a" + token);
        newUser("zz" + token.substring(1)); // does not contain the token

        assertThat(search(token.toUpperCase(), null)).containsExactly(startsA, startsB, containsA, containsC);
    }

    @Test
    void underscoreAndPercentMatchLiterally() {
        UUID underscore = newUser(token + "_x");
        newUser(token + "ax");

        assertThat(search(token + "_", null)).containsExactly(underscore);
        assertThat(search(token + "%", null)).isEmpty();
    }

    @Test
    void leavesOutPeopleWithNoUsername() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email) VALUES (?, ?, 'Ture', ?)",
                id, token, "search-" + id + "@example.test");
        UUID named = newUser(token + "n");

        assertThat(search(token, null)).containsExactly(named);
    }

    @Test
    void blocksFilterBothWays_andANullViewerSeesEveryone() {
        UUID viewer = newUser(token + "v");
        UUID blockedByViewer = newUser(token + "w");
        UUID blockingViewer = newUser(token + "x");
        UUID free = newUser(token + "y");
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", viewer, blockedByViewer);
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", blockingViewer, viewer);

        assertThat(search(token, viewer)).containsExactly(viewer, free);
        assertThat(search(token, null)).containsExactly(viewer, blockedByViewer, blockingViewer, free);
    }
}
