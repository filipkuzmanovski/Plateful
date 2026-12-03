package mk.ukim.finki.wp.recipeappbackend.controller;

import jakarta.validation.Valid;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.UserCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.RecipeDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UsernameAvailabilityDto;
import mk.ukim.finki.wp.recipeappbackend.security.CurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.security.OptionalCurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.service.RecipeService;
import mk.ukim.finki.wp.recipeappbackend.service.UserService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final RecipeService recipeService;

    public UserController(UserService userService, RecipeService recipeService) {
        this.userService = userService;
        this.recipeService = recipeService;
    }

    /**
     * Get-or-create my profile after Supabase signup. Idempotent — safe to
     * retry, returns the existing profile if it's already there. id and
     * email come from the verified JWT, never the body.
     */
    @PostMapping("/me")
    public MyProfileDto createMyProfile(@CurrentUserId UUID userId,
                                        @AuthenticationPrincipal Jwt jwt,
                                        @Valid @RequestBody UserCreateDto dto) {
        return userService.getOrCreate(userId, jwt.getClaimAsString("email"), dto);
    }

    /** 404 here = "profile not provisioned yet" — the frontend's cue to collect names. */
    @GetMapping("/me")
    public MyProfileDto myProfile(@CurrentUserId UUID userId) {
        return userService.myProfile(userId);
    }

    @PutMapping("/me")
    public MyProfileDto updateMyProfile(@CurrentUserId UUID userId,
                                        @Valid @RequestBody UserCreateDto dto) {
        return userService.updateProfile(userId, dto);
    }

    /** Live check for the username field; signed in only (see SecurityConfig). */
    @GetMapping("/username-available")
    public UsernameAvailabilityDto usernameAvailable(@RequestParam(required = false) String username) {
        return userService.checkAvailable(username);
    }

    @GetMapping("/{id}")
    public UserDisplayDto publicProfile(@PathVariable UUID id) {
        return userService.getById(id);
    }

    @GetMapping("/{id}/recipes")
    public Page<RecipeDisplayDto> recipesByUser(@OptionalCurrentUserId UUID viewerId,
                                                @PathVariable UUID id, Pageable pageable) {
        return recipeService.getByAuthor(id, viewerId, pageable);
    }
}
