package mk.ukim.finki.wp.recipeappbackend.profile;

import mk.ukim.finki.wp.recipeappbackend.exception.InvalidAvatarException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AvatarPathsTest {

    private final AvatarPaths paths = new AvatarPaths("https://x/avatars");
    private final UUID me = UUID.randomUUID();
    private final UUID file = UUID.randomUUID();

    @Test
    void ownFolderWebpAndJpg_areValid() {
        assertThatCode(() -> paths.validate(me, me + "/" + file + ".webp")).doesNotThrowAnyException();
        assertThatCode(() -> paths.validate(me, me + "/" + file + ".jpg")).doesNotThrowAnyException();
    }

    @Test
    void otherFolder_traversal_wrongType_missingUuid_areInvalid() {
        UUID other = UUID.randomUUID();
        for (String bad : new String[]{
                other + "/" + file + ".webp",
                me + "/../" + other + "/" + file + ".webp",
                me + "/" + file + ".png",
                me + "/avatar.webp",
                me + "/" + file + ".webp/x",
                "",
                null}) {
            assertThatThrownBy(() -> paths.validate(me, bad))
                    .as("path %s", bad)
                    .isExactlyInstanceOf(InvalidAvatarException.class);
        }
    }
}
