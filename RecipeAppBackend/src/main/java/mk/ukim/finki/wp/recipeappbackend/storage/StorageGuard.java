package mk.ukim.finki.wp.recipeappbackend.storage;

import mk.ukim.finki.wp.recipeappbackend.repository.StorageUsageRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Stops new posts once everything stored in Supabase Storage is above the budget. */
@Component
public class StorageGuard {

    private final StorageUsageRepository usage;
    private final long budgetBytes;

    public StorageGuard(StorageUsageRepository usage,
                        @Value("${app.storage.post-budget-bytes:943718400}") long budgetBytes) {
        this.usage = usage;
        this.budgetBytes = budgetBytes;
    }

    /** True when the stored total is above the budget (exactly at the budget is still fine). */
    public boolean isFull() {
        return usage.totalBytes() > budgetBytes;
    }
}
