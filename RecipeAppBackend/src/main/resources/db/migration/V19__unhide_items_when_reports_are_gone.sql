-- A recipe, post or comment hidden by reports is shown again once it has no open report left because its
-- open reports were deleted. Reports are only ever deleted by cascade: a reporter's account is deleted
-- (auth.users -> users -> content_reports), or the item itself is deleted (an admin's Remove, the author's
-- own delete), in which case there is no row left to show. Dismiss closes reports (state 'dismissed') without
-- deleting them and clears hidden_at itself; deleting a closed report changes nothing here. Profile reports
-- hide nothing and are ignored (they name no recipe, post or comment).
--
-- Statement-level, so a person's whole set of reports is looked at once. Runs as the role doing the delete
-- (a cascade runs as the table owner), so no SECURITY DEFINER; names are schema-qualified and search_path is
-- fixed because Supabase Auth deletes accounts with search_path = auth.
CREATE FUNCTION public.unhide_items_without_open_reports()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = public, pg_temp
AS $$
BEGIN
    -- Each kind: lock the hidden items whose open reports went, in id order (recipes and posts before
    -- comments, the order reports and dismissals lock in), then, in a new statement that sees any report
    -- saved meanwhile, show the ones with no open report left.
    PERFORM 1 FROM public.recipes r
     WHERE r.hidden_at IS NOT NULL
       AND r.id IN (SELECT g.recipe_id FROM gone_reports g WHERE g.state = 'open')
     ORDER BY r.id
       FOR UPDATE OF r;
    UPDATE public.recipes r
       SET hidden_at = NULL
     WHERE r.hidden_at IS NOT NULL
       AND r.id IN (SELECT g.recipe_id FROM gone_reports g WHERE g.state = 'open')
       AND NOT EXISTS (SELECT 1 FROM public.content_reports c
                        WHERE c.recipe_id = r.id AND c.state = 'open');

    PERFORM 1 FROM public.posts p
     WHERE p.hidden_at IS NOT NULL
       AND p.id IN (SELECT g.post_id FROM gone_reports g WHERE g.state = 'open')
     ORDER BY p.id
       FOR UPDATE OF p;
    UPDATE public.posts p
       SET hidden_at = NULL
     WHERE p.hidden_at IS NOT NULL
       AND p.id IN (SELECT g.post_id FROM gone_reports g WHERE g.state = 'open')
       AND NOT EXISTS (SELECT 1 FROM public.content_reports c
                        WHERE c.post_id = p.id AND c.state = 'open');

    PERFORM 1 FROM public.recipe_comments rc
     WHERE rc.hidden_at IS NOT NULL
       AND rc.id IN (SELECT g.comment_id FROM gone_reports g WHERE g.state = 'open')
     ORDER BY rc.id
       FOR UPDATE OF rc;
    UPDATE public.recipe_comments rc
       SET hidden_at = NULL
     WHERE rc.hidden_at IS NOT NULL
       AND rc.id IN (SELECT g.comment_id FROM gone_reports g WHERE g.state = 'open')
       AND NOT EXISTS (SELECT 1 FROM public.content_reports c
                        WHERE c.comment_id = rc.id AND c.state = 'open');

    RETURN NULL;
END;
$$;

CREATE TRIGGER content_reports_unhide_after_delete
    AFTER DELETE ON public.content_reports
    REFERENCING OLD TABLE AS gone_reports
    FOR EACH STATEMENT
    EXECUTE FUNCTION public.unhide_items_without_open_reports();
