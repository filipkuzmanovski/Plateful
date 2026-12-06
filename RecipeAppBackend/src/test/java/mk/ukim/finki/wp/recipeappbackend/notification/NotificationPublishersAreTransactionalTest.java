package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.service.CommentService;
import mk.ukim.finki.wp.recipeappbackend.service.FollowService;
import mk.ukim.finki.wp.recipeappbackend.service.LikeService;
import mk.ukim.finki.wp.recipeappbackend.service.PostEngagementService;
import mk.ukim.finki.wp.recipeappbackend.service.RatingService;
import mk.ukim.finki.wp.recipeappbackend.service.ReactionService;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NotificationListener runs AFTER_COMMIT with no fallbackExecution, so an event published outside a
 * transaction is silently dropped. A mock-only service test cannot see that: this pins that every method that
 * publishes a NotificationEvent runs in a writable transaction.
 */
class NotificationPublishersAreTransactionalTest {

    private static final List<Class<?>> PUBLISHERS = List.of(FollowService.class, CommentService.class,
            PostEngagementService.class, LikeService.class, RatingService.class, ReactionService.class);

    private static final List<String> METHODS = List.of(
            "FollowService.follow", "CommentService.add", "CommentService.addToPost",
            "PostEngagementService.like", "LikeService.like", "RatingService.rate", "ReactionService.react");

    @Test
    void everyPublishingMethodIsWritableTransactional() {
        for (String name : METHODS) {
            String[] parts = name.split("[.]");
            Class<?> type = PUBLISHERS.stream().filter(c -> c.getSimpleName().equals(parts[0])).findFirst().orElseThrow();
            List<Method> found = Arrays.stream(type.getDeclaredMethods())
                    .filter(m -> m.getName().equals(parts[1])).toList();
            assertThat(found).as(name).isNotEmpty();
            for (Method m : found) {
                Transactional tx = AnnotatedElementUtils.findMergedAnnotation(m, Transactional.class);
                if (tx == null) {
                    tx = AnnotatedElementUtils.findMergedAnnotation(type, Transactional.class);
                }
                assertThat(tx).as(name + " is @Transactional").isNotNull();
                assertThat(tx.readOnly()).as(name + " is not readOnly").isFalse();
            }
        }
    }
}
