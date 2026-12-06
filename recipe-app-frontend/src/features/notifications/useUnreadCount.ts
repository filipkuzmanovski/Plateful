import { useQuery } from '@tanstack/react-query';
import { getUnreadCount, notificationKeys } from '@/api/notifications';
import { useAuth } from '@/auth/AuthProvider';

/** The number of unread notifications of the signed-in user; 0 while signed out or loading. */
export function useUnreadCount(): number {
  const { status, profile } = useAuth();
  const { data: count = 0 } = useQuery({
    queryKey: notificationKeys.unread,
    queryFn: getUnreadCount,
    enabled: status === 'ready' && !!profile,
    staleTime: 0,
    refetchInterval: 60_000,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: true,
    retry: false,
  });
  return count;
}
