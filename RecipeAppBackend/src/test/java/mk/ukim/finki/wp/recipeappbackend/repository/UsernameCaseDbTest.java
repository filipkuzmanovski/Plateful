package mk.ukim.finki.wp.recipeappbackend.repository;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Checks V18 (case-insensitive usernames) against the real Postgres. Skips until the backend has been
 * restarted so Flyway applies V18 (Flyway is disabled here on purpose). Writes stay in the rolled-back
 * transaction; a constraint violation aborts it, so each such check is the last statement of its test.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class UsernameCaseDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserRepository users;

    private void requireV18() {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE schemaname = 'public' AND indexname = 'users_username_lower_key'",
                Integer.class);
        assumeTrue(n != null && n > 0, "V18 is not live yet: restart the backend so Flyway applies it");
    }

    private UUID newUser(String username) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email, username) VALUES (?, 'Fix', 'Ture', ?, ?)",
                id, "fixture-" + id + "@example.test", username);
        return id;
    }

    private String unique() {
        return "Zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    @Test
    void aCapitalisedUsernameIsStoredAsTyped_andFoundIgnoringCase() {
        requireV18();
        String name = unique();
        UUID id = newUser(name);

        assertThat(users.findByUsername(name.toLowerCase()).map(u -> u.getUsername())).contains(name);
        assertThat(users.findByUsername(name.toUpperCase()).map(u -> u.getId())).contains(id);
    }

    @Test
    void theSameNameInAnotherCaseViolatesTheUniqueIndex() {
        requireV18();
        String name = unique();
        newUser(name);
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", other);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO users (id, first_name, last_name, email, username) VALUES (?, 'Fix', 'Ture', ?, ?)",
                other, "fixture-" + other + "@example.test", name.toLowerCase()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
