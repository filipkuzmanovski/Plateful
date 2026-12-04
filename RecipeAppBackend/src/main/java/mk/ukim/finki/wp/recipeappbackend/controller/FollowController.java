package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.security.CurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.service.FollowService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Follows (spec 4.4). Signed in only: PUT/DELETE are deny-by-default and GET /me/** is listed in SecurityConfig. */
@RestController
@RequestMapping("/api/users")
public class FollowController {

    /** Fixed on purpose: a client-sent size is ignored. */
    static final int PAGE_SIZE = 20;

    private final FollowService followService;

    public FollowController(FollowService followService) {
        this.followService = followService;
    }

    @PutMapping("/{id}/follow")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void follow(@CurrentUserId UUID userId, @PathVariable UUID id) {
        followService.follow(userId, id);
    }

    @DeleteMapping("/{id}/follow")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfollow(@CurrentUserId UUID userId, @PathVariable UUID id) {
        followService.unfollow(userId, id);
    }

    @GetMapping("/me/followers")
    public Page<UserDisplayDto> followers(@CurrentUserId UUID userId,
                                          @RequestParam(defaultValue = "0") int page) {
        return followService.followers(userId, PageRequest.of(Math.max(page, 0), PAGE_SIZE));
    }

    @GetMapping("/me/following")
    public Page<UserDisplayDto> following(@CurrentUserId UUID userId,
                                          @RequestParam(defaultValue = "0") int page) {
        return followService.following(userId, PageRequest.of(Math.max(page, 0), PAGE_SIZE));
    }
}
