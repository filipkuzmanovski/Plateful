package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationTargetDto.Kind;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.NotificationRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.NotificationRepository.NotificationRow;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    private static final UUID ME = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ACTOR = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TARGET = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID COMMENT = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final NotificationService service =
            new NotificationService(repository, new AvatarPaths("https://x/avatars/"));

    private static NotificationRow row(String type, int actorCount, UUID postId, UUID recipeId, UUID commentId,
                                       String title, String body) {
        return new NotificationRow() {
            public UUID getId() { return UUID.randomUUID(); }
            public String getType() { return type; }
            public Instant getCreatedAt() { return Instant.parse("2026-12-06T10:00:00Z"); }
            public boolean getIsRead() { return false; }
            public int getActorCount() { return actorCount; }
            public UUID getActorId() { return ACTOR; }
            public String getUsername() { return null; }
            public String getAvatarPath() { return ACTOR + "/a.webp"; }
            public UUID getPostId() { return postId; }
            public UUID getRecipeId() { return recipeId; }
            public UUID getCommentId() { return commentId; }
            public String getRecipeTitle() { return title; }
            public String getCommentBody() { return body; }
        };
    }

    @Test
    void excerpt_trimsCutsAt80AndAddsAnEllipsis() {
        assertThat(NotificationService.excerpt("  short  ")).isEqualTo("short");
        assertThat(NotificationService.excerpt("a".repeat(80))).isEqualTo("a".repeat(80));
        assertThat(NotificationService.excerpt("a".repeat(81))).isEqualTo("a".repeat(80) + "…");
        // a cut that lands after a space does not leave the space before the ellipsis
        assertThat(NotificationService.excerpt("a".repeat(79) + " bc")).isEqualTo("a".repeat(79) + "…");
        // characters outside the BMP count once and are never split
        String smile = new String(Character.toChars(0x1F600));
        assertThat(NotificationService.excerpt(smile.repeat(81))).isEqualTo(smile.repeat(80) + "…");
        assertThat(NotificationService.excerpt(null)).isNull();
    }

    @Test
    void list_asksForOneExtraRowToKnowHasMore() {
        List<NotificationRow> rows = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            rows.add(row("FOLLOW", 1, null, null, null, null, null));
        }
        when(repository.page(ME, 21, 40L)).thenReturn(rows);

        NotificationPageDto page = service.list(ME, 2);

        assertThat(page.items()).hasSize(20);
        assertThat(page.hasMore()).isTrue();
    }

    @Test
    void list_mapsActorOthersCountAndCommentLikeTarget() {
        when(repository.page(ME, 21, 0L)).thenReturn(List.of(
                row("COMMENT_LIKE", 3, null, TARGET, COMMENT, "Ignored for comment likes", null),
                row("POST_LIKE", 1, TARGET, null, null, null, null)));

        NotificationPageDto page = service.list(ME, -1);

        NotificationDto commentLike = page.items().get(0);
        assertThat(page.hasMore()).isFalse();
        assertThat(commentLike.actor().username()).isNull();
        assertThat(commentLike.actor().avatarUrl()).isEqualTo("https://x/avatars/" + ACTOR + "/a.webp");
        assertThat(commentLike.othersCount()).isEqualTo(2);
        assertThat(commentLike.target().kind()).isEqualTo(Kind.RECIPE);
        assertThat(commentLike.target().id()).isEqualTo(TARGET);
        assertThat(commentLike.target().commentId()).isEqualTo(COMMENT);
        assertThat(commentLike.target().title()).isNull();
        assertThat(page.items().get(1).target().kind()).isEqualTo(Kind.POST);
        assertThat(page.items().get(1).othersCount()).isZero();
    }

    @Test
    void markRead_passesTheCallerAndUpTo() {
        Instant upTo = Instant.parse("2026-12-06T10:00:00.123456Z");

        service.markRead(ME, upTo);

        verify(repository).markRead(ME, upTo);
    }
}
