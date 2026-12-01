package mk.ukim.finki.wp.recipeappbackend.storage;

import mk.ukim.finki.wp.recipeappbackend.repository.StorageUsageRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StorageGuardTest {

    private final StorageUsageRepository usage = mock(StorageUsageRepository.class);
    private final StorageGuard guard = new StorageGuard(usage, 1000);

    @Test
    void isFull_aboveBudget() {
        when(usage.totalBytes()).thenReturn(1001L);

        assertThat(guard.isFull()).isTrue();
    }

    @Test
    void notFull_atBudget() {
        when(usage.totalBytes()).thenReturn(1000L);

        assertThat(guard.isFull()).isFalse();
    }
}
