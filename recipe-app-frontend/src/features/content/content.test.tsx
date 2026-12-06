import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
import { recipeFixture, pageOf } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';
import { SITE } from '@/content/site';

const BASE = 'http://localhost:8080';

beforeEach(() => {
  server.use(
    http.get(`${BASE}/api/recipes`, () => HttpResponse.json(pageOf([recipeFixture()]))),
    http.get(`${BASE}/api/recipes/cuisines`, () => HttpResponse.json([])),
    http.get(`${BASE}/api/recipes/seas`, () => HttpResponse.json([])),
    http.get(`${BASE}/api/recipes/r-1`, () => HttpResponse.json(recipeFixture())),
    http.get(`${BASE}/api/recipes/r-1/comments`, () => HttpResponse.json(pageOf([]))),
  );
});

const pages = [
  { path: '/about', link: 'About us', h1: 'About us', title: 'About us · Plateful' },
  { path: '/privacy', link: 'Privacy Policy', h1: 'Privacy Policy', title: 'Privacy Policy · Plateful' },
  { path: '/terms', link: 'Terms of Service', h1: 'Terms of Service', title: 'Terms of Service · Plateful' },
  { path: '/contact', link: 'Contact', h1: 'Contact us', title: 'Contact us · Plateful' },
] as const;

describe('footer', () => {
  test('renders on the browse page with the Explore and Legal navs', async () => {
    renderApp('/');
    const footer = await screen.findByRole('contentinfo');
    expect(within(footer).getByText(/recipes from every coast, shared by home cooks/i)).toBeInTheDocument();
    const explore = within(footer).getByRole('navigation', { name: 'Explore' });
    expect(within(explore).getByRole('link', { name: 'Browse' })).toHaveAttribute('href', '/');
    expect(within(explore).getByRole('link', { name: 'About us' })).toHaveAttribute('href', '/about');
    expect(within(explore).getByRole('link', { name: 'Contact' })).toHaveAttribute('href', '/contact');
    const legal = within(footer).getByRole('navigation', { name: 'Legal' });
    expect(within(legal).getByRole('link', { name: 'Privacy Policy' })).toHaveAttribute('href', '/privacy');
    expect(within(legal).getByRole('link', { name: 'Terms of Service' })).toHaveAttribute('href', '/terms');
    expectNoEmoji(footer);
  });

  test('renders on a recipe page too', async () => {
    renderApp('/recipes/r-1');
    expect(await screen.findByRole('heading', { name: /bruschetta pork & pasta/i })).toBeInTheDocument();
    const footer = screen.getByRole('contentinfo');
    expect(within(footer).getByRole('navigation', { name: 'Explore' })).toBeInTheDocument();
    expect(within(footer).getByRole('navigation', { name: 'Legal' })).toBeInTheDocument();
  });

  test('bottom row states the copyright, the student project and Spoonacular', async () => {
    renderApp('/about');
    const footer = await screen.findByRole('contentinfo');
    expect(footer).toHaveTextContent(
      `© ${SITE.copyrightYear} ${SITE.name}. A student portfolio project. Some recipe data provided by Spoonacular.`,
    );
  });

  test.each(pages)('the footer link "$link" opens the $h1 page', async ({ link, h1 }) => {
    const user = userEvent.setup();
    renderApp('/');
    const footer = await screen.findByRole('contentinfo');
    await user.click(within(footer).getByRole('link', { name: link }));
    expect(await screen.findByRole('heading', { level: 1, name: h1 })).toBeInTheDocument();
  });
});

describe.each(pages)('$path page', ({ path, h1, title }) => {
  test('shows its h1, sets the document title, and has no emoji', async () => {
    renderApp(path);
    expect(await screen.findByRole('heading', { level: 1, name: h1 })).toBeInTheDocument();
    expect(document.title).toBe(title);
    expectNoEmoji();
  });

  test('scrolls to the top when it opens', async () => {
    const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
    renderApp(path);
    await screen.findByRole('heading', { level: 1, name: h1 });
    expect(scrollTo).toHaveBeenCalled();
    scrollTo.mockRestore();
  });
});

describe('hash links', () => {
  test('a malformed hash renders the page and scrolls to the top', async () => {
    const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
    renderApp('/privacy#%');
    expect(await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' })).toBeInTheDocument();
    expect(scrollTo).toHaveBeenCalledWith(0, 0);
    scrollTo.mockRestore();
  });

  test('an unknown hash scrolls to the top', async () => {
    const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
    renderApp('/privacy#nope');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    expect(scrollTo).toHaveBeenCalledWith(0, 0);
    scrollTo.mockRestore();
  });

  test('a valid hash scrolls that section into view instead of the top', async () => {
    const intoView = vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(() => {});
    const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
    renderApp('/privacy#your-rights');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const section = document.getElementById('your-rights');
    expect(section).not.toBeNull();
    expect(intoView.mock.contexts).toContain(section);
    expect(scrollTo).not.toHaveBeenCalled();
    intoView.mockRestore();
    scrollTo.mockRestore();
  });
});

describe('About us', () => {
  test('says it is a student portfolio project and links to Contact', async () => {
    renderApp('/about');
    await screen.findByRole('heading', { level: 1, name: 'About us' });
    const main = screen.getByRole('main');
    expect(main).toHaveTextContent(/student portfolio project/i);
    expect(main).toHaveTextContent(SITE.operator);
    expect(main).toHaveTextContent(/spoonacular/i);
    expect(within(main).getByRole('link', { name: /contact/i })).toHaveAttribute('href', '/contact');
  });

  test('lists the recipe features, including the AI ones, and no longer promises up to 6 photos', async () => {
    renderApp('/about');
    await screen.findByRole('heading', { level: 1, name: 'About us' });
    const section = document.getElementById('what-you-can-do')!;
    expect(section).not.toBeNull();
    const items = within(section).getAllByRole('listitem').map((li) => li.textContent);
    expect(items).toContain('Post your own recipes with photos and a video.');
    expect(items).toContain(
      'Cook with what you have: list your ingredients or scan your fridge, and get a new recipe made for you.',
    );
    expect(screen.getByRole('main')).not.toHaveTextContent(/recipe post|instagram/i);
    expect(items).toContain('See three meals made for you each day.');
    expect(screen.getByRole('main')).not.toHaveTextContent(/up to 6 photos/i);
    expectNoEmoji(section);
  });
});

describe('Privacy Policy', () => {
  test('privacy page says calorie estimates go to Groq only', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    expect(
      screen.getByText(
        'The titles, servings and ingredient lists of AI recipes and of uploaded recipes are also sent to Groq to estimate calories, and never to Google for this.',
      ),
    ).toBeInTheDocument();
  });

  test('groq entry says it estimates calories for AI and uploaded recipes', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const processors = document.getElementById('who-processes-your-data')!;
    const groq = within(processors)
      .getAllByRole('listitem')
      .map((li) => li.textContent ?? '')
      .find((t) => t.startsWith('Groq'))!;
    expect(groq).toContain('estimates the calories of AI recipes and of uploaded recipes');
  });

  test('the policy date was bumped for follows, profiles and blocking', () => {
    expect(SITE.legalLastUpdated).toBe('4 December 2026');
  });

  test('says what is public and what is private about profiles, follows and blocking', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const section = document.getElementById('profiles-follows-blocking')!;
    expect(section).not.toBeNull();
    expect(section).toHaveTextContent('Your username, your profile photo and your follower and following counts are public');
    expect(section).toHaveTextContent('only you and admins can see your real name');
    expect(section).toHaveTextContent('Who you follow and who follows you is visible only to you');
    expect(section).toHaveTextContent('Blocking is private');
    expect(section).toHaveTextContent('deleted from Supabase Storage when you remove or replace it');
  });

  test('says who gets a notification, what it shows, and the 90-day deletion', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const section = document.getElementById('profiles-follows-blocking')!;
    expect(section).toHaveTextContent(
      'Notifications. When you follow someone, like, rate or comment on their posts or recipes, ' +
        'or like their comments, they get a notification showing your username and photo. Saves are never ' +
        'notified. Notifications are deleted after 90 days.',
    );
    expectNoEmoji(section);
  });

  test('has a Posts part saying what is stored, watched posts and re-encoding', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    expect(screen.getByRole('heading', { level: 2, name: 'Posts' })).toBeInTheDocument();
    const section = document.getElementById('posts')!;
    expect(section).not.toBeNull();
    expect(section).toHaveTextContent(
      'the video, its poster image, your caption, the recipe you linked if any, you as the author, the dates, ' +
        'and the likes, saves and comments it gets',
    );
    expect(section).toHaveTextContent('Supabase Storage');
    expect(section).toHaveTextContent('While you are signed in');
    expect(section).toHaveTextContent('records which posts you have watched for a couple of seconds');
    expect(section).toHaveTextContent('only to order your feed');
    expect(section).toHaveTextContent('deleted when you delete your account or when the post is deleted');
    expect(section).toHaveTextContent(
      'shrunk (re-encoded) on your device before they are uploaded, where your browser supports it',
    );
    expect(section).toHaveTextContent('a clip of up to 20 MB is uploaded as it is, and a larger clip is refused');
    expect(section).toHaveTextContent('An MP4 is also kept as it is when shrinking would not make it smaller');
    expectNoEmoji(section);
  });

  test('has a Reports part saying what is stored and who sees it', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    expect(screen.getByRole('heading', { level: 2, name: 'Reports' })).toBeInTheDocument();
    const section = document.getElementById('reports')!;
    expect(section).not.toBeNull();
    expect(section).toHaveTextContent(
      'who reported, which item, the reason you chose, your note if you wrote one, and the date',
    );
    expect(section).toHaveTextContent('Admins see the reason and the note, but not your name.');
    expect(section).toHaveTextContent('deleted when the reported item is deleted or when your account is deleted');
    expect(section).toHaveTextContent('kept only so the same person cannot report the same item again');
    expectNoEmoji(section);
  });

  test('has no review-era wording and says content is public when posted', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const main = screen.getByRole('main');
    expect(main).not.toHaveTextContent(/approved|approval|rejected|rejection|before they are public/i);
    expect(main).toHaveTextContent('public as soon as they are posted');
    expect(main).toHaveTextContent('email the author the reason');
  });

  test('shows the last-updated date from SITE', async () => {
    renderApp('/privacy');
    expect(await screen.findByText(`Last updated: ${SITE.legalLastUpdated}`)).toBeInTheDocument();
  });

  test('states that the date of birth is not stored', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    expect(screen.getByRole('main')).toHaveTextContent(
      /date of birth is checked in your browser and never sent or stored/i,
    );
  });

  test('names the operator, location and contact from SITE, and is modest about the project', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const main = screen.getByRole('main');
    expect(main).toHaveTextContent(SITE.operator);
    expect(main).toHaveTextContent(`${SITE.city}, ${SITE.country}`);
    expect(main).toHaveTextContent(SITE.dataProtectionAuthority);
    expect(main).toHaveTextContent(/student portfolio project/i);
    const mails = within(main).getAllByRole('link', { name: SITE.contactEmail });
    for (const a of mails) expect(a).toHaveAttribute('href', `mailto:${SITE.contactEmail}`);
  });

  test('mentions videos in what we collect, who sees it and where it is stored', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const main = screen.getByRole('main');
    expect(main).toHaveTextContent('recipes, photos and videos, ratings, comments, likes and dislikes');
    expect(main).toHaveTextContent('Recipes, photos and videos, ratings, comments and your username are visible');
    expect(main).toHaveTextContent('authentication and photo and video storage');
  });

  test('describes the food preferences it collects', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const main = screen.getByRole('main');
    expect(main).toHaveTextContent(
      'Food preferences. When you sign up we ask about food allergies, your diet, and ingredients you like or avoid. ' +
        'Allergy and diet details can say something about your health, so we use them only to filter and personalise ' +
        'recipe suggestions for you. They are never shown to other people. You can change them at any time on your ' +
        'profile, and they are deleted together with your account.',
    );
    expectNoEmoji(main);
  });

  test('explains the AI recipes: who makes them, what is sent and never sent, and the 30-day deletion', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    expect(screen.getByRole('heading', { level: 2, name: 'AI recipes' })).toBeInTheDocument();
    const section = document.getElementById('ai-recipes')!;
    expect(section).not.toBeNull();
    expect(section).toHaveTextContent('made by Groq');
    expect(section).toHaveTextContent('made by Google Gemini');
    expect(section).toHaveTextContent(
      'What is sent: the ingredients you typed, the meal type, a list of ingredients to avoid',
    );
    expect(section).toHaveTextContent('the cuisines and ingredients you like');
    expect(section).toHaveTextContent('example recipes from a research dataset');
    expect(section).toHaveTextContent(
      'What is never sent: your name, your email address or anything that identifies your account.',
    );
    expect(section).toHaveTextContent("may use what is sent to improve Google's products");
    expect(section).toHaveTextContent('human reviewers may read it');
    expect(section).toHaveTextContent("Groq's data retention is switched off");
    expect(section).toHaveTextContent('do not type personal information into the ingredient box');
    expect(section).toHaveTextContent(
      'or into your food preferences either: the ingredients and cuisines you like or avoid are sent as plain text.',
    );
    expect(section).toHaveTextContent(
      "For today's meals, the titles of your recent daily meals are sent too, so the AI doesn't repeat them.",
    );
    expect(section).toHaveTextContent('stored privately on your account and are deleted together with it');
    expect(section).toHaveTextContent('not saved is deleted after 30 days');
    expectNoEmoji(section);
  });

  test('names Groq and Google as processors of AI recipe data outside the EU', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const section = document.getElementById('who-processes-your-data')!;
    expect(section).not.toBeNull();
    const items = within(section).getAllByRole('listitem').map((li) => li.textContent ?? '');
    const groq = items.find((t) => t.startsWith('Groq'));
    const google = items.find((t) => t.startsWith('Google (Gemini API)'));
    expect(groq).toMatch(/processes the data sent for AI recipes .*outside the EU/);
    expect(google).toMatch(/processes the data sent for AI recipes outside the EU/);
    expect(section).toHaveTextContent('Supabase');
    expect(section).toHaveTextContent('Spoonacular supplies recipe data only. No user data is sent to it.');
    expectNoEmoji(section);
  });

  test('says photo scans go only to Groq, are never stored, and Google never receives them', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    const processors = document.getElementById('who-processes-your-data')!;
    const items = within(processors).getAllByRole('listitem').map((li) => li.textContent ?? '');
    expect(items.find((t) => t.startsWith('Groq'))).toMatch(/photos you scan for ingredients/);
    expect(items.find((t) => t.startsWith('Google (Gemini API)'))).toContain('Google never receives your photos.');

    const section = document.getElementById('ai-recipes')!;
    const paragraphs = within(section).getAllByText((_, el) => el?.tagName === 'P' && /^Photo scans/.test(el.textContent ?? ''));
    expect(paragraphs).toHaveLength(1);
    const scans = paragraphs[0]!;
    expect(scans).toHaveTextContent('only to Groq');
    expect(scans).toHaveTextContent('does not store');
    expect(scans).toHaveTextContent('without location');
    expect(scans).toHaveTextContent('Keep people, documents');
    expect(scans).toHaveTextContent("Groq's data retention is switched off");
    expect(scans).toHaveTextContent('number of scans you have used today');
    expectNoEmoji(section);
    expectNoEmoji(processors);
  });

  test('privacy_sayNothingAboutInstagramImport', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    expect(screen.getByRole('main')).not.toHaveTextContent(/instagram|screenshot|recipes from a post/i);
  });

  test('has section headings as h2', async () => {
    renderApp('/privacy');
    await screen.findByRole('heading', { level: 1, name: 'Privacy Policy' });
    for (const name of ['Who we are', 'What we collect', 'What we do not collect', 'Your rights', 'Children'])
      expect(screen.getByRole('heading', { level: 2, name })).toBeInTheDocument();
  });
});

describe('Terms of Service', () => {
  test('shows the last-updated date from SITE', async () => {
    renderApp('/terms');
    expect(await screen.findByText(`Last updated: ${SITE.legalLastUpdated}`)).toBeInTheDocument();
  });

  test('says content goes live at once, can be hidden after reports and removed with a reason', async () => {
    renderApp('/terms');
    await screen.findByRole('heading', { level: 1, name: 'Terms of Service' });
    const section = document.getElementById('moderation')!;
    expect(section).toHaveTextContent('Recipes, comments and video posts go live as soon as they are posted.');
    expect(section).toHaveTextContent('hidden after reports from other users');
    expect(section).toHaveTextContent('removed by an admin, who gives a reason');
    expect(screen.getByRole('main')).not.toHaveTextContent(/approved|approval|rejected|before they are public/i);
  });

  test('covers videos in the sentence about copied content', async () => {
    renderApp('/terms');
    await screen.findByRole('heading', { level: 1, name: 'Terms of Service' });
    expect(screen.getByRole('main')).toHaveTextContent('recipes, photos or videos copied from someone else');
  });

  test('has the food-safety disclaimer heading', async () => {
    renderApp('/terms');
    expect(await screen.findByRole('heading', { level: 2, name: /food safety/i })).toBeInTheDocument();
  });

  test('says no warranty, as a student portfolio project', async () => {
    renderApp('/terms');
    await screen.findByRole('heading', { level: 1, name: 'Terms of Service' });
    expect(screen.getByRole('heading', { level: 2, name: 'No warranty' })).toBeInTheDocument();
    expect(screen.getByRole('main')).toHaveTextContent(/student portfolio project/i);
    expect(screen.getByRole('main')).toHaveTextContent(`courts in ${SITE.city}`);
  });
});

describe('Contact', () => {
  test('shows the email and an Email us button that points at the SITE address', async () => {
    renderApp('/contact');
    await screen.findByRole('heading', { level: 1, name: 'Contact us' });
    const main = screen.getByRole('main');
    expect(within(main).getByRole('link', { name: 'Email us' })).toHaveAttribute('href', `mailto:${SITE.contactEmail}`);
    expect(main).toHaveTextContent(SITE.contactEmail);
    expect(main).toHaveTextContent(/we usually reply within a few days/i);
    expect(within(main).queryByRole('textbox')).not.toBeInTheDocument();
  });
});
