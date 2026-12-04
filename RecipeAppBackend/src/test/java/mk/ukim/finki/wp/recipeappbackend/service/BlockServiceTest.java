package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.FollowException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Block;
import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BlockServiceTest {

    private static final UUID LOW = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID HIGH = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");

    private BlockRepository blockRepository;
    private FollowRepository followRepository;
    private UserRepository userRepository;
    private BlockService service;

    @BeforeEach
    void setUp() {
        blockRepository = mock(BlockRepository.class);
        followRepository = mock(FollowRepository.class);
        userRepository = mock(UserRepository.class);
        service = new BlockService(blockRepository, followRepository, userRepository, new AvatarPaths("https://x/avatars"));
        when(userRepository.findForUpdateById(any())).thenAnswer(i -> Optional.of(user(i.getArgument(0), "u")));
    }

    private static User user(UUID id, String username) {
        User u = User.builder().id(id).firstName("A").lastName("B").email("a@b.c").build();
        u.setUsername(username);
        return u;
    }

    @Test
    void blockingYourselfIsRefused() {
        assertThatThrownBy(() -> service.block(LOW, LOW)).isInstanceOfSatisfying(FollowException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(400);
            assertThat(e.getCode()).isEqualTo("invalid_block");
        });
        verifyNoInteractions(blockRepository, followRepository);
    }

    @Test
    void blockingAnUnknownUserIsNotFound() {
        when(userRepository.findForUpdateById(HIGH)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.block(LOW, HIGH)).isInstanceOf(ResourceNotFoundException.class);
        verify(blockRepository, never()).save(any());
    }

    @Test
    void bothUserRowsAreLockedSmallerIdFirstWhoeverIsMe() {
        service.block(LOW, HIGH);
        assertThat(lockedIds()).containsExactly(LOW, HIGH);

        clearInvocations(userRepository);
        service.block(HIGH, LOW);
        assertThat(lockedIds()).containsExactly(LOW, HIGH);
    }

    private List<UUID> lockedIds() {
        ArgumentCaptor<UUID> ids = ArgumentCaptor.forClass(UUID.class);
        verify(userRepository, times(2)).findForUpdateById(ids.capture());
        return ids.getAllValues();
    }

    @Test
    void blockSavesTheBlockThenDeletesFollowsBothWays() {
        service.block(LOW, HIGH);

        ArgumentCaptor<Block> saved = ArgumentCaptor.forClass(Block.class);
        InOrder order = inOrder(blockRepository, followRepository);
        order.verify(blockRepository).save(saved.capture());
        order.verify(followRepository).deleteBetween(LOW, HIGH);
        assertThat(saved.getValue().getId()).isEqualTo(new BlockId(LOW, HIGH));
    }

    @Test
    void blockingAgainIsIdempotentButStillClearsFollows() {
        when(blockRepository.existsById(new BlockId(LOW, HIGH))).thenReturn(true);

        service.block(LOW, HIGH);

        verify(blockRepository, never()).save(any());
        verify(followRepository).deleteBetween(LOW, HIGH);
    }

    @Test
    void unblockRemovesAnExistingBlockAndRestoresNoFollows() {
        when(blockRepository.existsById(new BlockId(LOW, HIGH))).thenReturn(true);

        service.unblock(LOW, HIGH);

        verify(blockRepository).deleteById(new BlockId(LOW, HIGH));
        verifyNoInteractions(followRepository);
    }

    @Test
    void unblockWithoutABlockIsANoOp() {
        service.unblock(LOW, HIGH);

        verify(blockRepository, never()).deleteById(any());
    }

    @Test
    void unblockingYourselfIsRefused() {
        assertThatThrownBy(() -> service.unblock(LOW, LOW)).isInstanceOfSatisfying(FollowException.class,
                e -> assertThat(e.getCode()).isEqualTo("invalid_block"));
    }

    @Test
    void blockedListIsMappedToDisplayDtos() {
        Pageable page = PageRequest.of(0, 20);
        when(blockRepository.findBlockedBy(LOW, page)).thenReturn(new PageImpl<>(List.of(user(HIGH, "bob")), page, 1));

        Page<UserDisplayDto> result = service.blocked(LOW, page);

        assertThat(result.getContent()).containsExactly(new UserDisplayDto(HIGH, "bob", null));
    }
}
