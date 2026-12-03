package mk.ukim.finki.wp.recipeappbackend.controller;

import jakarta.validation.Valid;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostUpdateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.CanPostDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.security.CurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.security.OptionalCurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.service.FeedService;
import mk.ukim.finki.wp.recipeappbackend.service.PostService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Video posts (spec 4.1 to 4.3). Reading one post is public (SecurityConfig); posting, editing, deleting and
 * {@code can-post} need a signed-in caller, and the MFA filter guards the writes. The caller always comes from
 * the JWT.
 */
@RestController
@RequestMapping("/api/posts")
public class PostController {

    private final PostService postService;
    private final FeedService feedService;

    public PostController(PostService postService, FeedService feedService) {
        this.postService = postService;
        this.feedService = feedService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PostDto create(@CurrentUserId UUID userId, @Valid @RequestBody PostCreateDto body) {
        return postService.create(userId, body);
    }

    @GetMapping("/can-post")
    public CanPostDto canPost(@CurrentUserId UUID userId) {
        return postService.canPost(userId);
    }

    /** Open to everyone, except {@code following=true}, which needs a sign-in. {@code session} is optional: the server anchors it on the first page and returns it. */
    @GetMapping("/feed")
    public FeedPageDto feed(@OptionalCurrentUserId UUID viewerId,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                            OffsetDateTime session,
                            @RequestParam(required = false) String cursor,
                            @RequestParam(defaultValue = "false") boolean following) {
        // The route is public, so the signed-in requirement for the Following feed is checked here.
        if (following && viewerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return feedService.page(viewerId, session, cursor, following);
    }

    @GetMapping("/{id}")
    public PostDto get(@OptionalCurrentUserId UUID viewerId, @PathVariable UUID id) {
        return postService.get(viewerId, id);
    }

    @PutMapping("/{id}")
    public PostDto update(@CurrentUserId UUID userId, @PathVariable UUID id, @RequestBody PostUpdateDto body) {
        return postService.update(userId, id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUserId UUID userId, @PathVariable UUID id) {
        postService.delete(userId, id);
    }
}
