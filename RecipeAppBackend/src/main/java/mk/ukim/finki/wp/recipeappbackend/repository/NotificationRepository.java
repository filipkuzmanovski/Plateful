package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.Notification;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Reads notifications. Rows are written by {@code NotificationWriter}, not through this repository. */
public interface NotificationRepository extends JpaRepository<Notification, UUID> {
}
