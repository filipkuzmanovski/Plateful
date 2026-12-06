package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lookups are by id (the Supabase auth user id, pulled from the JWT "sub" claim), which findById()
 * already covers; the one custom query reads the admin flag without loading the entity.
 */
public interface UserRepository extends JpaRepository<User, UUID> {

    /** True only when the user exists and users.is_admin is set; false for an unknown id. */
    @Query("select count(u) > 0 from User u where u.id = :id and u.isAdmin = true")
    boolean isAdmin(@Param("id") UUID id);

    /** Case-insensitive: usernames keep their capitals but "Filip" and "filip" are the same name. */
    @Query("select u from User u where lower(u.username) = lower(:username)")
    Optional<User> findByUsername(@Param("username") String username);

    /** Locks the user's row for the transaction, so per-user limits stay safe when requests arrive together. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findForUpdateById(UUID id);

    /**
     * A shared row lock (FOR SHARE): a profile report holds it while it snapshots the name and photo, so it waits
     * for an admin's Remove photo, Reset username or Dismiss (which take {@link #findForUpdateById}) and they
     * wait for it. Shared, so two people reporting each other at once cannot deadlock on their own rows.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<User> findForShareById(UUID id);

    /**
     * People search: usernames containing the pattern, case-insensitive, those starting with it first, then
     * alphabetical. {@code containsPattern} and {@code startsPattern} are LIKE patterns the caller built with
     * {@code !} as the escape character (see UserService.likeEscape). Leaves out people with no username, and,
     * when {@code blockViewer} is set, anyone in a block with that viewer either way. A null blockViewer matches
     * no block row, so it filters nothing (admins, anonymous).
     */
    @Query("""
            SELECT u FROM User u
            WHERE u.username IS NOT NULL
              AND lower(u.username) LIKE :containsPattern ESCAPE '!'
              AND NOT EXISTS (SELECT 1 FROM Block b
                              WHERE (b.id.blockerId = :blockViewer AND b.id.blockedId = u.id)
                                 OR (b.id.blockedId = :blockViewer AND b.id.blockerId = u.id))
            ORDER BY CASE WHEN lower(u.username) LIKE :startsPattern ESCAPE '!' THEN 0 ELSE 1 END,
                     lower(u.username), u.id
            """)
    List<User> searchByUsername(@Param("containsPattern") String containsPattern,
                                @Param("startsPattern") String startsPattern,
                                @Param("blockViewer") UUID blockViewer,
                                Pageable limit);
}
