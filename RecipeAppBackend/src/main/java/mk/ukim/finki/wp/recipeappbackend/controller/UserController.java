package mk.ukim.finki.wp.recipeappbackend.controller;

import jakarta.validation.Valid;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.AvatarSetDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.UserCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.RecipeDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.ProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserSearchResultDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UsernameAvailabilityDto;
import mk.ukim.finki.wp.recipeappbackend.security.CurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.security.OptionalCurrentUserId;
import mk.ukim.finki.wp.recipeappbackend.service.AvatarService;
import mk.ukim.finki.wp.recipeappbackend.service.RecipeService;
import mk.ukim.finki.wp.recipeappbackend.service.UserService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final RecipeService recipeService;
    private final AvatarService avatarService;

    public UserController(UserService userService, RecipeService recipeService, AvatarService avatarService) {
        this.userService = userService;
        this.avatarService = avatarService;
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

    /** Record an avatar already uploaded to the avatars bucket; the previous file is deleted after commit. */
    @PutMapping("/me/avatar")
    public MyProfileDto setAvatar(@CurrentUserId UUID userId, @RequestBody AvatarSetDto dto) {
        return avatarService.set(userId, dto.path());
    }

    @DeleteMapping("/me/avatar")
    public MyProfileDto removeAvatar(@CurrentUserId UUID userId) {
        return avatarService.remove(userId);
    }

    /** Live check for the username field; signed in only (see SecurityConfig). */
    @GetMapping("/username-available")
    public UsernameAvailabilityDto usernameAvailable(@RequestParam(required = false) String username) {
        return userService.checkAvailable(username);
    }

    /** People search by username; public. Answers 400 unless q is 1 to 20 characters after trimming. */
    @GetMapping("/search")
    public List<UserSearchResultDto> search(@OptionalCurrentUserId UUID viewerId,
                                            @RequestParam(required = false) String q) {
        return userService.search(viewerId, q);
    }

    @GetMapping("/{id}")
    public ProfileDto publicProfile(@OptionalCurrentUserId UUID viewerId, @PathVariable UUID id) {
        return userService.getById(viewerId, id);
    }

    @GetMapping("/{id}/recipes")
    public Page<RecipeDisplayDto> recipesByUser(@OptionalCurrentUserId UUID viewerId,
                                                @PathVariable UUID id, Pageable pageable) {
        return recipeService.getByAuthor(id, viewerId, pageable);
    }
}
