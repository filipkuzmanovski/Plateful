package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CommentParentsTest {

    private final UUID viewer = UUID.randomUUID();
    private final UUID commenter = UUID.randomUUID();

    private Blocks blocks;
    private CommentParents parents;
    private RecipeComment comment;

    @BeforeEach
    void setUp() {
        blocks = mock(Blocks.class);
        parents = new CommentParents(mock(RecipeCommentRepository.class), mock(RecipeRepository.class),
                mock(PostRepository.class), mock(RecipeVisibility.class), mock(PostVisibility.class), blocks);
        comment = RecipeComment.builder().id(UUID.randomUUID()).recipe(Recipe.builder().id(UUID.randomUUID()).build())
                .user(User.builder().id(commenter).build()).body("x").build();
    }

    @Test
    void commentByAnAuthorInABlockIsNotFoundForInteraction() {
        when(blocks.between(viewer, commenter)).thenReturn(true);

        assertThatThrownBy(() -> parents.requireInteractable(comment, viewer))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void commentWithoutABlockPassesTheAuthorCheck() {
        assertThatCode(() -> parents.requireInteractable(comment, viewer)).doesNotThrowAnyException();
    }
}
