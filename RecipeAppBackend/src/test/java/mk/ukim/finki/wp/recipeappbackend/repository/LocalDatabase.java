package mk.ukim.finki.wp.recipeappbackend.repository;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Guard for database tests that create roles, grant, SET ROLE or write to auth.users. Those run only against a
 * throwaway local Postgres, never against the shared Supabase database, even inside a rolled-back transaction:
 * role DDL and auth-schema writes on the live database are forbidden (and Supabase has its own triggers on
 * auth.users). Local means the JDBC URL names exactly one host, and it is localhost or 127.0.0.1.
 */
final class LocalDatabase {

    // jdbc:postgresql://<authority>/... ; the authority ends at the first '/', '?' or '#'
    private static final Pattern AUTHORITY = Pattern.compile("^jdbc:postgresql://([^/?#]*)", Pattern.CASE_INSENSITIVE);

    private LocalDatabase() {
    }

    /** True only for a single-host PostgreSQL JDBC URL whose host is localhost or 127.0.0.1. */
    static boolean isLocal(String jdbcUrl) {
        if (jdbcUrl == null) {
            return false;
        }
        Matcher m = AUTHORITY.matcher(jdbcUrl.trim());
        if (!m.find()) {
            return false;
        }
        String authority = m.group(1);
        // user info, several hosts, or an IPv6 literal: not something these tests ever run against locally
        if (authority.isEmpty() || authority.contains("@") || authority.contains(",") || authority.startsWith("[")) {
            return false;
        }
        int colon = authority.indexOf(':');
        String host = colon < 0 ? authority : authority.substring(0, colon);
        return host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1");
    }

    /** The URL of the database this JdbcTemplate talks to, from the connection's metadata. */
    static String url(JdbcTemplate jdbc) {
        return jdbc.execute((ConnectionCallback<String>) c -> c.getMetaData().getURL());
    }

    /** Skips the calling test unless the database is local. */
    static void assumeLocal(JdbcTemplate jdbc) {
        assumeTrue(isLocal(url(jdbc)), "Local database only: this test creates roles or writes to auth.users, "
                + "which must never happen on the shared Supabase database");
    }
}
