package mk.ukim.finki.wp.recipeappbackend.mail;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import mk.ukim.finki.wp.recipeappbackend.service.CommentRemovedEvent;
import mk.ukim.finki.wp.recipeappbackend.service.PostRemovedEvent;
import mk.ukim.finki.wp.recipeappbackend.service.ProfileActionedEvent;
import mk.ukim.finki.wp.recipeappbackend.service.RecipeRemovedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class RemovalEmailListenerTest {

    private final UUID targetId = UUID.randomUUID();
    private final UUID authorId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();

    private ReviewEmailSender sender;
    private RemovalEmailListener listener;

    @BeforeEach
    void setUp() {
        sender = mock(ReviewEmailSender.class);
        listener = new RemovalEmailListener(sender);
    }

    private RecipeRemovedEvent recipeEvent(String email, UUID author) {
        return new RecipeRemovedEvent(targetId, "Soup", "Spam", email, author, adminId);
    }

    private CommentRemovedEvent commentEvent(String email, UUID author) {
        return new CommentRemovedEvent(targetId, "Soup", "Too salty", "Rude", email, author, adminId);
    }

    @Test
    void sendsRecipeRemovedEmail() {
        listener.onRecipeRemoved(recipeEvent("author@example.com", authorId));

        ReviewEmails.Email expected = RemovalEmails.recipeRemoved("Soup", "Spam");
        verify(sender).send("author@example.com", expected.subject(), expected.body());
    }

    @Test
    void sendsCommentRemovedEmail() {
        listener.onCommentRemoved(commentEvent("author@example.com", authorId));

        ReviewEmails.Email expected = RemovalEmails.commentRemoved("Soup", "Rude", "Too salty");
        verify(sender).send("author@example.com", expected.subject(), expected.body());
    }

    @Test
    void skipsAuthorless() {
        listener.onRecipeRemoved(recipeEvent(null, null));
        listener.onCommentRemoved(commentEvent(null, null));

        verify(sender, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void skipsSelfRemoval() {
        listener.onRecipeRemoved(recipeEvent("admin@example.com", adminId));
        listener.onCommentRemoved(commentEvent("admin@example.com", adminId));

        verify(sender, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void senderFailureIsSwallowedAndLoggedAsWarning() {
        doThrow(new IllegalStateException("smtp down")).when(sender).send(anyString(), anyString(), anyString());
        Logger logger = (Logger) LoggerFactory.getLogger(RemovalEmailListener.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        boolean additive = logger.isAdditive();
        logger.setAdditive(false); // keep the expected warnings out of the test output
        try {
            assertThatCode(() -> {
                listener.onRecipeRemoved(recipeEvent("author@example.com", authorId));
                listener.onCommentRemoved(commentEvent("author@example.com", authorId));
            }).doesNotThrowAnyException();

            assertThat(logs.list).hasSize(2).allSatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).contains(targetId.toString());
            });
        } finally {
            logger.detachAppender(logs);
            logger.setAdditive(additive);
        }
    }

    @Test
    void postRemoved_sendsReasonToAuthor() {
        listener.onPostRemoved(new PostRemovedEvent(targetId, "Pasta night", "Spam", "author@example.com", authorId, adminId));

        ReviewEmails.Email expected = RemovalEmails.postRemoved("Pasta night", "Spam");
        verify(sender).send("author@example.com", expected.subject(), expected.body());
        assertThat(expected.body()).contains("Reason: Spam").contains("Pasta night");
    }

    @Test
    void postRemoved_blankCaption_saysYourPost() {
        ReviewEmails.Email email = RemovalEmails.postRemoved(" ", "Spam");

        assertThat(email.subject()).isEqualTo("Your post was removed from Plateful");
        assertThat(email.body()).startsWith("Your post was removed from Plateful by an admin.");
    }

    @Test
    void postComment_blankCaption_sendsNeutralWording() {
        listener.onCommentRemoved(new CommentRemovedEvent(targetId, null, "Looks great", "Rude",
                "author@example.com", authorId, adminId, true));

        ReviewEmails.Email expected = RemovalEmails.postCommentRemoved(null, "Rude", "Looks great");
        verify(sender).send("author@example.com", expected.subject(), expected.body());
        assertThat(expected.subject()).isEqualTo("Your comment on a post was removed");
        assertThat(expected.body()).startsWith("Your comment on a post was removed from Plateful by an admin.");
    }

    @Test
    void postComment_caption_isExcerptedWithoutLineBreaks() {
        String caption = "line one\nline two " + "x".repeat(300);

        ReviewEmails.Email email = RemovalEmails.postCommentRemoved(caption, "Rude", "Looks great");

        assertThat(email.subject()).startsWith("Your comment on \"line oneline two ")
                .endsWith("…\" was removed").doesNotContain("\n");
        assertThat(email.body()).startsWith("Your comment on \"line oneline two ");
    }

    @Test
    void recipeCommentEmail_staysAsItWas() {
        listener.onCommentRemoved(commentEvent("author@example.com", authorId));

        ReviewEmails.Email expected = RemovalEmails.commentRemoved("Soup", "Rude", "Too salty");
        assertThat(expected.subject()).isEqualTo("Your comment on \"Soup\" was removed");
        verify(sender).send("author@example.com", expected.subject(), expected.body());
    }

    @Test
    void postRemoved_captionWithLineBreaks_isFlattenedInSubjectAndBody() {
        ReviewEmails.Email email = RemovalEmails.postRemoved("a\nb", "Spam");

        assertThat(email.subject()).isEqualTo("Your post \"ab\" was removed from Plateful");
        assertThat(email.body()).startsWith("Your post \"ab\" was removed from Plateful by an admin.");
    }

    @Test
    void postRemoved_skipsAuthorlessAndSelfRemoval() {
        listener.onPostRemoved(new PostRemovedEvent(targetId, "x", "Spam", null, null, adminId));
        listener.onPostRemoved(new PostRemovedEvent(targetId, "x", "Spam", "admin@example.com", adminId, adminId));

        verify(sender, never()).send(anyString(), anyString(), anyString());
    }

    // ---- profiles ----

    @Test
    void photoRemoved_emailsThePerson() {
        listener.onProfileActioned(new ProfileActionedEvent(authorId, ProfileActionedEvent.Action.PHOTO_REMOVED,
                "tia", "Not a food photo", "tia@example.com", adminId));

        ReviewEmails.Email expected = RemovalEmails.photoRemoved("Not a food photo");
        verify(sender).send("tia@example.com", expected.subject(), expected.body());
    }

    @Test
    void usernameReset_emailsThePersonWithTheOldName() {
        listener.onProfileActioned(new ProfileActionedEvent(authorId, ProfileActionedEvent.Action.USERNAME_RESET,
                "tia.rude", "Offensive name", "tia@example.com", adminId));

        ReviewEmails.Email expected = RemovalEmails.usernameReset("tia.rude", "Offensive name");
        verify(sender).send("tia@example.com", expected.subject(), expected.body());
    }

    @Test
    void profileActioned_skipsNoEmailAndTheAdminThemself_andSwallowsFailures() {
        listener.onProfileActioned(new ProfileActionedEvent(authorId, ProfileActionedEvent.Action.PHOTO_REMOVED,
                "tia", "r", null, adminId));
        listener.onProfileActioned(new ProfileActionedEvent(adminId, ProfileActionedEvent.Action.USERNAME_RESET,
                "boss", "r", "admin@example.com", adminId));
        verify(sender, never()).send(anyString(), anyString(), anyString());

        doThrow(new IllegalStateException("smtp down")).when(sender).send(anyString(), anyString(), anyString());
        Logger logger = (Logger) LoggerFactory.getLogger(RemovalEmailListener.class);
        boolean additive = logger.isAdditive();
        logger.setAdditive(false);
        try {
            assertThatCode(() -> listener.onProfileActioned(new ProfileActionedEvent(authorId,
                    ProfileActionedEvent.Action.PHOTO_REMOVED, "tia", "r", "tia@example.com", adminId)))
                    .doesNotThrowAnyException();
        } finally {
            logger.setAdditive(additive);
        }
    }
}
