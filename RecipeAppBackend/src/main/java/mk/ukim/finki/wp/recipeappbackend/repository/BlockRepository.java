package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.Block;
import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface BlockRepository extends JpaRepository<Block, BlockId> {

    /** True when either person has blocked the other. */
    @Query("""
            SELECT COUNT(b) > 0 FROM Block b
            WHERE (b.id.blockerId = :a AND b.id.blockedId = :b)
               OR (b.id.blockerId = :b AND b.id.blockedId = :a)
            """)
    boolean existsBetween(@Param("a") UUID a, @Param("b") UUID b);

    /** The people {@code blockerId} has blocked, newest block first. */
    @Query(value = """
            SELECT u FROM Block b, User u
            WHERE b.id.blockerId = :blockerId AND u.id = b.id.blockedId
            ORDER BY b.createdAt DESC, u.id
            """, countQuery = "SELECT COUNT(b) FROM Block b WHERE b.id.blockerId = :blockerId")
    Page<User> findBlockedBy(@Param("blockerId") UUID blockerId, Pageable pageable);

    /** The blocks, either direction, between {@code viewerId} and any of {@code otherIds}: one query for a page. */
    @Query("""
            SELECT b FROM Block b
            WHERE (b.id.blockerId = :viewerId AND b.id.blockedId IN :otherIds)
               OR (b.id.blockedId = :viewerId AND b.id.blockerId IN :otherIds)
            """)
    List<Block> findBetweenViewerAndAny(@Param("viewerId") UUID viewerId, @Param("otherIds") Collection<UUID> otherIds);
}
