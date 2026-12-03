package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.InvalidAvatarException;
import mk.ukim.finki.wp.recipeappbackend.exception.PostException;
import mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.repository.StorageUsageRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.storage.StorageGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AvatarServiceTest {

    private final UUID me = UUID.randomUUID();
    private final String oldPath = me + "/" + UUID.randomUUID() + ".webp";
    private final String newPath = me + "/" + UUID.randomUUID() + ".webp";

    private UserRepository users;
    private UserService userService;
    private UsernameGuard usernameGuard;
    private StorageGuard storageGuard;
    private StorageUsageRepository storage;
    private ApplicationEventPublisher events;
    private AvatarService service;
    private User user;
    private MyProfileDto profile;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        userService = mock(UserService.class);
        usernameGuard = mock(UsernameGuard.class);
        storageGuard = mock(StorageGuard.class);
        storage = mock(StorageUsageRepository.class);
        events = mock(ApplicationEventPublisher.class);
        service = new AvatarService(users, userService, usernameGuard, new AvatarPaths("https://x/avatars"),
                storageGuard, storage, events);
        user = User.builder().id(me).username("ana").avatarPath(oldPath).build();
        profile = new MyProfileDto(me, "Ana", "B", "ana", null, false, 0, false);
        when(users.findForUpdateById(me)).thenReturn(Optional.of(user));
        when(userService.myProfile(me)).thenReturn(profile);
        when(storage.objectExists("avatars", newPath)).thenReturn(true);
    }

    @Test
    void set_replacesPathAndPublishesDeletionOfTheOldOne() {
        MyProfileDto result = service.set(me, newPath);

        assertThat(result).isSameAs(profile);
        assertThat(user.getAvatarPath()).isEqualTo(newPath);
        verify(users).save(user);
        verify(events).publishEvent(new AvatarFileDeletedEvent(oldPath));
    }

    @Test
    void set_withNoPreviousAvatar_publishesNothing() {
        user.setAvatarPath(null);

        service.set(me, newPath);

        assertThat(user.getAvatarPath()).isEqualTo(newPath);
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void set_objectMissingInBucket_isInvalidAvatar() {
        when(storage.objectExists("avatars", newPath)).thenReturn(false);

        assertThatThrownBy(() -> service.set(me, newPath)).isExactlyInstanceOf(InvalidAvatarException.class);
        assertThat(user.getAvatarPath()).isEqualTo(oldPath);
        verify(users, never()).save(any());
    }

    @Test
    void set_foreignPath_isInvalidAvatarAndNeverLooksUpStorage() {
        String foreign = UUID.randomUUID() + "/" + UUID.randomUUID() + ".webp";

        assertThatThrownBy(() -> service.set(me, foreign)).isExactlyInstanceOf(InvalidAvatarException.class);
        verify(storage, never()).objectExists(any(), any());
    }

    @Test
    void set_storageFull_isThePhotoPausedError() {
        when(storageGuard.isFull()).thenReturn(true);

        assertThatThrownBy(() -> service.set(me, newPath))
                .isExactlyInstanceOf(PostException.class)
                .hasMessage("Photo uploads are paused while we free up space.")
                .satisfies(e -> {
                    PostException pe = (PostException) e;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.INSUFFICIENT_STORAGE);
                    assertThat(pe.getCode()).isEqualTo(PostException.STORAGE_FULL);
                });
        verify(users, never()).save(any());
    }

    @Test
    void set_requiresUsername() {
        doThrow(new UsernameRequiredException()).when(usernameGuard).require(me);

        assertThatThrownBy(() -> service.set(me, newPath)).isExactlyInstanceOf(UsernameRequiredException.class);
        verify(users, never()).save(any());
    }

    @Test
    void remove_clearsPathAndPublishesDeletion() {
        MyProfileDto result = service.remove(me);

        assertThat(result).isSameAs(profile);
        assertThat(user.getAvatarPath()).isNull();
        verify(events).publishEvent(new AvatarFileDeletedEvent(oldPath));
    }

    @Test
    void remove_worksForUserWithoutUsername() {
        user.setUsername(null);
        doThrow(new UsernameRequiredException()).when(usernameGuard).require(me);

        service.remove(me);

        assertThat(user.getAvatarPath()).isNull();
        verify(events).publishEvent(new AvatarFileDeletedEvent(oldPath));
    }

    @Test
    void adminRemove_skipsTheUsernameGuard() {
        doThrow(new UsernameRequiredException()).when(usernameGuard).require(me);

        service.adminRemove(me);

        assertThat(user.getAvatarPath()).isNull();
        verify(events).publishEvent(new AvatarFileDeletedEvent(oldPath));
    }
}
