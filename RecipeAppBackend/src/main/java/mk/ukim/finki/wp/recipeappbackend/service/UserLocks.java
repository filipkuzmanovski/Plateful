package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;

import java.util.UUID;

/**
 * Locks two user rows in a fixed order (smaller id first). Follow and block both take this before they
 * re-check state, so a follow(A, B) racing a block(B, A) cannot deadlock and the later one sees the earlier
 * one's result. Call it inside a transaction.
 */
final class UserLocks {

    private UserLocks() {
    }

    /** 404 when either user does not exist. */
    static void lockBoth(UserRepository users, UUID a, UUID b) {
        // Not UUID.compareTo, which compares the halves as signed longs; the hex text order is the plain one.
        UUID first = a.toString().compareTo(b.toString()) <= 0 ? a : b;
        UUID second = first.equals(a) ? b : a;
        users.findForUpdateById(first).orElseThrow(() -> new ResourceNotFoundException("User", first));
        users.findForUpdateById(second).orElseThrow(() -> new ResourceNotFoundException("User", second));
    }
}
