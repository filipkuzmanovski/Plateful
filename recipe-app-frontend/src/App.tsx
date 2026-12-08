import { BrowserRouter } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import ServerWakeGate from '@/components/ServerWakeGate';
import { AuthProvider } from '@/auth/AuthProvider';
import AppRoutes from '@/AppRoutes';

const queryClient = new QueryClient({
  defaultOptions: { queries: { retry: 2, staleTime: 30_000 } },
});

export default function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <ServerWakeGate>
        <AuthProvider>
          <BrowserRouter>
            <AppRoutes />
          </BrowserRouter>
        </AuthProvider>
      </ServerWakeGate>
    </QueryClientProvider>
  );
}
