package mk.ukim.finki.wp.recipeappbackend.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Deletes files from the recipe-videos bucket through the Supabase Storage API, using the service-role key
 * (environment only). It never throws: with no key, or when the call fails, it logs a warning that names
 * the paths and nothing else (never the key, never the response) and returns.
 */
@Component
public class PostFileDeleter {

    private static final Logger log = LoggerFactory.getLogger(PostFileDeleter.class);

    private final RestClient client;
    private final String serviceRoleKey;

    public PostFileDeleter(@Value("${app.storage.supabase-url}") String supabaseUrl,
                           @Value("${app.storage.service-role-key:}") String serviceRoleKey,
                           RestClient.Builder builder) {
        String base = supabaseUrl.endsWith("/") ? supabaseUrl.substring(0, supabaseUrl.length() - 1) : supabaseUrl;
        this.client = builder.baseUrl(base).build();
        this.serviceRoleKey = serviceRoleKey;
    }

    public void delete(List<String> paths) {
        if (paths.isEmpty()) {
            return;
        }
        if (serviceRoleKey == null || serviceRoleKey.isBlank()) {
            log.warn("SUPABASE_SERVICE_ROLE_KEY is not set; leaving these files in storage: {}", paths);
            return;
        }
        try {
            client.method(HttpMethod.DELETE)
                    .uri("/storage/v1/object/recipe-videos")
                    .header("Authorization", "Bearer " + serviceRoleKey)
                    .header("apikey", serviceRoleKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("prefixes", paths))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            // the exception message is left out on purpose: only the paths are safe to log
            log.warn("Could not delete these files from storage: {}", paths);
        }
    }
}
