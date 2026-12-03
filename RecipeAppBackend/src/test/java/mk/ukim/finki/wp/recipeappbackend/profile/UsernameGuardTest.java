package mk.ukim.finki.wp.recipeappbackend.profile;

import mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UsernameGuardTest {

    private final UserRepository users = mock(UserRepository.class);
    private final UsernameGuard guard = new UsernameGuard(users);
    private final UUID id = UUID.randomUUID();

    @Test
    void userWithoutUsername_isRefused() {
        when(users.findById(id)).thenReturn(Optional.of(User.builder().id(id).build()));

        assertThatThrownBy(() -> guard.require(id))
                .isExactlyInstanceOf(UsernameRequiredException.class)
                .hasMessage("Pick a username first.");
    }

    @Test
    void userWithUsername_passes() {
        when(users.findById(id)).thenReturn(Optional.of(User.builder().id(id).username("ana").build()));

        assertThatCode(() -> guard.require(id)).doesNotThrowAnyException();
    }
}
