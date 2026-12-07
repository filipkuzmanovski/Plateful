package mk.ukim.finki.wp.recipeappbackend.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Deletes files from a storage bucket (recipe-videos, recipe-photos, avatars) through the Supabase Storage API, using
 * the service-role key (environment only). It never throws: with no key, or when the call fails, it logs a warning
 * that names the paths and nothing else (never the key, never the response) and returns false. Storage answers a
 * delete of a file that is already gone as a success, so a retry is safe.
 */
@Component
public class PostFileDeleter {

    private static final Logger log = LoggerFactory.getLogger(PostFileDeleter.class);

    private final RestClient client;
    private final String serviceRoleKey;

    @Autowired
    public PostFileDeleter(@Value("${app.storage.supabase-url}") String supabaseUrl,
                           @Value("${app.storage.service-role-key:}") String serviceRoleKey,
                           ObjectProvider<RestClient.Builder> builders) {
        // The project has no auto-configured RestClient.Builder (no spring-boot-restclient on the
        // classpath), so a plain one is the fallback, as in AiConfig.
        // This runs on the shared @Async executor: a stuck storage call must not hold a thread for long.
        this(supabaseUrl, serviceRoleKey,
                builders.getIfAvailable(RestClient::builder).requestFactory(withTimeouts()), true);
    }

    /** For tests, which bind their own request factory to the builder. */
    PostFileDeleter(String supabaseUrl, String serviceRoleKey, RestClient.Builder builder, boolean ready) {
        String base = supabaseUrl.endsWith("/") ? supabaseUrl.substring(0, supabaseUrl.length() - 1) : supabaseUrl;
        this.client = builder.baseUrl(base).build();
        this.serviceRoleKey = serviceRoleKey;
    }

    private static SimpleClientHttpRequestFactory withTimeouts() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        return factory;
    }

    /** True when storage accepted the delete (or there was nothing to delete); false when the files stay. */
    public boolean delete(String bucket, List<String> paths) {
        if (paths.isEmpty()) {
            return true;
        }
        if (serviceRoleKey == null || serviceRoleKey.isBlank()) {
            log.warn("SUPABASE_SERVICE_ROLE_KEY is not set; leaving these files in storage: {}", paths);
            return false;
        }
        try {
            client.method(HttpMethod.DELETE)
                    .uri("/storage/v1/object/{bucket}", bucket)
                    .header("Authorization", "Bearer " + serviceRoleKey)
                    .header("apikey", serviceRoleKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("prefixes", paths))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            // the exception message is left out on purpose: only the paths are safe to log
            log.warn("Could not delete these files from storage: {}", paths);
            return false;
        }
    }
}
