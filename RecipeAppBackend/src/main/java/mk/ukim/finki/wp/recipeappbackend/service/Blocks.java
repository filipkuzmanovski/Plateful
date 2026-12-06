package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The one place that answers "is there a block between these two people". Admins (aal2 session and the admin
 * flag, see {@link RecipeVisibility#isAdmin}) are exempt so moderation can always see everything.
 */
@Component
public class Blocks {

    private final BlockRepository blockRepository;
    private final RecipeVisibility recipeVisibility;

    public Blocks(BlockRepository blockRepository, RecipeVisibility recipeVisibility) {
        this.blockRepository = blockRepository;
        this.recipeVisibility = recipeVisibility;
    }

    /** True when either person has blocked the other. False for anonymous, the same person, or an admin viewer. */
    public boolean between(UUID viewerId, UUID otherId) {
        if (viewerId == null || otherId == null || viewerId.equals(otherId)) {
            return false;
        }
        if (recipeVisibility.isAdmin(viewerId)) {
            return false;
        }
        return blockRepository.existsBetween(viewerId, otherId);
    }

    /**
     * True when {@code otherId} has blocked {@code viewerId} (one direction only). False for anonymous, the same
     * person, or an admin viewer, like {@link #between}.
     */
    public boolean blockedBy(UUID viewerId, UUID otherId) {
        if (viewerId == null || otherId == null || viewerId.equals(otherId)) {
            return false;
        }
        if (recipeVisibility.isAdmin(viewerId)) {
            return false;
        }
        return blockRepository.existsById(new BlockId(otherId, viewerId));
    }

    /** The viewer id to hand to block-filtering queries: null (no filter) for admins and anonymous viewers. */
    public UUID viewerForQueries(UUID viewerId) {
        if (viewerId == null || recipeVisibility.isAdmin(viewerId)) {
            return null;
        }
        return viewerId;
    }

    /**
     * Which of {@code otherIds} are in a block with the viewer, either direction, in one query. Empty for anonymous
     * and admin viewers, like {@link #between}; the viewer is never in the result.
     */
    public Set<UUID> inBlockWith(UUID viewerId, Collection<UUID> otherIds) {
        Set<UUID> result = new HashSet<>();
        if (viewerId == null || otherIds.isEmpty() || recipeVisibility.isAdmin(viewerId)) {
            return result;
        }
        for (var block : blockRepository.findBetweenViewerAndAny(viewerId, otherIds)) {
            UUID blocker = block.getId().getBlockerId();
            UUID blocked = block.getId().getBlockedId();
            result.add(blocker.equals(viewerId) ? blocked : blocker);
        }
        result.remove(viewerId);
        return result;
    }
}
