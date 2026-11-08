package mk.ukim.finki.wp.recipeappbackend.service;

/** Published inside the transaction that deletes a post; its files are removed from storage after commit. */
public record PostFilesDeletedEvent(String videoPath, String posterPath) {
}
