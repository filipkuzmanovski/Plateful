import { describe, expect, it } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { UserBadge } from './UserBadge';
import { Avatar } from './Avatar';

const wrap = (ui: React.ReactElement) => render(<MemoryRouter>{ui}</MemoryRouter>);

describe('UserBadge', () => {
  it('shows @username with the initial', () => {
    wrap(<UserBadge user={{ id: 'u-9', username: 'ana', avatarUrl: null }} />);
    expect(screen.getByText('@ana')).toBeInTheDocument();
    expect(screen.getByText('A')).toBeInTheDocument();
  });

  it('shows the placeholder and initial P for a null username', () => {
    wrap(<UserBadge user={{ id: 'u-9', username: null, avatarUrl: null }} />);
    expect(screen.getByText('Plateful cook')).toBeInTheDocument();
    expect(screen.getByText('P')).toBeInTheDocument();
  });

  it('links to the public profile when asked', () => {
    wrap(<UserBadge link user={{ id: 'u-9', username: 'ana', avatarUrl: null }} />);
    expect(screen.getByRole('link', { name: /@ana/ })).toHaveAttribute('href', '/users/u-9');
  });

  it('renders the photo with alt text', () => {
    wrap(<Avatar url="http://x/a.jpg" name="ana" size="md" />);
    expect(screen.getByAltText('ana')).toHaveAttribute('src', 'http://x/a.jpg');
  });

  it('hides a decorative photo from screen readers', () => {
    const { container } = wrap(<Avatar url="http://x/a.jpg" name="ana" size="md" decorative />);
    expect(screen.queryByAltText('ana')).not.toBeInTheDocument();
    expect(container.querySelector('img')).toHaveAttribute('alt', '');
  });

  it('keeps UserBadge from naming the person twice', () => {
    wrap(<UserBadge link user={{ id: 'u-9', username: 'ana', avatarUrl: 'http://x/a.jpg' }} />);
    expect(screen.getByRole('link')).toHaveAccessibleName('@ana');
  });

  it('falls back to the initial when the photo fails to load', () => {
    wrap(<Avatar url="http://x/broken.jpg" name="ana" size="md" />);
    fireEvent.error(screen.getByAltText('ana'));
    expect(screen.queryByRole('img', { name: 'ana', hidden: false })?.tagName).not.toBe('IMG');
    expect(screen.getByText('A')).toBeInTheDocument();
  });
});
