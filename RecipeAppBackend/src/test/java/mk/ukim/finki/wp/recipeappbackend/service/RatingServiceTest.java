package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeRating;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.RecipeRatingCreateDto;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationEvent;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRatingRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Spec 4.5: the rating list leaves out ratings by people in a block with the viewer; admins and anonymous see all. */
class RatingServiceTest {

    private final UUID viewerId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private final Pageable page = PageRequest.of(0, 10);

    private RecipeRatingRepository ratingRepository;
    private RatingService service;
    private ApplicationEventPublisher events;
    private Recipe recipe;

    @BeforeEach
    void setUp() {
        ratingRepository = mock(RecipeRatingRepository.class);
        RecipeRepository recipeRepository = mock(RecipeRepository.class);
        RecipeVisibility visibility = mock(RecipeVisibility.class);
        when(visibility.isAdmin(adminId)).thenReturn(true);
        events = mock(ApplicationEventPublisher.class);
        service = new RatingService(ratingRepository, recipeRepository, visibility, new AvatarPaths("https://x/avatars"),
                mock(UsernameGuard.class), new Blocks(mock(BlockRepository.class), visibility), events);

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

    @Test
    void firstRating_publishesARatingEventForTheOwner() {
        when(ratingRepository.findByRecipeIdAndUserId(recipe.getId(), viewerId)).thenReturn(Optional.empty());

        service.rate(viewerId, recipe.getId(), new RecipeRatingCreateDto(5));

        verify(ratingRepository).upsertRating(recipe.getId(), viewerId, 5);
        verify(events).publishEvent(new NotificationEvent(recipe.getUser().getId(), NotificationType.RECIPE_RATING,
                viewerId, null, recipe.getId(), null));
    }

    @Test
    void changingARating_publishesNothing() {
        when(ratingRepository.findByRecipeIdAndUserId(recipe.getId(), viewerId))
                .thenReturn(Optional.of(new RecipeRating()));

        service.rate(viewerId, recipe.getId(), new RecipeRatingCreateDto(2));

        verify(ratingRepository).upsertRating(recipe.getId(), viewerId, 2);
        verifyNoInteractions(events);
    }

    @Test
    void ratingYourOwnRecipe_publishesNothing() {
        service.rate(recipe.getUser().getId(), recipe.getId(), new RecipeRatingCreateDto(5));

        verifyNoInteractions(events);
    }

    @Test
    void ratingARecipeWithoutAnOwner_publishesNothing() {
        recipe.setUser(null);

        service.rate(viewerId, recipe.getId(), new RecipeRatingCreateDto(5));

        verifyNoInteractions(events);
    }
}
