-- ============================================================================
-- Nuvio Unified Supabase Schema (Companion: nuvio-mobile + nuvio TV)
-- Target: Postgres 17 (Supabase Free Plan compatible)
-- Idempotent: safe to re-run
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA extensions;

-- ============================================================================
-- 1. Core Tables
-- ============================================================================

CREATE TABLE IF NOT EXISTS public.linked_devices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    device_user_id uuid NOT NULL UNIQUE REFERENCES auth.users(id) ON DELETE CASCADE,
    device_name text,
    linked_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_linked_devices_owner_id ON public.linked_devices(owner_id);

CREATE TABLE IF NOT EXISTS public.sync_codes (
    code text PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    pin_hash text NOT NULL,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_sync_codes_owner_id ON public.sync_codes(owner_id);

CREATE TABLE IF NOT EXISTS public.registered_devices (
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    installation_id text NOT NULL,
    client_name text NOT NULL DEFAULT '',
    client_version text NOT NULL DEFAULT '',
    platform text NOT NULL DEFAULT '',
    device_name text NOT NULL DEFAULT '',
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, installation_id)
);

CREATE TABLE IF NOT EXISTS public.profiles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_index integer NOT NULL CHECK (profile_index >= 1 AND profile_index <= 12),
    name text NOT NULL DEFAULT '',
    avatar_color_hex text NOT NULL DEFAULT '#1E88E5',
    uses_primary_addons boolean NOT NULL DEFAULT false,
    uses_primary_plugins boolean NOT NULL DEFAULT false,
    avatar_id text,
    avatar_url text,
    profile_background_id text,
    profile_background_url text,
    pin_hash text,
    pin_failed_attempts integer NOT NULL DEFAULT 0,
    pin_locked_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, profile_index)
);
CREATE INDEX IF NOT EXISTS idx_profiles_user_id ON public.profiles(user_id);

CREATE TABLE IF NOT EXISTS public.addons (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    url text NOT NULL,
    name text DEFAULT '',
    enabled boolean NOT NULL DEFAULT true,
    sort_order integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, profile_id, url)
);
CREATE INDEX IF NOT EXISTS idx_addons_user_profile_order ON public.addons(user_id, profile_id, sort_order);

CREATE TABLE IF NOT EXISTS public.plugins (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    url text NOT NULL,
    name text DEFAULT '',
    enabled boolean NOT NULL DEFAULT true,
    sort_order integer NOT NULL DEFAULT 0,
    repo_type text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, profile_id, url)
);
CREATE INDEX IF NOT EXISTS idx_plugins_user_profile_order ON public.plugins(user_id, profile_id, sort_order);

CREATE TABLE IF NOT EXISTS public.library_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    content_id text NOT NULL,
    content_type text NOT NULL,
    name text NOT NULL DEFAULT '',
    poster text,
    poster_shape text NOT NULL DEFAULT 'POSTER',
    background text,
    logo text,
    description text,
    release_info text,
    imdb_rating real,
    genres text[] NOT NULL DEFAULT '{}'::text[],
    addon_base_url text,
    added_at bigint NOT NULL DEFAULT 0,
    status text,
    status_updated_at bigint,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, profile_id, content_id, content_type)
);
CREATE INDEX IF NOT EXISTS idx_library_items_user_profile_added
    ON public.library_items(user_id, profile_id, added_at DESC, content_id, content_type);

CREATE TABLE IF NOT EXISTS public.library_events (
    event_id bigserial PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL,
    operation text NOT NULL CHECK (operation IN ('upsert', 'delete')),
    content_id text NOT NULL,
    content_type text NOT NULL,
    name text NOT NULL DEFAULT '',
    poster text,
    poster_shape text NOT NULL DEFAULT 'POSTER',
    background text,
    logo text,
    description text,
    release_info text,
    imdb_rating real,
    genres text[] NOT NULL DEFAULT '{}'::text[],
    addon_base_url text,
    added_at bigint NOT NULL DEFAULT 0,
    status text,
    status_updated_at bigint,
    origin_client_id text,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_library_events_cursor
    ON public.library_events(user_id, profile_id, event_id);

CREATE TABLE IF NOT EXISTS public.watch_progress (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    progress_key text NOT NULL,
    content_id text NOT NULL,
    content_type text NOT NULL,
    video_id text NOT NULL DEFAULT '',
    season integer,
    episode integer,
    "position" bigint NOT NULL DEFAULT 0,
    duration bigint NOT NULL DEFAULT 0,
    last_watched bigint NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, profile_id, progress_key)
);
CREATE INDEX IF NOT EXISTS idx_watch_progress_user_profile_last
    ON public.watch_progress(user_id, profile_id, last_watched DESC);

CREATE TABLE IF NOT EXISTS public.watch_progress_events (
    event_id bigserial PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL,
    operation text NOT NULL CHECK (operation IN ('upsert', 'delete')),
    progress_key text NOT NULL,
    content_id text NOT NULL DEFAULT '',
    content_type text NOT NULL DEFAULT '',
    video_id text NOT NULL DEFAULT '',
    season integer,
    episode integer,
    "position" bigint NOT NULL DEFAULT 0,
    duration bigint NOT NULL DEFAULT 0,
    last_watched bigint NOT NULL DEFAULT 0,
    origin_client_id text,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_watch_progress_events_cursor
    ON public.watch_progress_events(user_id, profile_id, event_id);

CREATE TABLE IF NOT EXISTS public.watched_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    content_id text NOT NULL,
    content_type text NOT NULL,
    title text NOT NULL DEFAULT '',
    season integer,
    episode integer,
    watched_at bigint NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE NULLS NOT DISTINCT (user_id, profile_id, content_id, season, episode)
);
CREATE INDEX IF NOT EXISTS idx_watched_items_user_profile_watched
    ON public.watched_items(user_id, profile_id, watched_at DESC, content_id);

CREATE TABLE IF NOT EXISTS public.watched_item_events (
    event_id bigserial PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL,
    operation text NOT NULL CHECK (operation IN ('upsert', 'delete')),
    content_id text NOT NULL,
    content_type text NOT NULL DEFAULT '',
    title text NOT NULL DEFAULT '',
    season integer,
    episode integer,
    watched_at bigint NOT NULL DEFAULT 0,
    origin_client_id text,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_watched_item_events_cursor
    ON public.watched_item_events(user_id, profile_id, event_id);

CREATE TABLE IF NOT EXISTS public.collections (
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    collections_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, profile_id)
);

CREATE TABLE IF NOT EXISTS public.profile_settings_blobs (
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    platform text NOT NULL,
    settings_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, profile_id, platform)
);

CREATE TABLE IF NOT EXISTS public.calendar_series (
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    content_id text NOT NULL,
    content_type text NOT NULL DEFAULT 'series',
    name text NOT NULL DEFAULT '',
    poster text,
    background text,
    logo text,
    episodes jsonb NOT NULL DEFAULT '[]'::jsonb,
    fetched_at bigint NOT NULL DEFAULT 0,
    next_refresh_at bigint NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, profile_id, content_id, content_type)
);
CREATE INDEX IF NOT EXISTS idx_calendar_series_user_profile_updated
    ON public.calendar_series(user_id, profile_id, updated_at);

CREATE TABLE IF NOT EXISTS public.provider_credentials (
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    provider text NOT NULL,
    credential_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, profile_id, provider)
);

CREATE TABLE IF NOT EXISTS public.media_servers (
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id integer NOT NULL DEFAULT 1,
    servers_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, profile_id)
);

-- ============================================================================
-- 2. Helper Functions
-- ============================================================================

CREATE OR REPLACE FUNCTION public.effective_sync_user_id()
RETURNS uuid
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT COALESCE(
        (SELECT ld.owner_id
         FROM public.linked_devices ld
         WHERE ld.device_user_id = auth.uid()
         LIMIT 1),
        auth.uid()
    );
$$;

REVOKE ALL ON FUNCTION public.effective_sync_user_id() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.effective_sync_user_id() TO authenticated;

CREATE OR REPLACE FUNCTION public.require_sync_user_id()
RETURNS uuid
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'Not authenticated' USING ERRCODE = '28000';
    END IF;
    v_uid := public.effective_sync_user_id();
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Not authenticated' USING ERRCODE = '28000';
    END IF;
    RETURN v_uid;
END;
$$;

REVOKE ALL ON FUNCTION public.require_sync_user_id() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.require_sync_user_id() TO authenticated;

-- ============================================================================
-- 3. Row Level Security (RLS)
-- ============================================================================

ALTER TABLE public.linked_devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_codes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.registered_devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.addons ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.plugins ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.library_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.library_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watch_progress ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watch_progress_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watched_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watched_item_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.collections ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_settings_blobs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.calendar_series ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.provider_credentials ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.media_servers ENABLE ROW LEVEL SECURITY;

-- Direct SELECT policies for tables queried via PostgREST .from(...)
DROP POLICY IF EXISTS "addons_select_own" ON public.addons;
CREATE POLICY "addons_select_own" ON public.addons
    FOR SELECT TO authenticated
    USING (user_id = public.effective_sync_user_id());

DROP POLICY IF EXISTS "plugins_select_own" ON public.plugins;
CREATE POLICY "plugins_select_own" ON public.plugins
    FOR SELECT TO authenticated
    USING (user_id = public.effective_sync_user_id());

DROP POLICY IF EXISTS "linked_devices_select_own" ON public.linked_devices;
CREATE POLICY "linked_devices_select_own" ON public.linked_devices
    FOR SELECT TO authenticated
    USING (owner_id = public.effective_sync_user_id() OR device_user_id = auth.uid());

-- Table-level grants: authenticated users can read the 3 direct tables;
-- all mutations and private tables go strictly through SECURITY DEFINER RPCs.
REVOKE ALL ON TABLE public.linked_devices FROM anon, authenticated;
REVOKE ALL ON TABLE public.sync_codes FROM anon, authenticated;
REVOKE ALL ON TABLE public.registered_devices FROM anon, authenticated;
REVOKE ALL ON TABLE public.profiles FROM anon, authenticated;
REVOKE ALL ON TABLE public.addons FROM anon, authenticated;
REVOKE ALL ON TABLE public.plugins FROM anon, authenticated;
REVOKE ALL ON TABLE public.library_items FROM anon, authenticated;
REVOKE ALL ON TABLE public.library_events FROM anon, authenticated;
REVOKE ALL ON TABLE public.watch_progress FROM anon, authenticated;
REVOKE ALL ON TABLE public.watch_progress_events FROM anon, authenticated;
REVOKE ALL ON TABLE public.watched_items FROM anon, authenticated;
REVOKE ALL ON TABLE public.watched_item_events FROM anon, authenticated;
REVOKE ALL ON TABLE public.collections FROM anon, authenticated;
REVOKE ALL ON TABLE public.profile_settings_blobs FROM anon, authenticated;
REVOKE ALL ON TABLE public.calendar_series FROM anon, authenticated;
REVOKE ALL ON TABLE public.provider_credentials FROM anon, authenticated;
REVOKE ALL ON TABLE public.media_servers FROM anon, authenticated;

GRANT SELECT ON TABLE public.addons TO authenticated;
GRANT SELECT ON TABLE public.plugins TO authenticated;
GRANT SELECT ON TABLE public.linked_devices TO authenticated;

-- ============================================================================
-- 4. Auth, Device Registration & Sync-Code Linking RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.get_sync_owner()
RETURNS uuid
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT public.require_sync_user_id();
$$;

CREATE OR REPLACE FUNCTION public.register_current_device(
    p_installation_id text,
    p_client_name text DEFAULT '',
    p_client_version text DEFAULT '',
    p_platform text DEFAULT '',
    p_device_name text DEFAULT ''
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Not authenticated' USING ERRCODE = '28000';
    END IF;
    IF COALESCE(trim(p_installation_id), '') = '' THEN
        RETURN;
    END IF;

    INSERT INTO public.registered_devices (
        user_id, installation_id, client_name, client_version, platform, device_name, last_seen_at
    ) VALUES (
        v_uid,
        left(trim(p_installation_id), 128),
        left(COALESCE(p_client_name, ''), 120),
        left(COALESCE(p_client_version, ''), 64),
        left(COALESCE(p_platform, ''), 120),
        left(COALESCE(p_device_name, ''), 160),
        now()
    )
    ON CONFLICT (user_id, installation_id) DO UPDATE SET
        client_name = EXCLUDED.client_name,
        client_version = EXCLUDED.client_version,
        platform = EXCLUDED.platform,
        device_name = EXCLUDED.device_name,
        last_seen_at = now();
END;
$$;

CREATE OR REPLACE FUNCTION public.generate_sync_code(p_pin text)
RETURNS TABLE(code text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_code text;
    v_tries integer := 0;
BEGIN
    IF COALESCE(trim(p_pin), '') = '' THEN
        RAISE EXCEPTION 'PIN is required';
    END IF;

    DELETE FROM public.sync_codes
    WHERE owner_id = v_uid OR expires_at < now();

    LOOP
        v_tries := v_tries + 1;
        v_code := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 8));
        EXIT WHEN NOT EXISTS (SELECT 1 FROM public.sync_codes sc WHERE sc.code = v_code) OR v_tries >= 10;
    END LOOP;

    INSERT INTO public.sync_codes (code, owner_id, pin_hash, expires_at)
    VALUES (
        v_code,
        v_uid,
        extensions.crypt(trim(p_pin), extensions.gen_salt('bf')),
        now() + interval '24 hours'
    );

    RETURN QUERY SELECT v_code;
END;
$$;

CREATE OR REPLACE FUNCTION public.get_sync_code(p_pin text)
RETURNS TABLE(code text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_row public.sync_codes%ROWTYPE;
BEGIN
    SELECT * INTO v_row
    FROM public.sync_codes sc
    WHERE sc.owner_id = v_uid
      AND sc.expires_at > now()
    ORDER BY sc.created_at DESC
    LIMIT 1;

    IF NOT FOUND THEN
        RETURN;
    END IF;

    IF v_row.pin_hash = extensions.crypt(COALESCE(trim(p_pin), ''), v_row.pin_hash) THEN
        RETURN QUERY SELECT v_row.code;
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.claim_sync_code(
    p_code text,
    p_pin text,
    p_device_name text DEFAULT NULL
)
RETURNS TABLE(result_owner_id uuid, success boolean, message text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
    v_device_uid uuid := auth.uid();
    v_row public.sync_codes%ROWTYPE;
BEGIN
    IF v_device_uid IS NULL THEN
        RAISE EXCEPTION 'Not authenticated' USING ERRCODE = '28000';
    END IF;

    SELECT * INTO v_row
    FROM public.sync_codes sc
    WHERE upper(sc.code) = upper(trim(COALESCE(p_code, '')))
    LIMIT 1;

    IF NOT FOUND OR v_row.expires_at < now() THEN
        RETURN QUERY SELECT NULL::uuid, false, 'Invalid or expired sync code';
        RETURN;
    END IF;

    IF v_row.pin_hash <> extensions.crypt(COALESCE(trim(p_pin), ''), v_row.pin_hash) THEN
        RETURN QUERY SELECT NULL::uuid, false, 'Incorrect PIN';
        RETURN;
    END IF;

    IF v_row.owner_id = v_device_uid THEN
        RETURN QUERY SELECT v_row.owner_id, true, 'Already using this account';
        RETURN;
    END IF;

    INSERT INTO public.linked_devices (owner_id, device_user_id, device_name, linked_at)
    VALUES (v_row.owner_id, v_device_uid, left(NULLIF(trim(COALESCE(p_device_name, '')), ''), 160), now())
    ON CONFLICT (device_user_id) DO UPDATE SET
        owner_id = EXCLUDED.owner_id,
        device_name = EXCLUDED.device_name,
        linked_at = now();

    RETURN QUERY SELECT v_row.owner_id, true, 'Device linked successfully';
END;
$$;

CREATE OR REPLACE FUNCTION public.unlink_device(p_device_user_id uuid)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
BEGIN
    DELETE FROM public.linked_devices
    WHERE device_user_id = p_device_user_id
      AND (owner_id = v_uid OR device_user_id = auth.uid());
END;
$$;

CREATE OR REPLACE FUNCTION public.get_sync_overview()
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_addons jsonb;
    v_plugins jsonb;
    v_library jsonb;
    v_progress jsonb;
    v_watched jsonb;
    v_profiles jsonb;
BEGIN
    SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb) INTO v_addons
    FROM (SELECT profile_id, count(*)::int AS cnt FROM public.addons WHERE user_id = v_uid GROUP BY profile_id) t;

    SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb) INTO v_plugins
    FROM (SELECT profile_id, count(*)::int AS cnt FROM public.plugins WHERE user_id = v_uid GROUP BY profile_id) t;

    SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb) INTO v_library
    FROM (SELECT profile_id, count(*)::int AS cnt FROM public.library_items WHERE user_id = v_uid GROUP BY profile_id) t;

    SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb) INTO v_progress
    FROM (SELECT profile_id, count(*)::int AS cnt FROM public.watch_progress WHERE user_id = v_uid GROUP BY profile_id) t;

    SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb) INTO v_watched
    FROM (SELECT profile_id, count(*)::int AS cnt FROM public.watched_items WHERE user_id = v_uid GROUP BY profile_id) t;

    SELECT COALESCE(jsonb_object_agg(profile_index::text, jsonb_build_object('name', name, 'color', avatar_color_hex)), '{}'::jsonb)
    INTO v_profiles
    FROM public.profiles WHERE user_id = v_uid;

    RETURN jsonb_build_object(
        'addons', v_addons,
        'plugins', v_plugins,
        'library_items', v_library,
        'watch_progress', v_progress,
        'watched_items', v_watched,
        'profiles', v_profiles
    );
END;
$$;

-- ============================================================================
-- 5. Addons & Plugins Sync RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.sync_push_addons(
    p_profile_id integer,
    p_addons jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
BEGIN
    DELETE FROM public.addons
    WHERE user_id = v_uid AND profile_id = p_profile_id;

    IF p_addons IS NULL OR jsonb_typeof(p_addons) <> 'array' THEN
        RETURN;
    END IF;

    INSERT INTO public.addons (user_id, profile_id, url, name, enabled, sort_order, updated_at)
    SELECT DISTINCT ON (trim(elem->>'url'))
        v_uid,
        p_profile_id,
        trim(elem->>'url'),
        COALESCE(elem->>'name', ''),
        COALESCE((elem->>'enabled')::boolean, true),
        COALESCE((elem->>'sort_order')::integer, (ord - 1)::integer),
        now()
    FROM jsonb_array_elements(p_addons) WITH ORDINALITY AS arr(elem, ord)
    WHERE COALESCE(trim(elem->>'url'), '') <> ''
    ORDER BY trim(elem->>'url'), COALESCE((elem->>'sort_order')::integer, (ord - 1)::integer) ASC;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_plugins(
    p_profile_id integer,
    p_plugins jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
BEGIN
    DELETE FROM public.plugins
    WHERE user_id = v_uid AND profile_id = p_profile_id;

    IF p_plugins IS NULL OR jsonb_typeof(p_plugins) <> 'array' THEN
        RETURN;
    END IF;

    INSERT INTO public.plugins (user_id, profile_id, url, name, enabled, sort_order, repo_type, updated_at)
    SELECT DISTINCT ON (trim(elem->>'url'))
        v_uid,
        p_profile_id,
        trim(elem->>'url'),
        COALESCE(elem->>'name', ''),
        COALESCE((elem->>'enabled')::boolean, true),
        COALESCE((elem->>'sort_order')::integer, (ord - 1)::integer),
        NULLIF(elem->>'repo_type', ''),
        now()
    FROM jsonb_array_elements(p_plugins) WITH ORDINALITY AS arr(elem, ord)
    WHERE COALESCE(trim(elem->>'url'), '') <> ''
    ORDER BY trim(elem->>'url'), COALESCE((elem->>'sort_order')::integer, (ord - 1)::integer) ASC;
END;
$$;

-- ============================================================================
-- 6. Library (Bookmarks / Lists) Sync RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.sync_get_library_delta_cursor(p_profile_id integer)
RETURNS bigint
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT COALESCE(MAX(event_id), 0)::bigint
    FROM public.library_events
    WHERE user_id = public.require_sync_user_id()
      AND profile_id = p_profile_id;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_library(
    p_profile_id integer,
    p_limit integer DEFAULT 500,
    p_offset integer DEFAULT 0
)
RETURNS TABLE(
    id uuid,
    user_id uuid,
    content_id text,
    content_type text,
    name text,
    poster text,
    poster_shape text,
    background text,
    logo text,
    description text,
    release_info text,
    imdb_rating real,
    genres text[],
    addon_base_url text,
    added_at bigint,
    profile_id integer,
    status text,
    status_updated_at bigint
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        li.id, li.user_id, li.content_id, li.content_type, li.name, li.poster,
        li.poster_shape, li.background, li.logo, li.description, li.release_info,
        li.imdb_rating, li.genres, li.addon_base_url, li.added_at, li.profile_id,
        li.status, li.status_updated_at
    FROM public.library_items li
    WHERE li.user_id = public.require_sync_user_id()
      AND li.profile_id = p_profile_id
    ORDER BY li.added_at DESC, li.content_id ASC, li.content_type ASC
    LIMIT GREATEST(COALESCE(p_limit, 500), 1)
    OFFSET GREATEST(COALESCE(p_offset, 0), 0);
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_library_delta(
    p_profile_id integer,
    p_since_event_id bigint,
    p_limit integer DEFAULT 500
)
RETURNS TABLE(
    event_id bigint,
    operation text,
    content_id text,
    content_type text,
    name text,
    poster text,
    poster_shape text,
    background text,
    logo text,
    description text,
    release_info text,
    imdb_rating real,
    genres text[],
    addon_base_url text,
    added_at bigint,
    status text,
    status_updated_at bigint
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        le.event_id, le.operation, le.content_id, le.content_type, le.name, le.poster,
        le.poster_shape, le.background, le.logo, le.description, le.release_info,
        le.imdb_rating, le.genres, le.addon_base_url, le.added_at, le.status,
        le.status_updated_at
    FROM public.library_events le
    WHERE le.user_id = public.require_sync_user_id()
      AND le.profile_id = p_profile_id
      AND le.event_id > COALESCE(p_since_event_id, 0)
    ORDER BY le.event_id ASC
    LIMIT GREATEST(COALESCE(p_limit, 500), 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_push_library_items(
    p_profile_id integer,
    p_items jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_item jsonb;
    v_content_id text;
    v_content_type text;
    v_genres text[];
    v_row public.library_items%ROWTYPE;
BEGIN
    IF p_items IS NULL OR jsonb_typeof(p_items) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_items)
    LOOP
        v_content_id := COALESCE(trim(v_item->>'content_id'), '');
        v_content_type := COALESCE(trim(v_item->>'content_type'), '');
        IF v_content_id = '' OR v_content_type = '' THEN
            CONTINUE;
        END IF;

        IF jsonb_typeof(v_item->'genres') = 'array' THEN
            SELECT COALESCE(array_agg(g), '{}'::text[]) INTO v_genres
            FROM jsonb_array_elements_text(v_item->'genres') AS g;
        ELSE
            v_genres := '{}'::text[];
        END IF;

        INSERT INTO public.library_items (
            user_id, profile_id, content_id, content_type, name, poster, poster_shape,
            background, logo, description, release_info, imdb_rating, genres,
            addon_base_url, added_at, status, status_updated_at, updated_at
        ) VALUES (
            v_uid,
            p_profile_id,
            v_content_id,
            v_content_type,
            COALESCE(v_item->>'name', ''),
            NULLIF(v_item->>'poster', ''),
            COALESCE(NULLIF(v_item->>'poster_shape', ''), 'POSTER'),
            NULLIF(v_item->>'background', ''),
            NULLIF(v_item->>'logo', ''),
            NULLIF(v_item->>'description', ''),
            NULLIF(v_item->>'release_info', ''),
            NULLIF(v_item->>'imdb_rating', '')::real,
            v_genres,
            NULLIF(v_item->>'addon_base_url', ''),
            COALESCE(NULLIF(v_item->>'added_at', '')::bigint, 0),
            NULLIF(v_item->>'status', ''),
            NULLIF(v_item->>'status_updated_at', '')::bigint,
            now()
        )
        ON CONFLICT (user_id, profile_id, content_id, content_type) DO UPDATE SET
            name = COALESCE(NULLIF(EXCLUDED.name, ''), public.library_items.name),
            poster = COALESCE(EXCLUDED.poster, public.library_items.poster),
            poster_shape = EXCLUDED.poster_shape,
            background = COALESCE(EXCLUDED.background, public.library_items.background),
            logo = COALESCE(EXCLUDED.logo, public.library_items.logo),
            description = COALESCE(EXCLUDED.description, public.library_items.description),
            release_info = COALESCE(EXCLUDED.release_info, public.library_items.release_info),
            imdb_rating = COALESCE(EXCLUDED.imdb_rating, public.library_items.imdb_rating),
            genres = CASE WHEN cardinality(EXCLUDED.genres) > 0 THEN EXCLUDED.genres ELSE public.library_items.genres END,
            addon_base_url = COALESCE(EXCLUDED.addon_base_url, public.library_items.addon_base_url),
            added_at = CASE WHEN EXCLUDED.added_at > 0 THEN EXCLUDED.added_at ELSE public.library_items.added_at END,
            status = CASE
                WHEN EXCLUDED.status_updated_at IS NOT NULL
                     AND (public.library_items.status_updated_at IS NULL OR EXCLUDED.status_updated_at >= public.library_items.status_updated_at)
                THEN EXCLUDED.status
                WHEN public.library_items.status_updated_at IS NULL
                THEN COALESCE(EXCLUDED.status, public.library_items.status)
                ELSE public.library_items.status
            END,
            status_updated_at = CASE
                WHEN EXCLUDED.status_updated_at IS NOT NULL
                     AND (public.library_items.status_updated_at IS NULL OR EXCLUDED.status_updated_at >= public.library_items.status_updated_at)
                THEN EXCLUDED.status_updated_at
                ELSE public.library_items.status_updated_at
            END,
            updated_at = now()
        RETURNING * INTO v_row;

        INSERT INTO public.library_events (
            user_id, profile_id, operation, content_id, content_type, name, poster,
            poster_shape, background, logo, description, release_info, imdb_rating,
            genres, addon_base_url, added_at, status, status_updated_at, origin_client_id
        ) VALUES (
            v_uid, p_profile_id, 'upsert', v_row.content_id, v_row.content_type, v_row.name,
            v_row.poster, v_row.poster_shape, v_row.background, v_row.logo, v_row.description,
            v_row.release_info, v_row.imdb_rating, v_row.genres, v_row.addon_base_url,
            v_row.added_at, v_row.status, v_row.status_updated_at, p_origin_client_id
        );
    END LOOP;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_library_items(
    p_profile_id integer,
    p_keys jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_key jsonb;
    v_content_id text;
    v_content_type text;
BEGIN
    IF p_keys IS NULL OR jsonb_typeof(p_keys) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_key IN SELECT value FROM jsonb_array_elements(p_keys)
    LOOP
        v_content_id := COALESCE(trim(v_key->>'content_id'), '');
        v_content_type := COALESCE(trim(v_key->>'content_type'), '');
        IF v_content_id = '' OR v_content_type = '' THEN
            CONTINUE;
        END IF;

        DELETE FROM public.library_items
        WHERE user_id = v_uid
          AND profile_id = p_profile_id
          AND content_id = v_content_id
          AND content_type = v_content_type;

        INSERT INTO public.library_events (
            user_id, profile_id, operation, content_id, content_type, origin_client_id
        ) VALUES (
            v_uid, p_profile_id, 'delete', v_content_id, v_content_type, p_origin_client_id
        );
    END LOOP;
END;
$$;

-- ============================================================================
-- 7. Watch Progress Sync RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.sync_get_watch_progress_delta_cursor(p_profile_id integer)
RETURNS bigint
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT COALESCE(MAX(event_id), 0)::bigint
    FROM public.watch_progress_events
    WHERE user_id = public.require_sync_user_id()
      AND profile_id = p_profile_id;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watch_progress(
    p_profile_id integer,
    p_since_last_watched bigint DEFAULT NULL,
    p_limit integer DEFAULT NULL
)
RETURNS TABLE(
    id uuid,
    user_id uuid,
    content_id text,
    content_type text,
    video_id text,
    season integer,
    episode integer,
    "position" bigint,
    duration bigint,
    last_watched bigint,
    progress_key text,
    profile_id integer
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        wp.id, wp.user_id, wp.content_id, wp.content_type, wp.video_id,
        wp.season, wp.episode, wp."position", wp.duration, wp.last_watched,
        wp.progress_key, wp.profile_id
    FROM public.watch_progress wp
    WHERE wp.user_id = public.require_sync_user_id()
      AND wp.profile_id = p_profile_id
      AND (p_since_last_watched IS NULL OR wp.last_watched >= p_since_last_watched)
    ORDER BY wp.last_watched DESC
    LIMIT COALESCE(NULLIF(p_limit, 0), 10000);
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watch_progress_delta(
    p_profile_id integer,
    p_since_event_id bigint,
    p_limit integer DEFAULT 900
)
RETURNS TABLE(
    event_id bigint,
    operation text,
    progress_key text,
    content_id text,
    content_type text,
    video_id text,
    season integer,
    episode integer,
    "position" bigint,
    duration bigint,
    last_watched bigint
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        wpe.event_id, wpe.operation, wpe.progress_key, wpe.content_id,
        wpe.content_type, wpe.video_id, wpe.season, wpe.episode,
        wpe."position", wpe.duration, wpe.last_watched
    FROM public.watch_progress_events wpe
    WHERE wpe.user_id = public.require_sync_user_id()
      AND wpe.profile_id = p_profile_id
      AND wpe.event_id > COALESCE(p_since_event_id, 0)
    ORDER BY wpe.event_id ASC
    LIMIT GREATEST(COALESCE(p_limit, 900), 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_push_watch_progress(
    p_profile_id integer,
    p_entries jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_entry jsonb;
    v_key text;
    v_row public.watch_progress%ROWTYPE;
BEGIN
    IF p_entries IS NULL OR jsonb_typeof(p_entries) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_entry IN SELECT value FROM jsonb_array_elements(p_entries)
    LOOP
        v_key := COALESCE(trim(v_entry->>'progress_key'), '');
        IF v_key = '' THEN
            v_key := COALESCE(v_entry->>'content_id', '')
                || CASE
                    WHEN NULLIF(v_entry->>'season', '') IS NOT NULL AND NULLIF(v_entry->>'episode', '') IS NOT NULL
                    THEN ':s' || (v_entry->>'season') || 'e' || (v_entry->>'episode')
                    ELSE ''
                END;
        END IF;
        IF v_key = '' THEN
            CONTINUE;
        END IF;

        INSERT INTO public.watch_progress (
            user_id, profile_id, progress_key, content_id, content_type, video_id,
            season, episode, "position", duration, last_watched, updated_at
        ) VALUES (
            v_uid,
            p_profile_id,
            v_key,
            COALESCE(v_entry->>'content_id', ''),
            COALESCE(v_entry->>'content_type', ''),
            COALESCE(v_entry->>'video_id', ''),
            NULLIF(v_entry->>'season', '')::integer,
            NULLIF(v_entry->>'episode', '')::integer,
            COALESCE(NULLIF(v_entry->>'position', '')::bigint, 0),
            COALESCE(NULLIF(v_entry->>'duration', '')::bigint, 0),
            COALESCE(NULLIF(v_entry->>'last_watched', '')::bigint, 0),
            now()
        )
        ON CONFLICT (user_id, profile_id, progress_key) DO UPDATE SET
            content_id = EXCLUDED.content_id,
            content_type = EXCLUDED.content_type,
            video_id = EXCLUDED.video_id,
            season = EXCLUDED.season,
            episode = EXCLUDED.episode,
            "position" = CASE WHEN EXCLUDED.last_watched >= public.watch_progress.last_watched THEN EXCLUDED."position" ELSE public.watch_progress."position" END,
            duration = CASE WHEN EXCLUDED.last_watched >= public.watch_progress.last_watched THEN EXCLUDED.duration ELSE public.watch_progress.duration END,
            last_watched = GREATEST(EXCLUDED.last_watched, public.watch_progress.last_watched),
            updated_at = now()
        RETURNING * INTO v_row;

        INSERT INTO public.watch_progress_events (
            user_id, profile_id, operation, progress_key, content_id, content_type,
            video_id, season, episode, "position", duration, last_watched, origin_client_id
        ) VALUES (
            v_uid, p_profile_id, 'upsert', v_row.progress_key, v_row.content_id,
            v_row.content_type, v_row.video_id, v_row.season, v_row.episode,
            v_row."position", v_row.duration, v_row.last_watched, p_origin_client_id
        );
    END LOOP;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_watch_progress(
    p_profile_id integer,
    p_keys jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_key text;
    v_deleted public.watch_progress%ROWTYPE;
BEGIN
    IF p_keys IS NULL OR jsonb_typeof(p_keys) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_key IN SELECT value FROM jsonb_array_elements_text(p_keys)
    LOOP
        IF COALESCE(trim(v_key), '') = '' THEN
            CONTINUE;
        END IF;

        DELETE FROM public.watch_progress
        WHERE user_id = v_uid
          AND profile_id = p_profile_id
          AND progress_key = v_key
        RETURNING * INTO v_deleted;

        INSERT INTO public.watch_progress_events (
            user_id, profile_id, operation, progress_key, content_id, content_type,
            video_id, season, episode, "position", duration, last_watched, origin_client_id
        ) VALUES (
            v_uid, p_profile_id, 'delete', v_key,
            COALESCE(v_deleted.content_id, ''), COALESCE(v_deleted.content_type, ''),
            COALESCE(v_deleted.video_id, ''), v_deleted.season, v_deleted.episode,
            0, 0, 0, p_origin_client_id
        );
    END LOOP;
END;
$$;

-- ============================================================================
-- 8. Watched Items Sync RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.sync_get_watched_items_delta_cursor(p_profile_id integer)
RETURNS bigint
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT COALESCE(MAX(event_id), 0)::bigint
    FROM public.watched_item_events
    WHERE user_id = public.require_sync_user_id()
      AND profile_id = p_profile_id;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watched_items(
    p_profile_id integer,
    p_page integer DEFAULT 1,
    p_page_size integer DEFAULT 900
)
RETURNS TABLE(
    id uuid,
    user_id uuid,
    content_id text,
    content_type text,
    title text,
    season integer,
    episode integer,
    watched_at bigint,
    profile_id integer
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        wi.id, wi.user_id, wi.content_id, wi.content_type, wi.title,
        wi.season, wi.episode, wi.watched_at, wi.profile_id
    FROM public.watched_items wi
    WHERE wi.user_id = public.require_sync_user_id()
      AND wi.profile_id = p_profile_id
    ORDER BY wi.watched_at DESC, wi.content_id ASC
    LIMIT GREATEST(COALESCE(p_page_size, 900), 1)
    OFFSET (GREATEST(COALESCE(p_page, 1), 1) - 1) * GREATEST(COALESCE(p_page_size, 900), 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watched_items_delta(
    p_profile_id integer,
    p_since_event_id bigint,
    p_limit integer DEFAULT 900
)
RETURNS TABLE(
    event_id bigint,
    operation text,
    content_id text,
    content_type text,
    title text,
    season integer,
    episode integer,
    watched_at bigint
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        wie.event_id, wie.operation, wie.content_id, wie.content_type,
        wie.title, wie.season, wie.episode, wie.watched_at
    FROM public.watched_item_events wie
    WHERE wie.user_id = public.require_sync_user_id()
      AND wie.profile_id = p_profile_id
      AND wie.event_id > COALESCE(p_since_event_id, 0)
    ORDER BY wie.event_id ASC
    LIMIT GREATEST(COALESCE(p_limit, 900), 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_push_watched_items(
    p_profile_id integer,
    p_items jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_item jsonb;
    v_content_id text;
    v_row public.watched_items%ROWTYPE;
BEGIN
    IF p_items IS NULL OR jsonb_typeof(p_items) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_items)
    LOOP
        v_content_id := COALESCE(trim(v_item->>'content_id'), '');
        IF v_content_id = '' THEN
            CONTINUE;
        END IF;

        INSERT INTO public.watched_items (
            user_id, profile_id, content_id, content_type, title, season, episode, watched_at, updated_at
        ) VALUES (
            v_uid,
            p_profile_id,
            v_content_id,
            COALESCE(v_item->>'content_type', ''),
            COALESCE(v_item->>'title', ''),
            NULLIF(v_item->>'season', '')::integer,
            NULLIF(v_item->>'episode', '')::integer,
            COALESCE(NULLIF(v_item->>'watched_at', '')::bigint, 0),
            now()
        )
        ON CONFLICT (user_id, profile_id, content_id, season, episode) DO UPDATE SET
            content_type = COALESCE(NULLIF(EXCLUDED.content_type, ''), public.watched_items.content_type),
            title = COALESCE(NULLIF(EXCLUDED.title, ''), public.watched_items.title),
            watched_at = GREATEST(EXCLUDED.watched_at, public.watched_items.watched_at),
            updated_at = now()
        RETURNING * INTO v_row;

        INSERT INTO public.watched_item_events (
            user_id, profile_id, operation, content_id, content_type, title,
            season, episode, watched_at, origin_client_id
        ) VALUES (
            v_uid, p_profile_id, 'upsert', v_row.content_id, v_row.content_type,
            v_row.title, v_row.season, v_row.episode, v_row.watched_at, p_origin_client_id
        );
    END LOOP;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_watched_items(
    p_profile_id integer,
    p_keys jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_key jsonb;
    v_content_id text;
    v_season integer;
    v_episode integer;
    v_deleted public.watched_items%ROWTYPE;
BEGIN
    IF p_keys IS NULL OR jsonb_typeof(p_keys) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_key IN SELECT value FROM jsonb_array_elements(p_keys)
    LOOP
        v_content_id := COALESCE(trim(v_key->>'content_id'), '');
        IF v_content_id = '' THEN
            CONTINUE;
        END IF;
        v_season := NULLIF(v_key->>'season', '')::integer;
        v_episode := NULLIF(v_key->>'episode', '')::integer;

        DELETE FROM public.watched_items
        WHERE user_id = v_uid
          AND profile_id = p_profile_id
          AND content_id = v_content_id
          AND season IS NOT DISTINCT FROM v_season
          AND episode IS NOT DISTINCT FROM v_episode
        RETURNING * INTO v_deleted;

        INSERT INTO public.watched_item_events (
            user_id, profile_id, operation, content_id, content_type,
            title, season, episode, watched_at, origin_client_id
        ) VALUES (
            v_uid, p_profile_id, 'delete', v_content_id,
            COALESCE(v_deleted.content_type, ''), COALESCE(v_deleted.title, ''),
            v_season, v_episode, 0, p_origin_client_id
        );
    END LOOP;
END;
$$;

-- ============================================================================
-- 9. Collections, Home Catalog Settings & Calendar RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.sync_pull_collections(p_profile_id integer)
RETURNS TABLE(profile_id integer, collections_json jsonb, updated_at timestamptz)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT c.profile_id, c.collections_json, c.updated_at
    FROM public.collections c
    WHERE c.user_id = public.require_sync_user_id()
      AND c.profile_id = p_profile_id;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_collections(
    p_profile_id integer,
    p_collections_json jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
BEGIN
    INSERT INTO public.collections (user_id, profile_id, collections_json, updated_at)
    VALUES (
        v_uid,
        p_profile_id,
        CASE WHEN p_collections_json IS NULL OR jsonb_typeof(p_collections_json) = 'null' THEN '[]'::jsonb ELSE p_collections_json END,
        now()
    )
    ON CONFLICT (user_id, profile_id) DO UPDATE SET
        collections_json = EXCLUDED.collections_json,
        updated_at = now();
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_home_catalog_settings(
    p_profile_id integer,
    p_platform text DEFAULT 'home_catalog_shared'
)
RETURNS TABLE(profile_id integer, settings_json jsonb, updated_at timestamptz)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT b.profile_id, b.settings_json, b.updated_at
    FROM public.profile_settings_blobs b
    WHERE b.user_id = public.require_sync_user_id()
      AND b.profile_id = p_profile_id
      AND b.platform = COALESCE(NULLIF(trim(p_platform), ''), 'home_catalog_shared');
$$;

CREATE OR REPLACE FUNCTION public.sync_push_home_catalog_settings(
    p_profile_id integer,
    p_platform text,
    p_settings_json jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_platform text := COALESCE(NULLIF(trim(p_platform), ''), 'home_catalog_shared');
BEGIN
    INSERT INTO public.profile_settings_blobs (user_id, profile_id, platform, settings_json, updated_at)
    VALUES (v_uid, p_profile_id, v_platform, COALESCE(p_settings_json, '{}'::jsonb), now())
    ON CONFLICT (user_id, profile_id, platform) DO UPDATE SET
        settings_json = EXCLUDED.settings_json,
        updated_at = now();
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_calendar_series(
    p_profile_id integer,
    p_since text DEFAULT NULL
)
RETURNS TABLE(
    content_id text,
    content_type text,
    name text,
    poster text,
    background text,
    logo text,
    episodes jsonb,
    fetched_at bigint,
    next_refresh_at bigint,
    updated_at timestamptz
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        cs.content_id, cs.content_type, cs.name, cs.poster, cs.background, cs.logo,
        cs.episodes, cs.fetched_at, cs.next_refresh_at, cs.updated_at
    FROM public.calendar_series cs
    WHERE cs.user_id = public.require_sync_user_id()
      AND cs.profile_id = p_profile_id
      AND (p_since IS NULL OR trim(p_since) = '' OR cs.updated_at >= trim(p_since)::timestamptz)
    ORDER BY cs.updated_at ASC;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_calendar_series(
    p_profile_id integer,
    p_series jsonb
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_item jsonb;
    v_content_id text;
BEGIN
    IF p_series IS NULL OR jsonb_typeof(p_series) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_series)
    LOOP
        v_content_id := COALESCE(trim(v_item->>'content_id'), '');
        IF v_content_id = '' THEN
            CONTINUE;
        END IF;

        INSERT INTO public.calendar_series (
            user_id, profile_id, content_id, content_type, name, poster, background, logo,
            episodes, fetched_at, next_refresh_at, updated_at
        ) VALUES (
            v_uid,
            p_profile_id,
            v_content_id,
            COALESCE(NULLIF(trim(v_item->>'content_type'), ''), 'series'),
            COALESCE(v_item->>'name', ''),
            NULLIF(v_item->>'poster', ''),
            NULLIF(v_item->>'background', ''),
            NULLIF(v_item->>'logo', ''),
            COALESCE(v_item->'episodes', '[]'::jsonb),
            COALESCE(NULLIF(v_item->>'fetched_at', '')::bigint, 0),
            COALESCE(NULLIF(v_item->>'next_refresh_at', '')::bigint, 0),
            now()
        )
        ON CONFLICT (user_id, profile_id, content_id, content_type) DO UPDATE SET
            name = EXCLUDED.name,
            poster = COALESCE(EXCLUDED.poster, public.calendar_series.poster),
            background = COALESCE(EXCLUDED.background, public.calendar_series.background),
            logo = COALESCE(EXCLUDED.logo, public.calendar_series.logo),
            episodes = EXCLUDED.episodes,
            fetched_at = EXCLUDED.fetched_at,
            next_refresh_at = EXCLUDED.next_refresh_at,
            updated_at = now();
    END LOOP;
END;
$$;

-- ============================================================================
-- 10. Profile Settings Blob, Provider Credentials & Media Servers RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.sync_pull_profile_settings_blob(
    p_profile_id integer,
    p_platform text
)
RETURNS TABLE(profile_id integer, settings_json jsonb, updated_at timestamptz)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT b.profile_id, b.settings_json, b.updated_at
    FROM public.profile_settings_blobs b
    WHERE b.user_id = public.require_sync_user_id()
      AND b.profile_id = p_profile_id
      AND b.platform = trim(COALESCE(p_platform, ''));
$$;

CREATE OR REPLACE FUNCTION public.sync_push_profile_settings_blob(
    p_profile_id integer,
    p_platform text,
    p_settings_json jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_platform text := trim(COALESCE(p_platform, ''));
BEGIN
    IF v_platform = '' THEN
        RAISE EXCEPTION 'p_platform is required';
    END IF;

    INSERT INTO public.profile_settings_blobs (user_id, profile_id, platform, settings_json, updated_at)
    VALUES (v_uid, p_profile_id, v_platform, COALESCE(p_settings_json, '{}'::jsonb), now())
    ON CONFLICT (user_id, profile_id, platform) DO UPDATE SET
        settings_json = EXCLUDED.settings_json,
        updated_at = now();
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_provider_credentials(p_profile_id integer)
RETURNS TABLE(provider text, credential_json jsonb, updated_at timestamptz)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT pc.provider, pc.credential_json, pc.updated_at
    FROM public.provider_credentials pc
    WHERE pc.user_id = public.require_sync_user_id()
      AND pc.profile_id = p_profile_id
    ORDER BY pc.provider ASC;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_provider_credentials(
    p_profile_id integer,
    p_credentials jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_item jsonb;
    v_provider text;
BEGIN
    IF p_credentials IS NULL OR jsonb_typeof(p_credentials) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_credentials)
    LOOP
        v_provider := lower(trim(COALESCE(v_item->>'provider', '')));
        IF v_provider = '' THEN
            CONTINUE;
        END IF;

        IF v_item->'credential_json' IS NULL
           OR jsonb_typeof(v_item->'credential_json') = 'null'
           OR v_item->'credential_json' = '{}'::jsonb THEN
            DELETE FROM public.provider_credentials
            WHERE user_id = v_uid AND profile_id = p_profile_id AND provider = v_provider;
        ELSE
            INSERT INTO public.provider_credentials (user_id, profile_id, provider, credential_json, updated_at)
            VALUES (v_uid, p_profile_id, v_provider, v_item->'credential_json', now())
            ON CONFLICT (user_id, profile_id, provider) DO UPDATE SET
                credential_json = EXCLUDED.credential_json,
                updated_at = now();
        END IF;
    END LOOP;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_seed_provider_credentials(
    p_profile_id integer,
    p_credentials jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_item jsonb;
    v_provider text;
BEGIN
    IF p_credentials IS NULL OR jsonb_typeof(p_credentials) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_credentials)
    LOOP
        v_provider := lower(trim(COALESCE(v_item->>'provider', '')));
        IF v_provider = '' OR v_item->'credential_json' IS NULL OR v_item->'credential_json' = '{}'::jsonb THEN
            CONTINUE;
        END IF;

        INSERT INTO public.provider_credentials (user_id, profile_id, provider, credential_json, updated_at)
        VALUES (v_uid, p_profile_id, v_provider, v_item->'credential_json', now())
        ON CONFLICT (user_id, profile_id, provider) DO NOTHING;
    END LOOP;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_copy_profile_setup(
    p_source_profile_id integer,
    p_target_profile_id integer,
    p_copy_tv boolean DEFAULT true,
    p_copy_mobile boolean DEFAULT false,
    p_copy_desktop boolean DEFAULT false,
    p_copy_provider_credentials boolean DEFAULT true,
    p_replace_provider_credentials boolean DEFAULT false,
    p_origin_client_id text DEFAULT NULL
)
RETURNS TABLE(
    source_profile_id integer,
    target_profile_id integer,
    tv_status text,
    provider_credentials_status text
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_tv_status text := 'unchanged';
    v_cred_status text := 'unchanged';
    v_src_json jsonb;
    v_src_count integer := 0;
    v_copied_count integer := 0;
BEGIN
    IF p_copy_tv THEN
        SELECT settings_json INTO v_src_json
        FROM public.profile_settings_blobs
        WHERE user_id = v_uid AND profile_id = p_source_profile_id AND platform = 'tv';
        IF v_src_json IS NOT NULL THEN
            INSERT INTO public.profile_settings_blobs (user_id, profile_id, platform, settings_json, updated_at)
            VALUES (v_uid, p_target_profile_id, 'tv', v_src_json, now())
            ON CONFLICT (user_id, profile_id, platform) DO UPDATE SET
                settings_json = EXCLUDED.settings_json,
                updated_at = now();
            v_tv_status := 'copied';
        END IF;
    END IF;

    IF p_copy_mobile THEN
        SELECT settings_json INTO v_src_json
        FROM public.profile_settings_blobs
        WHERE user_id = v_uid AND profile_id = p_source_profile_id AND platform = 'mobile';
        IF v_src_json IS NOT NULL THEN
            INSERT INTO public.profile_settings_blobs (user_id, profile_id, platform, settings_json, updated_at)
            VALUES (v_uid, p_target_profile_id, 'mobile', v_src_json, now())
            ON CONFLICT (user_id, profile_id, platform) DO UPDATE SET
                settings_json = EXCLUDED.settings_json,
                updated_at = now();
        END IF;
    END IF;

    IF p_copy_desktop THEN
        SELECT settings_json INTO v_src_json
        FROM public.profile_settings_blobs
        WHERE user_id = v_uid AND profile_id = p_source_profile_id AND platform = 'desktop';
        IF v_src_json IS NOT NULL THEN
            INSERT INTO public.profile_settings_blobs (user_id, profile_id, platform, settings_json, updated_at)
            VALUES (v_uid, p_target_profile_id, 'desktop', v_src_json, now())
            ON CONFLICT (user_id, profile_id, platform) DO UPDATE SET
                settings_json = EXCLUDED.settings_json,
                updated_at = now();
        END IF;
    END IF;

    IF p_copy_provider_credentials THEN
        SELECT count(*)::int INTO v_src_count
        FROM public.provider_credentials
        WHERE user_id = v_uid AND profile_id = p_source_profile_id;

        IF v_src_count = 0 THEN
            v_cred_status := 'source_missing';
        ELSIF p_replace_provider_credentials THEN
            DELETE FROM public.provider_credentials
            WHERE user_id = v_uid AND profile_id = p_target_profile_id;

            INSERT INTO public.provider_credentials (user_id, profile_id, provider, credential_json, updated_at)
            SELECT v_uid, p_target_profile_id, provider, credential_json, now()
            FROM public.provider_credentials
            WHERE user_id = v_uid AND profile_id = p_source_profile_id;

            v_cred_status := 'copied';
        ELSE
            INSERT INTO public.provider_credentials (user_id, profile_id, provider, credential_json, updated_at)
            SELECT v_uid, p_target_profile_id, provider, credential_json, now()
            FROM public.provider_credentials
            WHERE user_id = v_uid AND profile_id = p_source_profile_id
            ON CONFLICT (user_id, profile_id, provider) DO NOTHING;

            GET DIAGNOSTICS v_copied_count = ROW_COUNT;
            v_cred_status := CASE
                WHEN v_copied_count = v_src_count THEN 'copied'
                WHEN v_copied_count > 0 THEN 'copied_partial'
                ELSE 'kept_existing'
            END;
        END IF;
    END IF;

    RETURN QUERY SELECT p_source_profile_id, p_target_profile_id, v_tv_status, v_cred_status;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_media_servers(p_profile_id integer)
RETURNS TABLE(servers_json jsonb, updated_at timestamptz)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT ms.servers_json, ms.updated_at
    FROM public.media_servers ms
    WHERE ms.user_id = public.require_sync_user_id()
      AND ms.profile_id = p_profile_id;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_media_servers(
    p_profile_id integer,
    p_servers jsonb,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
BEGIN
    INSERT INTO public.media_servers (user_id, profile_id, servers_json, updated_at)
    VALUES (
        v_uid,
        p_profile_id,
        CASE WHEN p_servers IS NULL OR jsonb_typeof(p_servers) <> 'array' THEN '[]'::jsonb ELSE p_servers END,
        now()
    )
    ON CONFLICT (user_id, profile_id) DO UPDATE SET
        servers_json = EXCLUDED.servers_json,
        updated_at = now();
END;
$$;

-- ============================================================================
-- 11. Profiles & PIN Locking RPCs
-- ============================================================================

CREATE OR REPLACE FUNCTION public.sync_pull_profiles()
RETURNS TABLE(
    id uuid,
    user_id uuid,
    profile_index integer,
    name text,
    avatar_color_hex text,
    avatar_id text,
    avatar_url text,
    profile_background_id text,
    profile_background_url text,
    uses_primary_addons boolean,
    uses_primary_plugins boolean,
    pin_enabled boolean,
    pin_locked_until timestamptz,
    created_at timestamptz,
    updated_at timestamptz
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        p.id, p.user_id, p.profile_index, p.name, p.avatar_color_hex,
        p.avatar_id, p.avatar_url, p.profile_background_id, p.profile_background_url,
        p.uses_primary_addons, p.uses_primary_plugins,
        (p.pin_hash IS NOT NULL) AS pin_enabled,
        p.pin_locked_until,
        p.created_at, p.updated_at
    FROM public.profiles p
    WHERE p.user_id = public.require_sync_user_id()
    ORDER BY p.profile_index ASC;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_profiles(
    p_profiles jsonb,
    p_client_max_profiles integer DEFAULT 6,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_item jsonb;
    v_idx integer;
    v_keep_indices integer[] := '{}'::integer[];
BEGIN
    IF p_profiles IS NULL OR jsonb_typeof(p_profiles) <> 'array' THEN
        RETURN;
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_profiles)
    LOOP
        v_idx := NULLIF(v_item->>'profile_index', '')::integer;
        IF v_idx IS NULL OR v_idx < 1 OR v_idx > GREATEST(COALESCE(p_client_max_profiles, 6), 6) THEN
            CONTINUE;
        END IF;
        v_keep_indices := array_append(v_keep_indices, v_idx);

        INSERT INTO public.profiles (
            user_id, profile_index, name, avatar_color_hex,
            uses_primary_addons, uses_primary_plugins,
            avatar_id, avatar_url, profile_background_id, profile_background_url,
            updated_at
        ) VALUES (
            v_uid,
            v_idx,
            COALESCE(v_item->>'name', ''),
            COALESCE(NULLIF(v_item->>'avatar_color_hex', ''), '#1E88E5'),
            COALESCE((v_item->>'uses_primary_addons')::boolean, false),
            COALESCE((v_item->>'uses_primary_plugins')::boolean, false),
            NULLIF(v_item->>'avatar_id', ''),
            NULLIF(v_item->>'avatar_url', ''),
            NULLIF(v_item->>'profile_background_id', ''),
            NULLIF(v_item->>'profile_background_url', ''),
            now()
        )
        ON CONFLICT (user_id, profile_index) DO UPDATE SET
            name = EXCLUDED.name,
            avatar_color_hex = EXCLUDED.avatar_color_hex,
            uses_primary_addons = EXCLUDED.uses_primary_addons,
            uses_primary_plugins = EXCLUDED.uses_primary_plugins,
            avatar_id = EXCLUDED.avatar_id,
            avatar_url = EXCLUDED.avatar_url,
            profile_background_id = EXCLUDED.profile_background_id,
            profile_background_url = EXCLUDED.profile_background_url,
            updated_at = now();
    END LOOP;

    IF cardinality(v_keep_indices) > 0 THEN
        DELETE FROM public.profiles
        WHERE user_id = v_uid
          AND profile_index <> ALL(v_keep_indices);
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_profile_data(
    p_profile_id integer,
    p_origin_client_id text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
BEGIN
    DELETE FROM public.addons WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.plugins WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.library_items WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.library_events WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.watch_progress WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.watch_progress_events WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.watched_items WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.watched_item_events WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.collections WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.profile_settings_blobs WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.calendar_series WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.provider_credentials WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.media_servers WHERE user_id = v_uid AND profile_id = p_profile_id;
    DELETE FROM public.profiles WHERE user_id = v_uid AND profile_index = p_profile_id;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_profile_locks()
RETURNS TABLE(profile_index integer, pin_enabled boolean, pin_locked_until timestamptz)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT
        p.profile_index,
        (p.pin_hash IS NOT NULL) AS pin_enabled,
        p.pin_locked_until
    FROM public.profiles p
    WHERE p.user_id = public.require_sync_user_id()
    ORDER BY p.profile_index ASC;
$$;

CREATE OR REPLACE FUNCTION public.verify_profile_pin(
    p_profile_id integer,
    p_pin text
)
RETURNS TABLE(unlocked boolean, retry_after_seconds integer, message text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_row public.profiles%ROWTYPE;
    v_retry integer;
    v_attempts integer;
BEGIN
    SELECT * INTO v_row
    FROM public.profiles
    WHERE user_id = v_uid AND profile_index = p_profile_id;

    IF NOT FOUND OR v_row.pin_hash IS NULL THEN
        RETURN QUERY SELECT true, 0, NULL::text;
        RETURN;
    END IF;

    IF v_row.pin_locked_until IS NOT NULL AND v_row.pin_locked_until > now() THEN
        v_retry := GREATEST(CEIL(EXTRACT(EPOCH FROM (v_row.pin_locked_until - now())))::integer, 1);
        RETURN QUERY SELECT false, v_retry, 'Too many attempts. Try again later.'::text;
        RETURN;
    END IF;

    IF v_row.pin_hash = extensions.crypt(COALESCE(p_pin, ''), v_row.pin_hash) THEN
        UPDATE public.profiles
        SET pin_failed_attempts = 0, pin_locked_until = NULL, updated_at = now()
        WHERE id = v_row.id;
        RETURN QUERY SELECT true, 0, NULL::text;
        RETURN;
    END IF;

    v_attempts := v_row.pin_failed_attempts + 1;
    IF v_attempts >= 5 THEN
        UPDATE public.profiles
        SET pin_failed_attempts = v_attempts,
            pin_locked_until = now() + interval '5 minutes',
            updated_at = now()
        WHERE id = v_row.id;
        RETURN QUERY SELECT false, 300, 'Too many attempts. Try again in 5 minutes.'::text;
    ELSE
        UPDATE public.profiles
        SET pin_failed_attempts = v_attempts, updated_at = now()
        WHERE id = v_row.id;
        RETURN QUERY SELECT false, 0, 'Incorrect PIN'::text;
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.set_profile_pin(
    p_profile_id integer,
    p_pin text,
    p_current_pin text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_row public.profiles%ROWTYPE;
BEGIN
    IF COALESCE(trim(p_pin), '') = '' THEN
        RAISE EXCEPTION 'PIN cannot be empty';
    END IF;

    SELECT * INTO v_row
    FROM public.profiles
    WHERE user_id = v_uid AND profile_index = p_profile_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    IF v_row.pin_hash IS NOT NULL THEN
        IF COALESCE(p_current_pin, '') = '' THEN
            RAISE EXCEPTION 'Current PIN is required';
        END IF;
        IF v_row.pin_hash <> extensions.crypt(p_current_pin, v_row.pin_hash) THEN
            RAISE EXCEPTION 'Incorrect current PIN';
        END IF;
    END IF;

    UPDATE public.profiles
    SET pin_hash = extensions.crypt(p_pin, extensions.gen_salt('bf')),
        pin_failed_attempts = 0,
        pin_locked_until = NULL,
        updated_at = now()
    WHERE id = v_row.id;
END;
$$;

CREATE OR REPLACE FUNCTION public.clear_profile_pin(
    p_profile_id integer,
    p_current_pin text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_row public.profiles%ROWTYPE;
BEGIN
    SELECT * INTO v_row
    FROM public.profiles
    WHERE user_id = v_uid AND profile_index = p_profile_id;

    IF NOT FOUND OR v_row.pin_hash IS NULL THEN
        RETURN;
    END IF;

    IF COALESCE(p_current_pin, '') = '' THEN
        RAISE EXCEPTION 'Current PIN is required';
    END IF;
    IF v_row.pin_hash <> extensions.crypt(p_current_pin, v_row.pin_hash) THEN
        RAISE EXCEPTION 'Incorrect current PIN';
    END IF;

    UPDATE public.profiles
    SET pin_hash = NULL,
        pin_failed_attempts = 0,
        pin_locked_until = NULL,
        updated_at = now()
    WHERE id = v_row.id;
END;
$$;

CREATE OR REPLACE FUNCTION public.clear_profile_pin_with_account_password(
    p_account_password text,
    p_profile_id integer
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
    v_uid uuid := public.require_sync_user_id();
    v_encrypted_password text;
BEGIN
    SELECT u.encrypted_password INTO v_encrypted_password
    FROM auth.users u
    WHERE u.id = auth.uid();

    IF v_encrypted_password IS NULL OR v_encrypted_password <> extensions.crypt(COALESCE(p_account_password, ''), v_encrypted_password) THEN
        RAISE EXCEPTION 'Incorrect account password';
    END IF;

    UPDATE public.profiles
    SET pin_hash = NULL,
        pin_failed_attempts = 0,
        pin_locked_until = NULL,
        updated_at = now()
    WHERE user_id = v_uid AND profile_index = p_profile_id;
END;
$$;

-- ============================================================================
-- 12. Optional Feature Stubs (no 404 / PGRST202 errors in either app)
-- ============================================================================

CREATE OR REPLACE FUNCTION public.get_avatar_catalog()
RETURNS TABLE(
    id text,
    display_name text,
    storage_path text,
    category text,
    sort_order integer,
    is_active boolean,
    bg_color text
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT NULL::text, NULL::text, NULL::text, NULL::text, 0, true, NULL::text
    WHERE false;
$$;

CREATE OR REPLACE FUNCTION public.get_member_profile_avatar_catalog()
RETURNS TABLE(
    id text,
    display_name text,
    storage_path text,
    category text,
    sort_order integer,
    bg_color text,
    asset_version integer
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT NULL::text, NULL::text, NULL::text, NULL::text, 0, NULL::text, 0
    WHERE false;
$$;

CREATE OR REPLACE FUNCTION public.get_member_profile_background_catalog()
RETURNS TABLE(
    id text,
    display_name text,
    storage_path text,
    portrait_storage_path text,
    asset_version integer
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT NULL::text, NULL::text, NULL::text, NULL::text, 0
    WHERE false;
$$;

CREATE OR REPLACE FUNCTION public.get_my_member_access()
RETURNS TABLE(tier text, entitlements text[])
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT NULL::text, '{}'::text[]
    WHERE false;
$$;

CREATE OR REPLACE FUNCTION public.get_my_membership_overview()
RETURNS TABLE(
    status text,
    tier text,
    verified_at timestamptz,
    supporter_since timestamptz,
    provider_connected boolean,
    has_subscription boolean,
    subscription_access_active boolean,
    subscription_status text,
    provider text,
    membership_level text,
    current_period_end timestamptz,
    cancels_at_period_end boolean,
    monthly_amount_cents integer,
    currency_code text,
    has_active_grant boolean,
    grant_is_lifetime boolean,
    grant_expires_at timestamptz,
    grant_kind text,
    grant_tier text,
    grant_source text,
    has_lifetime_grant boolean,
    lifetime_grant_tier text
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT
        NULL::text, NULL::text, NULL::timestamptz, NULL::timestamptz,
        false, false, false, NULL::text, NULL::text, NULL::text,
        NULL::timestamptz, false, NULL::integer, NULL::text,
        false, false, NULL::timestamptz, NULL::text, NULL::text, NULL::text,
        false, NULL::text
    WHERE false;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_enabled()
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path = public
AS $$ SELECT false; $$;

CREATE OR REPLACE FUNCTION public.watch_party_clock()
RETURNS bigint
LANGUAGE sql
STABLE
SET search_path = public
AS $$ SELECT (extract(epoch from now()) * 1000)::bigint; $$;

CREATE OR REPLACE FUNCTION public.watch_party_preview(p_code text)
RETURNS jsonb
LANGUAGE sql
IMMUTABLE
SET search_path = public
AS $$ SELECT jsonb_build_object('error', 'unavailable'); $$;

-- ============================================================================
-- 13. Function Execution Grants
-- ============================================================================

REVOKE ALL ON FUNCTION public.get_sync_owner() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.register_current_device(text, text, text, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.generate_sync_code(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.get_sync_code(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.claim_sync_code(text, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.unlink_device(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.get_sync_overview() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_addons(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_plugins(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_get_library_delta_cursor(integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_library(integer, integer, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_library_delta(integer, bigint, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_library_items(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_delete_library_items(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_get_watch_progress_delta_cursor(integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_watch_progress(integer, bigint, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_watch_progress_delta(integer, bigint, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_watch_progress(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_delete_watch_progress(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_get_watched_items_delta_cursor(integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_watched_items(integer, integer, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_watched_items_delta(integer, bigint, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_watched_items(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_delete_watched_items(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_collections(integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_collections(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_home_catalog_settings(integer, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_home_catalog_settings(integer, text, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_calendar_series(integer, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_calendar_series(integer, jsonb) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_profile_settings_blob(integer, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_profile_settings_blob(integer, text, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_provider_credentials(integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_provider_credentials(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_seed_provider_credentials(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_copy_profile_setup(integer, integer, boolean, boolean, boolean, boolean, boolean, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_media_servers(integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_media_servers(integer, jsonb, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_profiles() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_push_profiles(jsonb, integer, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_delete_profile_data(integer, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.sync_pull_profile_locks() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.verify_profile_pin(integer, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.set_profile_pin(integer, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.clear_profile_pin(integer, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.clear_profile_pin_with_account_password(text, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.get_avatar_catalog() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.get_member_profile_avatar_catalog() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.get_member_profile_background_catalog() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.get_my_member_access() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.get_my_membership_overview() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.watch_party_preview(text) FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.get_sync_owner() TO authenticated;
GRANT EXECUTE ON FUNCTION public.register_current_device(text, text, text, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.generate_sync_code(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_sync_code(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.claim_sync_code(text, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.unlink_device(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_sync_overview() TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_addons(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_plugins(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_get_library_delta_cursor(integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_library(integer, integer, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_library_delta(integer, bigint, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_library_items(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_delete_library_items(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_get_watch_progress_delta_cursor(integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_watch_progress(integer, bigint, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_watch_progress_delta(integer, bigint, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_watch_progress(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_delete_watch_progress(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_get_watched_items_delta_cursor(integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_watched_items(integer, integer, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_watched_items_delta(integer, bigint, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_watched_items(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_delete_watched_items(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_collections(integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_collections(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_home_catalog_settings(integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_home_catalog_settings(integer, text, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_calendar_series(integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_calendar_series(integer, jsonb) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_profile_settings_blob(integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_profile_settings_blob(integer, text, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_provider_credentials(integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_provider_credentials(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_seed_provider_credentials(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_copy_profile_setup(integer, integer, boolean, boolean, boolean, boolean, boolean, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_media_servers(integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_media_servers(integer, jsonb, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_profiles() TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push_profiles(jsonb, integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_delete_profile_data(integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull_profile_locks() TO authenticated;
GRANT EXECUTE ON FUNCTION public.verify_profile_pin(integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.set_profile_pin(integer, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.clear_profile_pin(integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.clear_profile_pin_with_account_password(text, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_avatar_catalog() TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_member_profile_avatar_catalog() TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_member_profile_background_catalog() TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_my_member_access() TO authenticated;
GRANT EXECUTE ON FUNCTION public.get_my_membership_overview() TO authenticated;
GRANT EXECUTE ON FUNCTION public.watch_party_enabled() TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.watch_party_clock() TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.watch_party_preview(text) TO authenticated;

-- Reload PostgREST schema cache immediately
NOTIFY pgrst, 'reload schema';
