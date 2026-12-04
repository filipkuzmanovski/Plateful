package mk.ukim.finki.wp.recipeappbackend.profile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class UsernameRulesTest {

    @Test
    void normalizeTrimsAndLowerCases() {
        assertThat(UsernameRules.normalize(" Ana.Cooks ")).isEqualTo("ana.cooks");
        assertThat(UsernameRules.normalize(null)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ana_1", "a.b", "abc", "a_b", "12345678901234567890"})
    void validNamesHaveNoProblem(String name) {
        assertThat(UsernameRules.problem(name)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "123456789012345678901", ".ana", "ana.", "a..b", "ana!", "Ana", "a b", ""})
    void badFormatIsFormat(String name) {
        assertThat(UsernameRules.problem(name)).isEqualTo(Optional.of("format"));
    }

    @Test
    void nullIsFormat() {
        assertThat(UsernameRules.problem(null)).isEqualTo(Optional.of("format"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "me", "plateful", "support", "undefined"})
    void reservedNamesAreReserved(String name) {
        assertThat(UsernameRules.problem(name)).isEqualTo(Optional.of("reserved"));
    }
}
