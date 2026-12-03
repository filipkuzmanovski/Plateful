package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.RetiredUsername;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RetiredUsernameRepository extends JpaRepository<RetiredUsername, String> {
}
