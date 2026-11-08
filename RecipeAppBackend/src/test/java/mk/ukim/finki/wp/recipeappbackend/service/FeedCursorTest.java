package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.PostException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class FeedCursorTest {

    private static String encoded(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void roundTrips() {
        FeedCursor cursor = new FeedCursor(1, OffsetDateTime.of(2026, 11, 8, 12, 0, 0, 123_456_000, ZoneOffset.UTC),
                UUID.randomUUID());

        FeedCursor back = FeedCursor.decode(cursor.encode());

        assertThat(back).isEqualTo(cursor);
    }

    @Test
    void garbage_isInvalidPost() {
        String zero = "00000000-0000-0000-0000-000000000000";
        for (String bad : new String[]{"%%%", "", encoded("not a cursor"), encoded("2|1|" + zero),
                encoded("0|abc|" + zero), encoded("0|1|not-a-uuid")}) {
            Throwable thrown = catchThrowable(() -> FeedCursor.decode(bad));

            assertThat(thrown).as(bad).isInstanceOf(PostException.class);
            PostException e = (PostException) thrown;
            assertThat(e.getCode()).isEqualTo(PostException.INVALID_POST);
            assertThat(e.getMessage()).isEqualTo("Bad cursor.");
        }
    }
}
