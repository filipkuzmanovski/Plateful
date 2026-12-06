/** The only identity the API shows in public. `username` is null until the person picks one. */
export interface UserDisplay { id: string; username: string | null; avatarUrl: string | null; }
/** The signed-in user's own profile: the only place the real name appears, plus what only they need. */
export interface MyProfile {
  id: string; firstName: string; lastName: string; username: string | null; avatarUrl: string | null;
  isAdmin: boolean; rejectedCount: number; hasPreferences: boolean;
}
/** A public profile: the public identity plus follow and block state. */
export interface Profile extends UserDisplay {
  followerCount: number; followingCount: number; followedByMe: boolean; blockedByMe: boolean;
}

export type Diet = 'vegetarian' | 'vegan' | 'gluten_free' | 'dairy_free';
export interface Preferences {
  allergens: string[]; diets: Diet[]; dislikedIngredients: string[]; likedIngredients: string[]; likedCuisines: string[];
}
export interface Allergen { key: string; label: string }
export interface IngredientDisplay { ingredientName: string; originalText: string; }
export interface InstructionStep { number: number; step: string; ingredients: string[]; equipment: string[]; }

export type ReviewStatus = 'pending' | 'approved' | 'rejected';
export interface RecipeReview {
  status: ReviewStatus; rejectionReason: string | null; everApproved: boolean;
  revision: number; submittedAt: string;
  /** True while reports have the recipe hidden from everyone but its author and admins. */
  hidden: boolean;
}

/** A recipe's optional clip: the public file URLs and its length, rounded up to whole seconds. */
export interface RecipeVideo { url: string; posterUrl: string; durationSeconds: number; }
/** What the form sends: storage paths, not URLs. */
export interface RecipeVideoInput { path: string; posterPath: string; durationSeconds: number; }

/** The AI's per-serving estimate for a recipe; `pending` while it is being worked out. */
export interface NutritionEstimate {
  status: 'ready' | 'pending' | 'none';
  calories: number | null; proteinGrams: number | null; fatGrams: number | null; carbsGrams: number | null;
}

export interface RecipeDisplay {
  id: string; source: string; user: UserDisplay | null; title: string;
  image: string | null; servings: number | null; readyInMinutes: number | null;
  cookingMinutes: number | null; preparationMinutes: number | null;
  sourceName: string | null; sourceUrl: string | null; instructions: string | null;
  instructionsSteps: InstructionStep[]; dairyFree: boolean; glutenFree: boolean;
  vegan: boolean; vegetarian: boolean; cuisines: string[];
  calories: number | null; proteinGrams: number | null; fatGrams: number | null;
  carbsGrams: number | null; nutrition: Record<string, unknown> | null;
  ingredients: IngredientDisplay[]; averageRating: number | null;
  ratingCount: number; commentCount: number; likeCount: number; createdAt: string | null;
  photos: string[];
  /** A video-only recipe has no photos and its `image` is the video's poster. */
  video?: RecipeVideo | null;
  /** Null for anyone but the author or an admin. */
  review?: RecipeReview | null;
  /** Single-recipe responses only; null on list pages. */
  estimate?: NutritionEstimate | null;
}

/** Content that has comments and can be reported: a recipe or a post. */
export interface ContentTarget { kind: 'recipe' | 'post'; id: string }

export interface CommentDisplay { id: string; user: UserDisplay; body: string; likeCount: number; dislikeCount: number; createdAt: string | null; hidden: boolean;
  /** The viewer is in a block with the author (you own the content, so you still see it): no Like, Dislike or Report. */
  authorInBlock: boolean; }
export interface RatingDisplay { id: string; user: UserDisplay; rating: number; createdAt: string | null; }
export interface ReactionDisplay { user: UserDisplay; isLike: boolean; createdAt: string | null; }

/** Why a saved recipe the reader can no longer open is hidden. */
export type HiddenState = 'under_review' | 'unavailable';

/** One entry of the saved list: the recipe itself, or a stub that keeps its place while the recipe is hidden. */
export type SavedItem =
  | { kind: 'recipe'; recipe: RecipeDisplay; stub: null }
  | { kind: 'stub'; recipe: null; stub: { id: string; approvedTitle: string; state: HiddenState } };

export interface CookbookSummary { id: string; volume: number; subtitle: string | null; createdAt: string; recipeCount: number; }
export interface Cookbook {
  id: string; volume: number; subtitle: string | null; createdAt: string;
  ownerFirstName: string; ownerLastName: string; chapters: SavedItem[];
}

export interface Page<T> { content: T[]; page: { size: number; number: number; totalElements: number; totalPages: number }; }

export interface RecipeFilter {
  cuisine?: string[]; region?: string[]; sea?: string[]; dairyFree?: boolean; glutenFree?: boolean; vegan?: boolean;
  vegetarian?: boolean; maxReadyInMinutes?: number; minRating?: number;
}

export const SORT_KEYS = ['newest', 'most-rated', 'top-rated', 'most-comments'] as const;
export type SortKey = (typeof SORT_KEYS)[number];

export interface IngredientCreate { ingredientName: string; originalText: string; }
export interface RecipeCreate {
  title: string; servings: number | null; readyInMinutes: number | null;
  cookingMinutes: number | null; preparationMinutes: number | null;
  instructions: string | null;
  instructionsSteps: InstructionStep[]; dairyFree: boolean; glutenFree: boolean;
  vegan: boolean; vegetarian: boolean; cuisines: string[]; ingredients: IngredientCreate[];
  photos: string[];
  video?: RecipeVideoInput | null;
}

export type MealType = 'breakfast' | 'lunch' | 'dinner';

export interface GeneratedIngredient { name: string; amount: string; extra: boolean; }

export interface GeneratedRecipe {
  id: string;
  kind: 'cook' | 'daily';
  mealType: MealType | null;
  title: string;
  description: string;
  servings: number;
  prepMinutes: number;
  cookMinutes: number;
  cuisine: string | null;
  ingredients: GeneratedIngredient[];
  steps: string[];
  diets: { vegetarian: boolean; vegan: boolean; glutenFree: boolean; dairyFree: boolean };
  allergens: { key: string; label: string }[];
  saved: boolean;
  createdAt: string;
  provider: string | null;
  estimate?: NutritionEstimate | null;
}

/** A generated recipe in a list: no ingredients or steps. `savedAt` is null when not saved. */
export interface GeneratedRecipeSummary {
  id: string;
  kind: 'cook' | 'daily';
  mealType: MealType | null;
  title: string;
  description: string;
  totalMinutes: number;
  savedAt: string | null;
}

export interface GenerateResult { recipe: GeneratedRecipe; remainingToday: number; }

export interface AiUsage {
  used: number; limit: number; remaining: number;
  scansUsed: number; scanLimit: number; scansRemaining: number;
}

/** What a photo scan found. `leftOut` may name one ingredient more than once, one row per reason. */
export interface ScanResult {
  ingredients: string[];
  leftOut: { ingredient: string; reason: string }[];
  remainingScans: number;
}

/** Today's meals. `date`, `fresh` and `meals` are present only when `status` is `ready`. */
export interface DailyMeals {
  status: 'ready' | 'generating' | 'unavailable';
  date?: string;
  fresh?: boolean;
  meals?: Partial<Record<MealType, GeneratedRecipeSummary>>;
}
