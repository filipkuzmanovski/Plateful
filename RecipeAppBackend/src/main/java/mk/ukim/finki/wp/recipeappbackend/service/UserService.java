package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.model.createDTO.UserCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.ProfileDto;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.FollowId;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserPreferencesRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.exception.InvalidUsernameException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UsernameAvailabilityDto;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameRules;
import mk.ukim.finki.wp.recipeappbackend.repository.RetiredUsernameRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserSearchResultDto;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Profile management. Identity (id, email) always arrives as parameters
 * extracted from the verified JWT by the controller — never from a request
 * body (see UserCreateDto's BUGFIX note).
 */
@Service
public class UserService {

    private final UserRepository userRepository;
    private final RecipeRepository recipeRepository;
    private final UserPreferencesRepository userPreferencesRepository;
    private final RetiredUsernameRepository retiredUsernameRepository;
    private final AvatarPaths avatarPaths;
    private final Blocks blocks;
    private final BlockRepository blockRepository;
    private final FollowRepository followRepository;

    public UserService(UserRepository userRepository, RecipeRepository recipeRepository,
                       UserPreferencesRepository userPreferencesRepository,
                       RetiredUsernameRepository retiredUsernameRepository,
                       AvatarPaths avatarPaths, Blocks blocks, BlockRepository blockRepository,
                       FollowRepository followRepository) {
        this.followRepository = followRepository;
        this.blocks = blocks;
        this.blockRepository = blockRepository;
        this.avatarPaths = avatarPaths;
        this.retiredUsernameRepository = retiredUsernameRepository;
        this.userRepository = userRepository;
        this.recipeRepository = recipeRepository;
        this.userPreferencesRepository = userPreferencesRepository;
    }

    /**
     * Called after Supabase signup, when the frontend first hits our API.
     * Idempotent on purpose: if the profile already exists (double-click,
     * retried request), we return it instead of failing — creating a profile
     * twice is not an error worth surfacing to the user.
     */
    // Not @Transactional on purpose: a failed insert aborts a Postgres transaction, and the retry
    // lookup below must run in a fresh one. Each repository call is its own transaction.
    public MyProfileDto getOrCreate(UUID id, String email, UserCreateDto dto) {
        User user = userRepository.findById(id).orElse(null);
        if (user == null) {
            String username = UsernameRules.normalize(dto.username());
            ensureUsable(username, id);
            try {
                user = userRepository.saveAndFlush(new UserCreateDto(dto.firstName(), dto.lastName(), username)
                        .toEntity(id, email));
            } catch (DataIntegrityViolationException e) {
                // A concurrent create of this same id may have won: then return its profile, as a retry would.
                user = userRepository.findById(id)
                        .orElseThrow(() -> new InvalidUsernameException("taken")); // the username unique index
            }
        }
        return toMyProfile(user);
    }

    /** The signed-in user's own profile, including isAdmin and how many of their recipes were rejected. */
    @Transactional(readOnly = true)
    public MyProfileDto myProfile(UUID id) {
        return userRepository.findById(id)
                .map(this::toMyProfile)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
    }

    @Transactional(readOnly = true)
    public ProfileDto getById(UUID viewerId, UUID id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
        if (blocks.between(viewerId, id)) {
            if (blockRepository.existsById(new BlockId(viewerId, id))) {
                // The viewer blocked them: a stub so the viewer can unblock, with no avatar and no counts.
                return new ProfileDto(id, user.getUsername(), null, 0, 0, false, true);
            }
            throw new ResourceNotFoundException("User", id); // they blocked the viewer
        }
        // Read the block row itself, not Blocks.between: that exempts admins, who must still see (and undo) their own block.
        boolean followedByMe = viewerId != null && followRepository.existsById(new FollowId(viewerId, id));
        boolean blockedByMe = viewerId != null && blockRepository.existsById(new BlockId(viewerId, id));
        return ProfileDto.of(user, avatarPaths, followRepository.countByIdFolloweeId(id),
                followRepository.countByIdFollowerId(id), followedByMe, blockedByMe);
    }

    /**
     * Update own names and username (the username is required). No ownership check needed: the id IS the
     * authenticated user's id from the JWT. A person with no username yet sets one through this
     * same call.
     * <p>
     * The row is locked ({@code findForUpdateById}) before it is read: the flush writes every column, so an
     * unlocked read overlapping a photo change, an admin Remove photo or an admin Reset username would write
     * the stale avatar_path or username back and undo it.
     */
    @Transactional
    public MyProfileDto updateProfile(UUID id, UserCreateDto dto) {
        User user = userRepository.findForUpdateById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
        String username = UsernameRules.normalize(dto.username());
        ensureUsable(username, id); // required on every edit; null or blank is "format"
        user.setUsername(username);
        user.setFirstName(dto.firstName());
        user.setLastName(dto.lastName());
        try {
            userRepository.flush(); // surface the unique index now, so it maps to "taken"
        } catch (DataIntegrityViolationException e) {
            throw new InvalidUsernameException("taken");
        }
        return toMyProfile(user);
    }

    /** The live check behind the username field: reason is format, reserved, taken, or null when free. */
    @Transactional(readOnly = true)
    public UsernameAvailabilityDto checkAvailable(String raw) {
        String username = UsernameRules.normalize(raw);
        String reason = UsernameRules.problem(username).orElse(null);
        if (reason == null && isTaken(username, null)) {
            reason = "taken";
        }
        return new UsernameAvailabilityDto(reason == null, reason);
    }

    private void ensureUsable(String username, UUID self) {
        UsernameRules.problem(username).ifPresent(reason -> {
            throw new InvalidUsernameException(reason);
        });
        if (isTaken(username, self)) {
            throw new InvalidUsernameException("taken");
        }
    }

    /** Held by someone else, or retired by an admin reset. */
    private boolean isTaken(String username, UUID self) {
        boolean heldByOther = userRepository.findByUsername(username)
                .map(u -> !u.getId().equals(self))
                .orElse(false);
        return heldByOther || retiredUsernameRepository.existsById(UsernameRules.key(username));
    }

    static final int SEARCH_MAX_LENGTH = 20;
    static final int SEARCH_LIMIT = 20;

    /**
     * People search by username: 1 to 20 characters after trimming, else 400. Follower counts come from one
     * grouped query for the whole result (at most 20 people), not one count per person.
     */
    @Transactional(readOnly = true)
    public List<UserSearchResultDto> search(UUID viewerId, String raw) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty() || q.length() > SEARCH_MAX_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Search for 1 to " + SEARCH_MAX_LENGTH + " characters.");
        }
        String escaped = likeEscape(q.toLowerCase(java.util.Locale.ROOT));
        List<User> found = userRepository.searchByUsername("%" + escaped + "%", escaped + "%",
                blocks.viewerForQueries(viewerId), PageRequest.of(0, SEARCH_LIMIT));
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, Long> counts = new HashMap<>();
        for (Object[] row : followRepository.countFollowersByIds(found.stream().map(User::getId).toList())) {
            counts.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        return found.stream()
                .map(u -> new UserSearchResultDto(u.getId(), u.getUsername(),
                        avatarPaths.publicUrl(u.getAvatarPath()), counts.getOrDefault(u.getId(), 0L)))
                .toList();
    }

    /** Makes {@code !}, {@code %} and {@code _} literal in a LIKE pattern that uses {@code !} as its escape. */
    public static String likeEscape(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private MyProfileDto toMyProfile(User user) {
        return MyProfileDto.of(user, avatarPaths,
                recipeRepository.countByUserIdAndStatus(user.getId(), RecipeStatus.REJECTED),
                userPreferencesRepository.existsById(user.getId()));
    }
}
