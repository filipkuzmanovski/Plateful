package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PostVisibilityTest {

    private final UUID authorId = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();
    private final UUID admin = UUID.randomUUID();

    private BlockRepository blockRepository;
    private PostVisibility visibility;

    @BeforeEach
    void setUp() {
        blockRepository = mock(BlockRepository.class);
        RecipeVisibility recipeVisibility = mock(RecipeVisibility.class);
        when(recipeVisibility.isAdmin(admin)).thenReturn(true);
        visibility = new PostVisibility(recipeVisibility, new Blocks(blockRepository, recipeVisibility));
    }

    private Post post(boolean live) {
        return Post.builder().id(UUID.randomUUID()).user(User.builder().id(authorId).build())
                .hiddenAt(live ? null : OffsetDateTime.now()).build();
    }

    @Test
    void livePostIsVisibleToAnyoneWithoutABlock() {
        assertThat(visibility.canSee(post(true), viewer)).isTrue();
        assertThat(visibility.canSee(post(true), null)).isTrue();
    }

    @Test
    void livePostIsHiddenWhenTheAuthorBlockedTheViewer() {
        when(blockRepository.existsBetween(viewer, authorId)).thenReturn(true);
        Post post = post(true);

        assertThat(visibility.canSee(post, viewer)).isFalse();
        assertThatThrownBy(() -> visibility.requireVisible(post, viewer)).isInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> visibility.requireLiveForInteraction(post, viewer))
                .isInstanceOf(PostUnavailableException.class);
    }

    @Test
    void livePostIsHiddenWhenTheViewerBlockedTheAuthor() {
        when(blockRepository.existsBetween(viewer, authorId)).thenReturn(true); // either direction
        assertThat(visibility.canSee(post(true), viewer)).isFalse();
    }

    @Test
    void adminSeesAndInteractsDespiteABlock() {
        when(blockRepository.existsBetween(admin, authorId)).thenReturn(true);
        Post post = post(true);

        assertThat(visibility.canSee(post, admin)).isTrue();
        visibility.requireLiveForInteraction(post, admin);
    }

    @Test
    void hiddenPostRulesAreUnchanged() {
        assertThat(visibility.canSee(post(false), viewer)).isFalse();
        assertThat(visibility.canSee(post(false), authorId)).isTrue();
        assertThat(visibility.canSee(post(false), admin)).isTrue();
        assertThatThrownBy(() -> visibility.requireLiveForInteraction(post(false), authorId))
                .isInstanceOf(PostUnavailableException.class);
    }
}
