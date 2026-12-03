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

    private static final Pattern FORMAT = Pattern.compile("^[a-z0-9._]{3,20}$");

    private UsernameRules() {
    }

    /** Trim and lower-case; null stays null. */
    public static String normalize(String raw) {
        return raw == null ? null : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** "format" or "reserved" for a normalized name that cannot be used; empty when it is acceptable. */
    public static Optional<String> problem(String normalized) {
        if (normalized == null) {
            return Optional.of("format");
        }
        if (RESERVED.contains(normalized)) { // checked first: "me" is reserved, not merely too short
            return Optional.of("reserved");
        }
        if (!FORMAT.matcher(normalized).matches()
                || normalized.startsWith(".") || normalized.endsWith(".") || normalized.contains("..")) {
            return Optional.of("format");
        }
        return Optional.empty();
    }
}
