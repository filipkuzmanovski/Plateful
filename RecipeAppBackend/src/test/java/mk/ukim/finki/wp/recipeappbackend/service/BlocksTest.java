package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BlocksTest {

    private final UUID viewer = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID admin = UUID.randomUUID();

    private BlockRepository repository;
    private RecipeVisibility visibility;
    private Blocks blocks;

    @BeforeEach
    void setUp() {
        repository = mock(BlockRepository.class);
        visibility = mock(RecipeVisibility.class);
        when(visibility.isAdmin(admin)).thenReturn(true);
        blocks = new Blocks(repository, visibility);
    }

    @Test
    void blockInEitherDirectionCounts() {
        when(repository.existsBetween(viewer, other)).thenReturn(true);

        assertThat(blocks.between(viewer, other)).isTrue();
    }

    @Test
    void noRowMeansNoBlock() {
        assertThat(blocks.between(viewer, other)).isFalse();
    }

    @Test
    void adminIsExemptEvenWithARow() {
        when(repository.existsBetween(admin, other)).thenReturn(true);

        assertThat(blocks.between(admin, other)).isFalse();
    }

    @Test
    void anonymousNullAndSelfAreNeverBlocked() {
        assertThat(blocks.between(null, other)).isFalse();
        assertThat(blocks.between(viewer, null)).isFalse();
        assertThat(blocks.between(viewer, viewer)).isFalse();
        verifyNoInteractions(repository);
    }

    @Test
    void viewerForQueriesIsNullForAdminAndAnonymous() {
        assertThat(blocks.viewerForQueries(admin)).isNull();
        assertThat(blocks.viewerForQueries(null)).isNull();
        assertThat(blocks.viewerForQueries(viewer)).isEqualTo(viewer);
    }

    @Test
    void blockedByIsOneDirectionOnly() {
        when(repository.existsById(new BlockId(other, viewer))).thenReturn(true);

        assertThat(blocks.blockedBy(viewer, other)).isTrue();
        assertThat(blocks.blockedBy(other, viewer)).isFalse();
    }

    @Test
    void blockedByExemptsAdminsAnonymousAndSelf() {
        when(repository.existsById(new BlockId(other, admin))).thenReturn(true);

        assertThat(blocks.blockedBy(admin, other)).isFalse();
        assertThat(blocks.blockedBy(null, other)).isFalse();
        assertThat(blocks.blockedBy(viewer, viewer)).isFalse();
    }
}
