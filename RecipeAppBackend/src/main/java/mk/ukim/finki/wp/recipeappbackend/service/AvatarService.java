package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.InvalidAvatarException;
import mk.ukim.finki.wp.recipeappbackend.exception.PostException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.StorageUsageRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.storage.StorageGuard;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Sets, replaces and clears a profile photo. The image itself is uploaded straight to the avatars bucket by
 * the client; this only records its path after checking it is the caller's own, existing file. The file a
 * change leaves behind is deleted after commit through AvatarFileDeletedEvent.
 */
@Service
public class AvatarService {

    static final String BUCKET = "avatars";

    private final UserRepository userRepository;
    private final UserService userService;
    private final AvatarPaths avatarPaths;
    private final StorageGuard storageGuard;
    private final StorageUsageRepository storage;
    private final ApplicationEventPublisher events;

    public AvatarService(UserRepository userRepository, UserService userService,
                         AvatarPaths avatarPaths, StorageGuard storageGuard, StorageUsageRepository storage,
                         ApplicationEventPublisher events) {
        this.userRepository = userRepository;
        this.userService = userService;
        this.avatarPaths = avatarPaths;
        this.storageGuard = storageGuard;
        this.storage = storage;
        this.events = events;
    }

    @Transactional
    public MyProfileDto set(UUID userId, String path) {
        // Lock first and check the username on this very entity: an unlocked read before the lock would leave a
        // stale copy in the persistence context, and the save below would write it back over a concurrent rename.
        User user = find(userId);
        if (user.getUsername() == null) {
            throw new UsernameRequiredException();
        }
        if (storageGuard.isFull()) {
            throw PostException.photoStorageFull();
        }
        avatarPaths.validate(userId, path);
        if (!storage.objectExists(BUCKET, path)) {
            throw new InvalidAvatarException("Pick a photo you uploaded.");
        }
        String previous = user.getAvatarPath();
        user.setAvatarPath(path);
        userRepository.save(user);
        if (previous != null && !Objects.equals(previous, path)) {
            events.publishEvent(new AvatarFileDeletedEvent(previous));
        }
        return userService.myProfile(userId);
    }

    @Transactional
    public MyProfileDto remove(UUID userId) {
        clear(userId);
        return userService.myProfile(userId);
    }

    /** Moderation: no username needed (the person may not have one). */
    @Transactional
    public void adminRemove(UUID userId) {
        clear(userId);
    }

    private void clear(UUID userId) {
        User user = find(userId);
        String previous = user.getAvatarPath();
        if (previous == null) {
            return;
        }
        user.setAvatarPath(null);
        userRepository.save(user);
        events.publishEvent(new AvatarFileDeletedEvent(previous));
    }

    /** Row-locked: a concurrent username change or reset must not be overwritten by this write. */
    private User find(UUID userId) {
        return userRepository.findForUpdateById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
    }
}
