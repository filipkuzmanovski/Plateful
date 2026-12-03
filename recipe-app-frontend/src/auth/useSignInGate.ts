import { useCallback } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { useAuth } from './AuthProvider';

/**
 * For actions that need a signed-in user (like, save, comment). `goToSignIn` sends a visitor to sign-in and
 * back to this page; half signed-in users go where the rest of the app sends them, not back to the password form.
 */
export function useSignInGate() {
  const { status } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const goToSignIn = useCallback(() => {
    const from = location.pathname + location.search;
    if (status === 'needs-mfa') navigate('/verify-2fa', { state: { from } });
    else if (status === 'needs-profile') navigate('/complete-profile');
    else if (status === 'needs-username') navigate('/choose-username', { state: { from } });
    else if (status === 'needs-preferences') navigate('/preferences/setup');
    else navigate('/login', { state: { from } });
  }, [status, navigate, location.pathname, location.search]);
  return { signedIn: status === 'ready', goToSignIn };
}
