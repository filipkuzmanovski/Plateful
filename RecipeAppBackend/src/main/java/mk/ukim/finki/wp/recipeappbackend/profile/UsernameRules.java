package mk.ukim.finki.wp.recipeappbackend.profile;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** The one place that decides what a username may look like. */
public final class UsernameRules {

    /** Names nobody may pick. Kept here so the list lives in one place. */
    static final Set<String> RESERVED = Set.of(
            "admin", "administrator", "plateful", "support", "help", "moderator", "mod",
            "staff", "official", "system", "null", "undefined", "me");

    private static final Pattern FORMAT = Pattern.compile("^[A-Za-z0-9._]{3,20}$");

    private UsernameRules() {
    }

    /** Trim only: a username keeps the capitals typed. Comparisons are case-insensitive. Null stays null. */
    public static String normalize(String raw) {
        return raw == null ? null : raw.trim();
    }

    /** The form a name is stored in retired_usernames and compared by: lower-case. */
    public static String key(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    /** "format" or "reserved" (any case) for a normalized name that cannot be used; empty when it is acceptable. */
    public static Optional<String> problem(String normalized) {
        if (normalized == null) {
            return Optional.of("format");
        }
        if (RESERVED.contains(normalized.toLowerCase(Locale.ROOT))) { // checked first: "me" is reserved, not merely too short
            return Optional.of("reserved");
        }
        if (!FORMAT.matcher(normalized).matches()
                || normalized.startsWith(".") || normalized.endsWith(".") || normalized.contains("..")) {
            return Optional.of("format");
        }
        return Optional.empty();
    }
}
