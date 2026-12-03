package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.model.createDTO.UserCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserPreferencesRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.exception.InvalidUsernameException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UsernameAvailabilityDto;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameRules;
import mk.ukim.finki.wp.recipeappbackend.repository.RetiredUsernameRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    public UserService(UserRepository userRepository, RecipeRepository recipeRepository,
                       UserPreferencesRepository userPreferencesRepository,
                       RetiredUsernameRepository retiredUsernameRepository) {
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
    @Transactional
    public MyProfileDto getOrCreate(UUID id, String email, UserCreateDto dto) {
        User user = userRepository.findById(id).orElse(null);
        if (user == null) {
            String username = UsernameRules.normalize(dto.username());
            ensureUsable(username, id);
            try {
                user = userRepository.saveAndFlush(new UserCreateDto(dto.firstName(), dto.lastName(), username)
                        .toEntity(id, email));
            } catch (DataIntegrityViolationException e) {
                throw new InvalidUsernameException("taken"); // lost the race on the unique index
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
    public UserDisplayDto getById(UUID id) {
        return userRepository.findById(id)
                .map(UserDisplayDto::fromEntity)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
    }

    /**
     * Update own names and, when one is sent, the username. No ownership check needed: the id IS the
     * authenticated user's id from the JWT. A null username leaves the current one alone, so a person
     * who has none yet can still edit their names.
     */
    @Transactional
    public MyProfileDto updateProfile(UUID id, UserCreateDto dto) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
        String username = UsernameRules.normalize(dto.username());
        if (username != null) {
            ensureUsable(username, id);
            user.setUsername(username);
        }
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
        return heldByOther || retiredUsernameRepository.existsById(username);
    }

    private MyProfileDto toMyProfile(User user) {
        return MyProfileDto.of(user,
                recipeRepository.countByUserIdAndStatus(user.getId(), RecipeStatus.REJECTED),
                userPreferencesRepository.existsById(user.getId()));
    }
}
