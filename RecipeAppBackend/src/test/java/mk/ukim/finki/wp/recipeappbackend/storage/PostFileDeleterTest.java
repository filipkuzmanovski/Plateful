package mk.ukim.finki.wp.recipeappbackend.storage;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.web.client.RestClient;
import org.springframework.test.web.client.MockRestServiceServer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PostFileDeleterTest {

    private static final String URL = "https://storage.example.test";
    private static final String KEY = "test-service-role-key-do-not-log-1234";
    private static final List<String> PATHS = List.of("u/clip.mp4", "u/poster.jpg");

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(PostFileDeleter.class);

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private MockRestServiceServer server;

    private PostFileDeleter deleterWithKey(String key) {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        return new PostFileDeleter(URL, key, builder, true);
    }

    @Test
    void delete_sendsBothPathsWithServiceKey() {
        PostFileDeleter deleter = deleterWithKey(KEY);
        server.expect(requestTo(URL + "/storage/v1/object/recipe-videos"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", "Bearer " + KEY))
                .andExpect(header("apikey", KEY))
                .andExpect(jsonPath("$.prefixes[0]").value("u/clip.mp4"))
                .andExpect(jsonPath("$.prefixes[1]").value("u/poster.jpg"))
                .andRespond(withSuccess("[]", org.springframework.http.MediaType.APPLICATION_JSON));

        deleter.delete("recipe-videos", PATHS);

        server.verify();
    }

    @Test
    void delete_blankKey_skipsWithoutRequest() {
        PostFileDeleter deleter = deleterWithKey("");

        deleter.delete("recipe-videos", PATHS);

        server.verify(); // no expectations were set, so any request would have failed
        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getFormattedMessage()).contains("u/clip.mp4", "u/poster.jpg");
    }

    @Test
    void delete_serverError_doesNotThrow() {
        PostFileDeleter deleter = deleterWithKey(KEY);
        server.expect(requestTo(URL + "/storage/v1/object/recipe-videos")).andRespond(withServerError());

        deleter.delete("recipe-videos", PATHS);

        server.verify();
        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getFormattedMessage()).contains("u/clip.mp4", "u/poster.jpg");
    }

    @Test
    void delete_neverLogsKey() {
        PostFileDeleter failing = deleterWithKey(KEY);
        server.expect(requestTo(URL + "/storage/v1/object/recipe-videos")).andRespond(withServerError());
        failing.delete("recipe-videos", PATHS);
        deleterWithKey("").delete("recipe-videos", PATHS);

        assertThat(logs.list).isNotEmpty();
        for (ILoggingEvent event : logs.list) {
            assertThat(event.getFormattedMessage()).doesNotContain(KEY);
            assertThat(event.getThrowableProxy()).isNull();
        }
    }

    @Test
    void delete_saysWhetherTheFilesWereDeleted() {
        PostFileDeleter deleter = deleterWithKey(KEY);
        server.expect(requestTo(URL + "/storage/v1/object/recipe-videos"))
                .andRespond(withSuccess("[]", org.springframework.http.MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL + "/storage/v1/object/recipe-videos")).andRespond(withServerError());

        assertThat(deleter.delete("recipe-videos", PATHS)).isTrue();
        assertThat(deleter.delete("recipe-videos", PATHS)).isFalse();
        assertThat(deleter.delete("recipe-videos", List.of())).isTrue();
        server.verify();

        assertThat(deleterWithKey("").delete("recipe-videos", PATHS)).isFalse();
    }

    @Test
    void delete_avatarsBucket_callsTheAvatarsEndpoint() {
        PostFileDeleter deleter = deleterWithKey(KEY);
        server.expect(requestTo(URL + "/storage/v1/object/avatars"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(jsonPath("$.prefixes[0]").value("u/old.webp"))
                .andRespond(withSuccess("[]", org.springframework.http.MediaType.APPLICATION_JSON));

        deleter.delete("avatars", List.of("u/old.webp"));

        server.verify();
    }
}
