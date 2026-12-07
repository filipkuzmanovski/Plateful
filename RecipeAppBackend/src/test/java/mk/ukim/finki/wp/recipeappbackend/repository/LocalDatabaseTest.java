package mk.ukim.finki.wp.recipeappbackend.repository;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The local-only guard: the Supabase URL from application.properties must never count as local. */
class LocalDatabaseTest {

    @Test
    void theSupabasePoolerIsNotLocal() {
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://aws-0-eu-north-1.pooler.supabase.com:5432/postgres"))
                .isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://db.example.supabase.co:5432/postgres?sslmode=require"))
                .isFalse();
    }

    @Test
    void localhostAndLoopbackAreLocal() {
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://localhost:55433/plateful2")).isTrue();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://LOCALHOST/plateful")).isTrue();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://127.0.0.1:5432/postgres")).isTrue();
    }

    @Test
    void lookalikesAndOddUrlsAreNotLocal() {
        assertThat(LocalDatabase.isLocal(null)).isFalse();
        assertThat(LocalDatabase.isLocal("")).isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://localhost.evil.example:5432/db")).isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://127.0.0.1.nip.io/db")).isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://aws-0-eu-north-1.pooler.supabase.com/db?host=localhost"))
                .isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://localhost,aws-0-eu-north-1.pooler.supabase.com/db"))
                .isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql://user@localhost/db")).isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:postgresql:///db")).isFalse();
        assertThat(LocalDatabase.isLocal("jdbc:mysql://localhost/db")).isFalse();
    }
}
