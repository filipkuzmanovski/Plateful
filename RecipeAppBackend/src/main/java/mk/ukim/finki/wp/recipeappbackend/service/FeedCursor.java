package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.PostException;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

/**
 * Keyset position in the feed: the last row's (watched group, created_at, id). Encoded as base64url of
 * {@code group|epochMicros|uuid}; the client treats it as opaque.
 */
public record FeedCursor(int group, OffsetDateTime createdAt, UUID id) {

    public String encode() {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, createdAt.toInstant());
        String raw = group + "|" + micros + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static FeedCursor decode(String value) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", -1);
            if (parts.length != 3) {
                throw bad();
            }
            int group = Integer.parseInt(parts[0]);
            if (group != 0 && group != 1) {
                throw bad();
            }
            OffsetDateTime createdAt = Instant.EPOCH.plus(Long.parseLong(parts[1]), ChronoUnit.MICROS)
                    .atOffset(ZoneOffset.UTC);
            return new FeedCursor(group, createdAt, UUID.fromString(parts[2]));
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException e) {
            throw bad();
        }
    }

    private static PostException bad() {
        return PostException.invalid("Bad cursor.");
    }
}
