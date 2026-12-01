package mk.ukim.finki.wp.recipeappbackend.storage;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The project has no auto-configured RestClient.Builder (no spring-boot-restclient on the classpath),
 * so the deleter must start without one. It once asked for the builder directly and the app failed to start.
 */
class PostFileDeleterWiringTest {

    @Test
    void startsWithoutARestClientBuilderBean() {
        new ApplicationContextRunner()
                .withPropertyValues("app.storage.supabase-url=https://storage.example.test")
                .withBean(PostFileDeleter.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PostFileDeleter.class);
                });
    }
}
