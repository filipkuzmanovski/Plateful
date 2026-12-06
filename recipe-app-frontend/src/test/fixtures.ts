import type { Post } from '@/api/posts';
import type { CommentDisplay, MyProfile, Page, RecipeDisplay } from '@/lib/types';

export const profileFixture: MyProfile = {
  id: 'u-1', firstName: 'Jane', lastName: 'Doe', username: 'jane_doe', avatarUrl: null, isAdmin: false, rejectedCount: 0, hasPreferences: true,
};

export function recipeFixture(overrides: Partial<RecipeDisplay> = {}): RecipeDisplay {
  return {
    id: 'r-1', source: 'spoonacular', user: null, title: 'Bruschetta Pork & Pasta',
    image: null, servings: 5, readyInMinutes: 35, cookingMinutes: 25, preparationMinutes: 10,
    sourceName: 'Pink When', sourceUrl: 'https://example.com/r', instructions: 'Cook the pasta. Serve.',
    instructionsSteps: [
      { number: 1, step: 'Boil the pasta.', ingredients: ['pasta'], equipment: ['pot'] },
      { number: 2, step: 'Sear the pork.', ingredients: ['pork chops'], equipment: [] },
    ],
    dairyFree: true, glutenFree: true, vegan: false, vegetarian: false, cuisines: ['italian'],
    calories: 543.36, proteinGrams: 21.1, fatGrams: 16.2, carbsGrams: 74.79, nutrition: null,
    ingredients: [
      { ingredientName: 'penne', originalText: '8 oz penne pasta' },
      { ingredientName: 'pork chops', originalText: '2 boneless pork chops' },
    ],
    averageRating: 4.6, ratingCount: 28, commentCount: 2, likeCount: 0, createdAt: '2026-07-14T00:00:00Z',
    photos: [], video: null, review: null,
    ...overrides,
  };
}

export function commentFixture(overrides: Partial<CommentDisplay> = {}): CommentDisplay {
  return {
    id: 'c-1', user: profileFixture, body: 'Delicious!', likeCount: 3, dislikeCount: 0,
    createdAt: '2026-07-14T00:00:00Z', hidden: false, authorInBlock: false, ...overrides,
  };
}

export function pageOf<T>(content: T[], pageOverrides = {}): Page<T> {
  return {
    content,
    page: { size: 12, number: 0, totalElements: content.length, totalPages: 1, ...pageOverrides },
  };
}

export function postFixture(overrides: Partial<Post> = {}): Post {
  return {
    id: 'p-1', caption: 'Fresh pasta', videoUrl: 'http://localhost:54321/storage/v1/object/public/recipe-videos/u-1/p.mp4',
    posterUrl: 'http://localhost:54321/storage/v1/object/public/recipe-videos/u-1/p.jpg', durationSeconds: 30,
    authorId: 'u-1', authorUsername: 'jane_doe', authorAvatarUrl: null, postedAt: '2026-11-08T10:00:00Z', likeCount: 0, commentCount: 0,
    likedByMe: false, savedByMe: false, recipeId: null, recipeTitle: null, mine: true, hidden: false,
    authorFollowedByMe: false, ...overrides,
  };
}
