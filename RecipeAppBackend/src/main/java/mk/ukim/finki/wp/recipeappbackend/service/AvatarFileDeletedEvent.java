package mk.ukim.finki.wp.recipeappbackend.service;

/** Published inside the transaction that replaces or clears an avatar; the old file is removed from storage after commit. */
public record AvatarFileDeletedEvent(String path) {
}
