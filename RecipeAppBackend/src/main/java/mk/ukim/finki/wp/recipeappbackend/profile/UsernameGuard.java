package mk.ukim.finki.wp.recipeappbackend.profile;

import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Public writes need a public name: a person who has not picked a username yet cannot post, comment, rate, react or report. */
@Component
public class UsernameGuard {

    private final UserRepository userRepository;

    public UsernameGuard(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public void require(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
        if (user.getUsername() == null) {
            throw new UsernameRequiredException();
        }
    }
}
