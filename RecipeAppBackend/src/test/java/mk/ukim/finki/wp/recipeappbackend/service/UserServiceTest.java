package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.exception.InvalidUsernameException;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.UserCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UsernameAvailabilityDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.ProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.FollowId;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RetiredUsernameRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserPreferencesRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceTest {

    private UserRepository userRepository;
    private RetiredUsernameRepository retiredRepository;
    private Blocks blocks;
    private BlockRepository blockRepository;
    private FollowRepository followRepository;
    private UserService service;

    private final UUID me = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        retiredRepository = mock(RetiredUsernameRepository.class);
        blocks = mock(Blocks.class);
        blockRepository = mock(BlockRepository.class);
        followRepository = mock(FollowRepository.class);
        service = new UserService(userRepository, mock(RecipeRepository.class),
                mock(UserPreferencesRepository.class), retiredRepository, new AvatarPaths("https://x/avatars"), blocks, blockRepository,
                followRepository);
    }

    private User user(UUID id, String username) {
        User u = User.builder().id(id).firstName("A").lastName("B").email("a@b.c").build();
        u.setUsername(username);
        return u;
    }

    private static void assertInvalid(Runnable call, String reason) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(InvalidUsernameException.class,
                e -> assertThat(e.getReason()).isEqualTo(reason));
    }

    @Test
    void updateProfileKeepsTheCapitalsTyped() {
        User u = user(me, null);
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(u));
        when(userRepository.findByUsername("Ana.Cooks")).thenReturn(Optional.empty());

        MyProfileDto dto = service.updateProfile(me, new UserCreateDto("Ana", "K", " Ana.Cooks "));

        assertThat(dto.username()).isEqualTo("Ana.Cooks");
        assertThat(u.getUsername()).isEqualTo("Ana.Cooks");
        assertThat(u.getFirstName()).isEqualTo("Ana");
    }

    @Test
    void updateProfileLocksTheRowSoAConcurrentPhotoOrModerationChangeIsNotWrittenBack() {
        User u = user(me, "ana");
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(u));
        when(userRepository.findByUsername("ana")).thenReturn(Optional.of(u));

        service.updateProfile(me, new UserCreateDto("A", "B", "ana"));

        verify(userRepository).findForUpdateById(me);
        verify(userRepository, never()).findById(any());
    }

    @Test
    void updateProfileOfUnknownUserIsNotFound() {
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateProfile(me, new UserCreateDto("A", "B", "ana")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateProfileRefusesNameAnotherUserHasCaseInsensitively() {
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(user(me, null)));
        when(userRepository.findByUsername("Filip")).thenReturn(Optional.of(user(other, "filip")));

        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("A", "B", "Filip")), "taken");
    }

    @Test
    void updateProfileRefusesAReservedNameInAnyCase() {
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(user(me, null)));

        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("A", "B", "Admin")), "reserved");
    }

    @Test
    void updateProfileRefusesALowerCaseRetiredNameTypedWithCapitals() {
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(user(me, null)));
        when(retiredRepository.existsById("bob")).thenReturn(true);

        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("A", "B", "Bob")), "taken");
    }

    @Test
    void updateProfileAllowsChangingOnlyTheCaseOfOwnName() {
        User u = user(me, "filip");
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(u));
        when(userRepository.findByUsername("Filip")).thenReturn(Optional.of(u)); // the case-insensitive lookup finds me

        assertThat(service.updateProfile(me, new UserCreateDto("A", "B", "Filip")).username()).isEqualTo("Filip");
        assertThat(u.getUsername()).isEqualTo("Filip");
    }

    @Test
    void updateProfileMapsAUniqueIndexRaceToTaken() {
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(user(me, null)));
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException("dup"))
                .when(userRepository).flush();

        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("A", "B", "filip")), "taken");
    }

    @Test
    void checkAvailableTreatsCaseVariantsAsTheSameName() {
        when(userRepository.findByUsername("filip")).thenReturn(Optional.of(user(other, "Filip")));
        when(userRepository.findByUsername("Filip")).thenReturn(Optional.of(user(other, "filip")));

        assertThat(service.checkAvailable("filip")).isEqualTo(new UsernameAvailabilityDto(false, "taken"));
        assertThat(service.checkAvailable("Filip")).isEqualTo(new UsernameAvailabilityDto(false, "taken"));
    }

    @Test
    void updateProfileRefusesRetiredName() {
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(user(me, null)));
        when(retiredRepository.existsById("gone")).thenReturn(true);

        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("A", "B", "gone")), "taken");
    }

    @Test
    void updateProfileAllowsOwnCurrentName() {
        User u = user(me, "ana");
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(u));
        when(userRepository.findByUsername("ana")).thenReturn(Optional.of(u));

        assertThat(service.updateProfile(me, new UserCreateDto("A", "B", "ana")).username()).isEqualTo("ana");
    }

    @Test
    void updateProfileRefusesBadFormatAndReserved() {
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(user(me, null)));

        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("A", "B", "a..b")), "format");
        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("A", "B", "admin")), "reserved");
    }

    @Test
    void updateProfileRequiresUsername() {
        User u = user(me, "ana");
        when(userRepository.findForUpdateById(me)).thenReturn(Optional.of(u));

        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("New", "Name", null)), "format");
        assertInvalid(() -> service.updateProfile(me, new UserCreateDto("New", "Name", "  ")), "format");
        assertThat(u.getFirstName()).isEqualTo("A");
    }

    @Test
    void getOrCreateRequiresUsername() {
        when(userRepository.findById(me)).thenReturn(Optional.empty());

        assertInvalid(() -> service.getOrCreate(me, "a@b.c", new UserCreateDto("A", "B", null)), "format");
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void getOrCreateSavesTheUsernameWithItsCapitals() {
        when(userRepository.findById(me)).thenReturn(Optional.empty());
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(i -> i.getArgument(0));

        MyProfileDto dto = service.getOrCreate(me, "a@b.c", new UserCreateDto("A", "B", "Ana_1"));

        assertThat(dto.username()).isEqualTo("Ana_1");
    }

    @Test
    void getOrCreateMapsUniqueIndexRaceToTaken() {
        when(userRepository.findById(me)).thenReturn(Optional.empty());
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("dup"));

        assertInvalid(() -> service.getOrCreate(me, "a@b.c", new UserCreateDto("A", "B", "ana")), "taken");
    }

    @Test
    void getOrCreateReturnsProfileWhenConcurrentCreateWon() {
        when(userRepository.findById(me)).thenReturn(Optional.empty(), Optional.of(user(me, "ana")));
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("dup"));

        assertThat(service.getOrCreate(me, "a@b.c", new UserCreateDto("A", "B", "ana")).username()).isEqualTo("ana");
    }

    @Test
    void getOrCreateReturnsExistingProfileWithoutChecks() {
        when(userRepository.findById(me)).thenReturn(Optional.of(user(me, "ana")));

        assertThat(service.getOrCreate(me, "a@b.c", new UserCreateDto("A", "B", null)).username()).isEqualTo("ana");
    }

    @Test
    void checkAvailableReasons() {
        when(userRepository.findByUsername("Taken1")).thenReturn(Optional.of(user(other, "taken1")));
        when(retiredRepository.existsById("old1")).thenReturn(true);

        assertThat(service.checkAvailable("ab")).isEqualTo(new UsernameAvailabilityDto(false, "format"));
        assertThat(service.checkAvailable(null)).isEqualTo(new UsernameAvailabilityDto(false, "format"));
        assertThat(service.checkAvailable("Admin")).isEqualTo(new UsernameAvailabilityDto(false, "reserved"));
        assertThat(service.checkAvailable("Taken1")).isEqualTo(new UsernameAvailabilityDto(false, "taken"));
        assertThat(service.checkAvailable("old1")).isEqualTo(new UsernameAvailabilityDto(false, "taken"));
        assertThat(service.checkAvailable("fresh.one")).isEqualTo(new UsernameAvailabilityDto(true, null));
    }

    @Test
    void getByIdWithoutBlockReturnsFullProfile() {
        when(userRepository.findById(other)).thenReturn(Optional.of(user(other, "bob")));

        ProfileDto dto = service.getById(me, other);

        assertThat(dto.username()).isEqualTo("bob");
        assertThat(dto.blockedByMe()).isFalse();
    }

    @Test
    void getByIdWhenViewerBlockedThemReturnsStub() {
        User bob = user(other, "bob");
        bob.setAvatarPath("a/b.png");
        when(userRepository.findById(other)).thenReturn(Optional.of(bob));
        when(blocks.between(me, other)).thenReturn(true);
        when(blockRepository.existsById(new BlockId(me, other))).thenReturn(true);

        assertThat(service.getById(me, other)).isEqualTo(new ProfileDto(other, "bob", null, 0, 0, false, true));
    }

    @Test
    void getByIdWhenTheyBlockedViewerIsNotFound() {
        when(userRepository.findById(other)).thenReturn(Optional.of(user(other, "bob")));
        when(blocks.between(me, other)).thenReturn(true);
        when(blockRepository.existsById(new BlockId(me, other))).thenReturn(false);

        assertThatThrownBy(() -> service.getById(me, other)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getByIdAnonymousIsNotBlocked() {
        when(userRepository.findById(other)).thenReturn(Optional.of(user(other, "bob")));

        assertThat(service.getById(null, other).username()).isEqualTo("bob");
    }

    @Test
    void getByIdCarriesTheCountsAndFollowedByMe() {
        when(userRepository.findById(other)).thenReturn(Optional.of(user(other, "bob")));
        when(followRepository.countByIdFolloweeId(other)).thenReturn(7L);
        when(followRepository.countByIdFollowerId(other)).thenReturn(3L);
        when(followRepository.existsById(new FollowId(me, other))).thenReturn(true);

        ProfileDto dto = service.getById(me, other);

        assertThat(dto.followerCount()).isEqualTo(7);
        assertThat(dto.followingCount()).isEqualTo(3);
        assertThat(dto.followedByMe()).isTrue();
        assertThat(dto.blockedByMe()).isFalse();
    }

    @Test
    void getByIdForAnAdminWhoBlockedThemStillSaysBlockedByMe() {
        // Blocks.between exempts admins, so the profile is whole, but the flag must read the block row itself
        // or an admin could never unblock from the profile.
        when(userRepository.findById(other)).thenReturn(Optional.of(user(other, "bob")));
        when(blocks.between(me, other)).thenReturn(false);
        when(blockRepository.existsById(new BlockId(me, other))).thenReturn(true);

        ProfileDto dto = service.getById(me, other);

        assertThat(dto.username()).isEqualTo("bob");
        assertThat(dto.blockedByMe()).isTrue();
    }

    @Test
    void getByIdSignedOutHasFalseFlagsAndNoViewerLookups() {
        when(userRepository.findById(other)).thenReturn(Optional.of(user(other, "bob")));
        when(followRepository.countByIdFolloweeId(other)).thenReturn(2L);

        ProfileDto dto = service.getById(null, other);

        assertThat(dto.followerCount()).isEqualTo(2);
        assertThat(dto.followedByMe()).isFalse();
        assertThat(dto.blockedByMe()).isFalse();
        verify(followRepository, never()).existsById(any());
        verify(blockRepository, never()).existsById(any());
    }

    @Test
    void searchTrimsTheQueryEscapesWildcardsAndAsksForAtMostTwentyPeople() {
        when(blocks.viewerForQueries(me)).thenReturn(me);
        when(userRepository.searchByUsername(any(), any(), any(), any())).thenReturn(java.util.List.of());

        assertThat(service.search(me, "  A_b%c!  ")).isEmpty();

        verify(userRepository).searchByUsername(eq("%a!_b!%c!!%"), eq("a!_b!%c!!%"), eq(me),
                eq(org.springframework.data.domain.PageRequest.of(0, 20)));
    }

    @Test
    void searchReturnsUsernameAvatarAndFollowerCountsFromOneGroupedQuery() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        User ua = user(a, "Ann");
        ua.setAvatarPath(a + "/x.webp");
        when(blocks.viewerForQueries(null)).thenReturn(null);
        when(userRepository.searchByUsername(any(), any(), any(), any())).thenReturn(java.util.List.of(ua, user(b, "Anna")));
        when(followRepository.countFollowersByIds(any())).thenReturn(java.util.List.<Object[]>of(new Object[]{a, 2L}));

        var result = service.search(null, "an");

        assertThat(result).extracting("username", "followerCount").containsExactly(
                org.assertj.core.groups.Tuple.tuple("Ann", 2L), org.assertj.core.groups.Tuple.tuple("Anna", 0L));
        assertThat(result.get(0).avatarUrl()).isEqualTo("https://x/avatars/" + a + "/x.webp");
        assertThat(result.get(1).avatarUrl()).isNull();
    }

    @Test
    void searchRejectsEmptyAndOverlongQueries() {
        for (String q : new String[]{null, "", "   ", "a".repeat(21)}) {
            assertThatThrownBy(() -> service.search(me, q))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                    .hasMessageContaining("400");
        }
        assertThat(service.search(me, "a".repeat(20))).isEmpty();
    }

    @Test
    void searchForAnAdminPassesNoBlockViewer_soBlockedPeopleShow() {
        UUID admin = UUID.randomUUID();
        when(blocks.viewerForQueries(admin)).thenReturn(null);
        when(userRepository.searchByUsername(any(), any(), any(), any())).thenReturn(java.util.List.of());

        service.search(admin, "bob");

        verify(userRepository).searchByUsername(eq("%bob%"), eq("bob%"), eq((UUID) null), any());
    }
}
