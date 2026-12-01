import { render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { postFixture } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';
import { PostGrid } from './PostGrid';

test('grid_showsDurationAndHiddenBadge', () => {
  render(
    <MemoryRouter>
      <PostGrid
        posts={[
          postFixture({ id: 'p-1', caption: 'Open one', durationSeconds: 65 }),
          postFixture({ id: 'p-2', caption: 'Held one', durationSeconds: 9, hidden: true }),
        ]}
      />
    </MemoryRouter>,
  );
  const open = screen.getByRole('link', { name: 'Post: Open one' });
  expect(open).toHaveAttribute('href', '/posts/p-1');
  expect(within(open).getByText('1:05')).toBeInTheDocument();
  expect(within(open).queryByText('Hidden')).not.toBeInTheDocument();
  const held = screen.getByRole('link', { name: 'Post: Held one' });
  expect(held).toHaveAttribute('href', '/posts/p-2');
  expect(within(held).getByText('0:09')).toBeInTheDocument();
  expect(within(held).getByText('Hidden')).toBeInTheDocument();
  expect(held.querySelector('img')).toHaveAttribute('src', postFixture().posterUrl);
  expectNoEmoji();
});
