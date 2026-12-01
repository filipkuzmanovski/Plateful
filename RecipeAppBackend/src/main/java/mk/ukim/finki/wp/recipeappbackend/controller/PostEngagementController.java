package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.security.CurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.security.OptionalCurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.service.PostEngagementService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Views, likes and saves on posts, the caller's saved posts, and a person's profile posts (spec 4.4, 4.5, 6.3).
 * The writes are authenticated by SecurityConfig's deny-by-default; {@code GET /api/users/{id}/posts} is
 * public. The caller always comes from the JWT.
 */
@RestController
public class PostEngagementController {

    private final PostEngagementService engagementService;

    public PostEngagementController(PostEngagementService engagementService) {
        this.engagementService = engagementService;
    }

    @PutMapping("/api/posts/{id}/view")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void view(@CurrentUserId UUID userId, @PathVariable UUID id) {
        engagementService.view(userId, id);
    }

    @PutMapping("/api/posts/{id}/like")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void like(@CurrentUserId UUID userId, @PathVariable UUID id) {
        engagementService.like(userId, id);
    }

    @DeleteMapping("/api/posts/{id}/like")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unlike(@CurrentUserId UUID userId, @PathVariable UUID id) {
        engagementService.unlike(userId, id);
    }

    @PutMapping("/api/posts/{id}/save")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void save(@CurrentUserId UUID userId, @PathVariable UUID id) {
        engagementService.save(userId, id);
    }

    @DeleteMapping("/api/posts/{id}/save")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsave(@CurrentUserId UUID userId, @PathVariable UUID id) {
        engagementService.unsave(userId, id);
    }

    @GetMapping("/api/users/me/saved-posts")
    public Page<PostDto> savedPosts(@CurrentUserId UUID userId, Pageable pageable) {
        return engagementService.savedPosts(userId, pageable);
    }

    @GetMapping("/api/users/{id}/posts")
    public Page<PostDto> profilePosts(@OptionalCurrentUserId UUID viewerId, @PathVariable UUID id,
                                      @PageableDefault(size = 12) Pageable pageable) {
        return engagementService.profilePosts(viewerId, id, pageable);
    }
}
