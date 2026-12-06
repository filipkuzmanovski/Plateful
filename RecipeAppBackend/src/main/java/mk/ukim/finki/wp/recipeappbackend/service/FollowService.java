package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.FollowException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Follow;
import mk.ukim.finki.wp.recipeappbackend.model.entities.FollowId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationEvent;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Following people (spec 4.4). */
@Service
public class FollowService {

    /** Follows one person may add in a rolling 24 hours. */
    static final int DAILY_LIMIT = 200;

    private final FollowRepository followRepository;
    private final BlockRepository blockRepository;
    private final UserRepository userRepository;
    private final UsernameGuard usernameGuard;
    private final AvatarPaths avatarPaths;
    private final ApplicationEventPublisher events;

    public FollowService(FollowRepository followRepository, BlockRepository blockRepository,
                         UserRepository userRepository, UsernameGuard usernameGuard, AvatarPaths avatarPaths,
                         ApplicationEventPublisher events) {
        this.followRepository = followRepository;
        this.blockRepository = blockRepository;
        this.userRepository = userRepository;
        this.usernameGuard = usernameGuard;
        this.avatarPaths = avatarPaths;
        this.events = events;
    }

    /**
     * Idempotent. Both user rows are locked (smaller id first) before the block and limit checks, so a
     * concurrent block between the two serialises with this. The block check reads the block table itself,
     * not Blocks.between: an admin's exemption is about seeing content, but a person can still block an
     * admin account and that stops follows (spec 4.5).
     */
    @Transactional
    public void follow(UUID me, UUID other) {
        if (me.equals(other)) {
            throw FollowException.invalidFollow();
        }
        usernameGuard.require(me);
        UserLocks.lockBoth(userRepository, me, other);
        if (blockRepository.existsBetween(me, other)) {
            throw new ResourceNotFoundException("User", other);
        }
        FollowId id = new FollowId(me, other);
        if (followRepository.existsById(id)) {
            return; // already following: nothing to add, and it does not count against the limit
        }
        if (followRepository.countByIdFollowerIdAndCreatedAtAfter(me, OffsetDateTime.now().minusDays(1)) >= DAILY_LIMIT) {
            throw FollowException.limit();
        }
        Follow follow = new Follow();
        follow.setId(id);
        followRepository.save(follow);
        events.publishEvent(new NotificationEvent(other, NotificationType.FOLLOW, me, null, null, null));
    }

    /** Idempotent. */
    @Transactional
    public void unfollow(UUID me, UUID other) {
        if (me.equals(other)) {
            throw FollowException.invalidFollow();
        }
        FollowId id = new FollowId(me, other);
        if (followRepository.existsById(id)) {
            followRepository.deleteById(id);
        }
    }

    @Transactional(readOnly = true)
    public Page<UserDisplayDto> followers(UUID me, Pageable pageable) {
        return followRepository.findFollowers(me, pageable).map(u -> UserDisplayDto.of(u, avatarPaths));
    }

    @Transactional(readOnly = true)
    public Page<UserDisplayDto> following(UUID me, Pageable pageable) {
        return followRepository.findFollowing(me, pageable).map(u -> UserDisplayDto.of(u, avatarPaths));
    }
}
