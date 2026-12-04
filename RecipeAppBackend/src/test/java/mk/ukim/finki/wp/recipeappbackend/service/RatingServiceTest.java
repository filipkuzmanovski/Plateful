package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRatingRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Spec 4.5: the rating list leaves out ratings by people in a block with the viewer; admins and anonymous see all. */
class RatingServiceTest {

    private final UUID viewerId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private final Pageable page = PageRequest.of(0, 10);

    private RecipeRatingRepository ratingRepository;
    private RatingService service;
    private Recipe recipe;

    @BeforeEach
    void setUp() {
        ratingRepository = mock(RecipeRatingRepository.class);
        RecipeRepository recipeRepository = mock(RecipeRepository.class);
        RecipeVisibility visibility = mock(RecipeVisibility.class);
        when(visibility.isAdmin(adminId)).thenReturn(true);
        service = new RatingService(ratingRepository, recipeRepository, visibility, new AvatarPaths("https://x/avatars"),
                mock(UsernameGuard.class), new Blocks(mock(BlockRepository.class), visibility));

        recipe = Recipe.builder().id(UUID.randomUUID()).title("Soup").status(RecipeStatus.APPROVED).everApproved(true)
                .user(User.builder().id(UUID.randomUUID()).build()).build();
        when(recipeRepository.findById(recipe.getId())).thenReturn(Optional.of(recipe));
        when(ratingRepository.findShownByRecipeId(any(), any(), any())).thenReturn(Page.empty());
    }

    @Test
    void ratingList_filtersBlocksForTheViewer() {
        service.getForRecipe(viewerId, recipe.getId(), page);

        verify(ratingRepository).findShownByRecipeId(recipe.getId(), viewerId, page);
    }

    @Test
    void ratingList_hasNoBlockFilterForAdminsOrAnonymous() {
        service.getForRecipe(adminId, recipe.getId(), page);
        service.getForRecipe(null, recipe.getId(), page);

        verify(ratingRepository, times(2)).findShownByRecipeId(recipe.getId(), null, page);
    }
}
