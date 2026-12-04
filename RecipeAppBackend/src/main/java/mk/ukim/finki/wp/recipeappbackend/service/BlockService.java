package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.FollowException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Block;
import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Blocking people (spec 4.5). */
@Service
public class BlockService {

    private final BlockRepository blockRepository;
    private final FollowRepository followRepository;
    private final UserRepository userRepository;
    private final AvatarPaths avatarPaths;

    public BlockService(BlockRepository blockRepository, FollowRepository followRepository,
                        UserRepository userRepository, AvatarPaths avatarPaths) {
        this.blockRepository = blockRepository;
        this.followRepository = followRepository;
        this.userRepository = userRepository;
        this.avatarPaths = avatarPaths;
    }

    /**
     * Idempotent. Locks both user rows (smaller id first, same as follow) so a concurrent follow serialises
     * behind this, then writes the block and deletes the follows both ways in the same transaction. The
     * delete runs even when the block already existed, which clears any follow that slipped in.
     */
    @Transactional
    public void block(UUID me, UUID other) {
        if (me.equals(other)) {
            throw FollowException.invalidBlock();
        }
        UserLocks.lockBoth(userRepository, me, other);
        BlockId id = new BlockId(me, other);
        if (!blockRepository.existsById(id)) {
            Block block = new Block();
            block.setId(id);
            blockRepository.save(block);
        }
        followRepository.deleteBetween(me, other); // flushes the block first; the follows do not come back on unblock
    }

    /** Idempotent. Does not restore the follows. */
    @Transactional
    public void unblock(UUID me, UUID other) {
        if (me.equals(other)) {
            throw FollowException.invalidBlock();
        }
        BlockId id = new BlockId(me, other);
        if (blockRepository.existsById(id)) {
            blockRepository.deleteById(id);
        }
    }

    @Transactional(readOnly = true)
    public Page<UserDisplayDto> blocked(UUID me, Pageable pageable) {
        return blockRepository.findBlockedBy(me, pageable).map(u -> UserDisplayDto.of(u, avatarPaths));
    }
}
