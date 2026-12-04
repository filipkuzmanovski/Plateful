-- =========================================================
-- Plateful: Supabase Storage setup for profile photos
-- =========================================================
-- Run this ONCE in the Supabase SQL editor (Dashboard > SQL Editor).
-- It is NOT a Flyway migration: Flyway owns the public schema only.
-- Safe to run twice: the bucket insert updates the bucket settings if it
-- exists, and every policy is dropped before it is recreated.
--
-- Object path format: {userId}/{uuid}.{ext}, ext = jpg | webp
-- The bucket is public, so reading photos through their public URLs needs
-- no policy. The SELECT policy below is still REQUIRED for deletes: Storage
-- remove() needs both SELECT and DELETE on storage.objects. There is
-- deliberately no UPDATE policy: files are never overwritten, a changed
-- photo is a new file.

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'avatars',
    'avatars',
    true,
    204800,  -- 200 KB
    array['image/jpeg', 'image/webp']
)
on conflict (id) do update set
    public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "avatars insert own folder" on storage.objects;
create policy "avatars insert own folder"
    on storage.objects
    for insert
    to authenticated
    with check (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = auth.uid()::text
    );

drop policy if exists "avatars select own folder" on storage.objects;
create policy "avatars select own folder"
    on storage.objects
    for select
    to authenticated
    using (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = auth.uid()::text
    );

drop policy if exists "avatars delete own folder" on storage.objects;
create policy "avatars delete own folder"
    on storage.objects
    for delete
    to authenticated
    using (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = auth.uid()::text
    );
