package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.FollowException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Follow;
import mk.ukim.finki.wp.recipeappbackend.model.entities.FollowId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationEvent;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FollowServiceTest {

    // low sorts before high, so the lock order is checkable whichever of them is "me"
    private static final UUID LOW = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID HIGH = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");

    private FollowRepository followRepository;
    private BlockRepository blockRepository;
    private UserRepository userRepository;
    private UsernameGuard usernameGuard;
    private ApplicationEventPublisher events;
    private FollowService service;

    @BeforeEach
    void setUp() {
        followRepository = mock(FollowRepository.class);
        blockRepository = mock(BlockRepository.class);
        userRepository = mock(UserRepository.class);
        usernameGuard = mock(UsernameGuard.class);
        events = mock(ApplicationEventPublisher.class);
        service = new FollowService(followRepository, blockRepository, userRepository, usernameGuard,
                new AvatarPaths("https://x/avatars"), events);
        when(userRepository.findForUpdateById(any())).thenAnswer(i -> Optional.of(user(i.getArgument(0), "u")));
    }

    private static User user(UUID id, String username) {
        User u = User.builder().id(id).firstName("A").lastName("B").email("a@b.c").build();
        u.setUsername(username);
        return u;
    }

    private static void assertRefused(Runnable call, int status, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(FollowException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(status);
            assertThat(e.getCode()).isEqualTo(code);
        });
    }

    @Test
    void followingYourselfIsRefused() {
        assertRefused(() -> service.follow(LOW, LOW), 400, "invalid_follow");
        verifyNoInteractions(followRepository);
    }

    @Test
    void followNeedsAUsername() {
        doThrow(new UsernameRequiredException()).when(usernameGuard).require(LOW);

        assertThatThrownBy(() -> service.follow(LOW, HIGH)).isInstanceOf(UsernameRequiredException.class);
        verify(followRepository, never()).save(any());
    }

    @Test
    void followingAnUnknownUserIsNotFound() {
        when(userRepository.findForUpdateById(HIGH)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.follow(LOW, HIGH)).isInstanceOf(ResourceNotFoundException.class);
        verify(followRepository, never()).save(any());
    }

    @Test
    void bothUserRowsAreLockedSmallerIdFirstWhoeverIsMe() {
        service.follow(LOW, HIGH);
        assertThat(lockedIds()).containsExactly(LOW, HIGH);

        clearInvocations(userRepository);
        service.follow(HIGH, LOW);
        assertThat(lockedIds()).containsExactly(LOW, HIGH);
    }

    private List<UUID> lockedIds() {
        ArgumentCaptor<UUID> ids = ArgumentCaptor.forClass(UUID.class);
        verify(userRepository, times(2)).findForUpdateById(ids.capture());
        return ids.getAllValues();
    }

    @Test
    void followAcrossABlockIsNotFoundInEitherDirection() {
        when(blockRepository.existsBetween(LOW, HIGH)).thenReturn(true);

        assertThatThrownBy(() -> service.follow(LOW, HIGH)).isInstanceOf(ResourceNotFoundException.class);
        verify(followRepository, never()).save(any());
    }

    @Test
    void followSavesTheEdge() {
        service.follow(LOW, HIGH);

        ArgumentCaptor<Follow> saved = ArgumentCaptor.forClass(Follow.class);
        verify(followRepository).save(saved.capture());
        assertThat(saved.getValue().getId()).isEqualTo(new FollowId(LOW, HIGH));
    }

    @Test
    void followingAgainIsIdempotentAndSkipsTheLimit() {
        when(followRepository.existsById(new FollowId(LOW, HIGH))).thenReturn(true);

        service.follow(LOW, HIGH);

        verify(followRepository, never()).save(any());
        verify(followRepository, never()).countByIdFollowerIdAndCreatedAtAfter(any(), any());
    }

    @Test
    void the201stFollowInADayIsRefused() {
        when(followRepository.countByIdFollowerIdAndCreatedAtAfter(eq(LOW), any(OffsetDateTime.class))).thenReturn(200L);

        assertThatThrownBy(() -> service.follow(LOW, HIGH)).isInstanceOfSatisfying(FollowException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(429);
            assertThat(e.getCode()).isEqualTo("follow_limit");
            assertThat(e.getMessage()).isEqualTo("You've followed a lot of people today. Try again tomorrow.");
        });
        verify(followRepository, never()).save(any());
    }

    @Test
    void the200thFollowInADayIsAllowed() {
        when(followRepository.countByIdFollowerIdAndCreatedAtAfter(eq(LOW), any(OffsetDateTime.class))).thenReturn(199L);

        service.follow(LOW, HIGH);

        verify(followRepository).save(any(Follow.class));
    }

    @Test
    void theLimitLooksBackOneRollingDay() {
        OffsetDateTime before = OffsetDateTime.now().minusDays(1);
        service.follow(LOW, HIGH);
        OffsetDateTime after = OffsetDateTime.now().minusDays(1);

        ArgumentCaptor<OffsetDateTime> since = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(followRepository).countByIdFollowerIdAndCreatedAtAfter(eq(LOW), since.capture());
        assertThat(since.getValue()).isBetween(before, after);
    }

    @Test
    void unfollowRemovesAnExistingEdge() {
        when(followRepository.existsById(new FollowId(LOW, HIGH))).thenReturn(true);

        service.unfollow(LOW, HIGH);

        verify(followRepository).deleteById(new FollowId(LOW, HIGH));
    }

    @Test
    void unfollowWithoutAnEdgeIsANoOp() {
        service.unfollow(LOW, HIGH);

        verify(followRepository, never()).deleteById(any());
    }

    @Test
    void unfollowingYourselfIsRefused() {
        assertRefused(() -> service.unfollow(LOW, LOW), 400, "invalid_follow");
    }

    @Test
    void followersAreMappedToDisplayDtos() {
        Pageable page = PageRequest.of(0, 20);
        when(followRepository.findFollowers(LOW, page)).thenReturn(new PageImpl<>(List.of(user(HIGH, "bob")), page, 1));

        Page<UserDisplayDto> result = service.followers(LOW, page);

        assertThat(result.getContent()).containsExactly(new UserDisplayDto(HIGH, "bob", null));
    }

    @Test
    void followingIsMappedToDisplayDtos() {
        Pageable page = PageRequest.of(1, 20);
        when(followRepository.findFollowing(LOW, page)).thenReturn(new PageImpl<>(List.of(user(HIGH, "bob")), page, 21));

        Page<UserDisplayDto> result = service.following(LOW, page);

        assertThat(result.getContent()).containsExactly(new UserDisplayDto(HIGH, "bob", null));
        assertThat(result.getTotalElements()).isEqualTo(21);
    }

    @Test
    void aNewFollowPublishesAFollowEventForTheFollowedPerson() {
        service.follow(LOW, HIGH);

        verify(events).publishEvent(new NotificationEvent(HIGH, NotificationType.FOLLOW, LOW, null, null, null));
    }

    @Test
    void followingAgainPublishesNothing() {
        when(followRepository.existsById(new FollowId(LOW, HIGH))).thenReturn(true);

        service.follow(LOW, HIGH);

        verifyNoInteractions(events);
    }

    @Test
    void aRefusedFollowPublishesNothing() {
        when(blockRepository.existsBetween(LOW, HIGH)).thenReturn(true);

        assertThatThrownBy(() -> service.follow(LOW, HIGH)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.follow(LOW, LOW)).isInstanceOf(FollowException.class);

        verifyNoInteractions(events);
    }
}
