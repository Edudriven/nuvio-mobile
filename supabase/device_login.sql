-- ============================================================================
-- Device Login / QR Approval Flow (nuvio TV + Cloudflare Pages + nuvio-mobile)
-- Target: Postgres 17 (Supabase Free Plan compatible)
-- Idempotent: safe to re-run
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA extensions;

CREATE TABLE IF NOT EXISTS public.device_login_sessions (
    device_code text PRIMARY KEY,
    user_code text NOT NULL UNIQUE,
    device_nonce_hash text NOT NULL,
    device_name text NOT NULL DEFAULT 'Nuvio TV',
    device_type text NOT NULL DEFAULT 'tv',
    redirect_base_url text NOT NULL DEFAULT '',
    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'approved', 'expired', 'used', 'cancelled')),
    approved_user_id uuid REFERENCES auth.users(id) ON DELETE CASCADE,
    poll_interval_seconds integer NOT NULL DEFAULT 3,
    expires_at timestamptz NOT NULL,
    approved_at timestamptz,
    used_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_device_login_sessions_user_code
    ON public.device_login_sessions(user_code);
CREATE INDEX IF NOT EXISTS idx_device_login_sessions_expires_at
    ON public.device_login_sessions(expires_at);

ALTER TABLE public.device_login_sessions ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.device_login_sessions FROM anon, authenticated;

-- Helper: generate readable 6-char code without confusing characters (0/O/1/I)
CREATE OR REPLACE FUNCTION public.generate_readable_device_code()
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
    v_alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
    v_bytes bytea := extensions.gen_random_bytes(6);
    v_code text := '';
    v_idx integer;
BEGIN
    FOR i IN 0..5 LOOP
        v_idx := (get_byte(v_bytes, i) % length(v_alphabet)) + 1;
        v_code := v_code || substr(v_alphabet, v_idx, 1);
    END LOOP;
    RETURN v_code;
END;
$$;

REVOKE ALL ON FUNCTION public.generate_readable_device_code() FROM PUBLIC, anon, authenticated;

-- Start a new device login session (callable anonymously by TV before sign-in)
CREATE OR REPLACE FUNCTION public.start_device_login_session(
    p_device_nonce text,
    p_redirect_base_url text,
    p_device_name text DEFAULT NULL,
    p_device_type text DEFAULT 'tv'
)
RETURNS TABLE(
    device_code text,
    user_code text,
    verification_uri text,
    verification_uri_complete text,
    expires_at timestamptz,
    poll_interval_seconds integer
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
    v_nonce text := trim(COALESCE(p_device_nonce, ''));
    v_base_url text := trim(TRAILING '/' FROM trim(COALESCE(p_redirect_base_url, '')));
    v_device_name text := left(COALESCE(NULLIF(trim(COALESCE(p_device_name, '')), ''), 'Nuvio TV'), 120);
    v_device_type text := left(COALESCE(NULLIF(trim(COALESCE(p_device_type, '')), ''), 'tv'), 32);
    v_device_code text;
    v_user_code text;
    v_expires_at timestamptz := now() + interval '10 minutes';
    v_tries integer := 0;
    v_verify_uri text;
    v_verify_complete text;
BEGIN
    IF length(v_nonce) < 8 THEN
        RAISE EXCEPTION 'Invalid device nonce';
    END IF;
    IF v_base_url = '' OR (v_base_url NOT LIKE 'https://%' AND v_base_url NOT LIKE 'http://%') THEN
        RAISE EXCEPTION 'Invalid redirect base URL';
    END IF;

    -- Clean up stale sessions (keep table tiny on Free tier)
    DELETE FROM public.device_login_sessions s
    WHERE s.expires_at < now() - interval '1 hour';

    v_device_code := encode(extensions.gen_random_bytes(24), 'hex');

    LOOP
        v_tries := v_tries + 1;
        v_user_code := public.generate_readable_device_code();
        EXIT WHEN NOT EXISTS (
            SELECT 1 FROM public.device_login_sessions s WHERE s.user_code = v_user_code
        ) OR v_tries >= 20;
    END LOOP;

    IF v_tries >= 20 THEN
        RAISE EXCEPTION 'Could not allocate unique device code';
    END IF;

    INSERT INTO public.device_login_sessions (
        device_code,
        user_code,
        device_nonce_hash,
        device_name,
        device_type,
        redirect_base_url,
        status,
        poll_interval_seconds,
        expires_at
    ) VALUES (
        v_device_code,
        v_user_code,
        encode(extensions.digest(v_nonce, 'sha256'), 'hex'),
        v_device_name,
        v_device_type,
        v_base_url,
        'pending',
        3,
        v_expires_at
    );

    v_verify_uri := v_base_url;
    v_verify_complete := v_base_url
        || CASE WHEN position('?' IN v_base_url) > 0 THEN '&' ELSE '?' END
        || 'code=' || v_user_code;

    RETURN QUERY SELECT
        v_device_code,
        v_user_code,
        v_verify_uri,
        v_verify_complete,
        v_expires_at,
        3;
END;
$$;

-- Poll session status (callable anonymously by TV with matching nonce)
CREATE OR REPLACE FUNCTION public.poll_tv_login_session(
    p_code text,
    p_device_nonce text
)
RETURNS TABLE(
    status text,
    expires_at timestamptz,
    poll_interval_seconds integer
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
    v_code text := trim(COALESCE(p_code, ''));
    v_nonce_hash text := encode(extensions.digest(trim(COALESCE(p_device_nonce, '')), 'sha256'), 'hex');
    v_row public.device_login_sessions%ROWTYPE;
BEGIN
    SELECT * INTO v_row
    FROM public.device_login_sessions s
    WHERE (s.device_code = v_code OR upper(s.user_code) = upper(replace(v_code, '-', '')))
      AND s.device_nonce_hash = v_nonce_hash
    LIMIT 1;

    IF NOT FOUND THEN
        RETURN QUERY SELECT 'expired'::text, NULL::timestamptz, 3;
        RETURN;
    END IF;

    IF v_row.status = 'pending' AND v_row.expires_at <= now() THEN
        UPDATE public.device_login_sessions
        SET status = 'expired'
        WHERE device_code = v_row.device_code;
        RETURN QUERY SELECT 'expired'::text, v_row.expires_at, v_row.poll_interval_seconds;
        RETURN;
    END IF;

    RETURN QUERY SELECT v_row.status, v_row.expires_at, v_row.poll_interval_seconds;
END;
$$;

-- Look up a pending TV login request to display device name before approval
CREATE OR REPLACE FUNCTION public.get_device_login_session_info(p_user_code text)
RETURNS TABLE(
    user_code text,
    device_name text,
    device_type text,
    status text,
    expires_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_normalized text := upper(regexp_replace(COALESCE(p_user_code, ''), '[^A-Za-z0-9]', '', 'g'));
    v_row public.device_login_sessions%ROWTYPE;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'Not authenticated' USING ERRCODE = '28000';
    END IF;

    SELECT * INTO v_row
    FROM public.device_login_sessions s
    WHERE s.user_code = v_normalized
    LIMIT 1;

    IF NOT FOUND THEN
        RETURN;
    END IF;

    IF v_row.status = 'pending' AND v_row.expires_at <= now() THEN
        UPDATE public.device_login_sessions
        SET status = 'expired'
        WHERE device_code = v_row.device_code;
        v_row.status := 'expired';
    END IF;

    RETURN QUERY SELECT v_row.user_code, v_row.device_name, v_row.device_type, v_row.status, v_row.expires_at;
END;
$$;

-- Approve a pending TV login request as the authenticated user
CREATE OR REPLACE FUNCTION public.approve_device_login_session(p_user_code text)
RETURNS TABLE(
    approved boolean,
    status text,
    device_name text,
    message text
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_normalized text := upper(regexp_replace(COALESCE(p_user_code, ''), '[^A-Za-z0-9]', '', 'g'));
    v_row public.device_login_sessions%ROWTYPE;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Not authenticated' USING ERRCODE = '28000';
    END IF;

    SELECT * INTO v_row
    FROM public.device_login_sessions s
    WHERE s.user_code = v_normalized
    FOR UPDATE;

    IF NOT FOUND THEN
        RETURN QUERY SELECT false, 'not_found'::text, ''::text, 'Code not found. Please check the code on your TV.'::text;
        RETURN;
    END IF;

    IF v_row.expires_at <= now() THEN
        UPDATE public.device_login_sessions SET status = 'expired' WHERE device_code = v_row.device_code;
        RETURN QUERY SELECT false, 'expired'::text, v_row.device_name, 'This code has expired. Refresh the QR code on your TV.'::text;
        RETURN;
    END IF;

    IF v_row.status = 'approved' AND v_row.approved_user_id = v_uid THEN
        RETURN QUERY SELECT true, 'approved'::text, v_row.device_name, 'Already approved.'::text;
        RETURN;
    END IF;

    IF v_row.status <> 'pending' THEN
        RETURN QUERY SELECT false, v_row.status, v_row.device_name, 'This code is no longer valid.'::text;
        RETURN;
    END IF;

    UPDATE public.device_login_sessions
    SET status = 'approved',
        approved_user_id = v_uid,
        approved_at = now()
    WHERE device_code = v_row.device_code;

    RETURN QUERY SELECT true, 'approved'::text, v_row.device_name, 'Approved! Your TV will sign in shortly.'::text;
END;
$$;

-- Server-only atomic consume for tv-logins-exchange Edge Function (service_role only!)
CREATE OR REPLACE FUNCTION public.consume_approved_device_login(
    p_code text,
    p_device_nonce_hash text
)
RETURNS TABLE(approved_user_id uuid)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_code text := trim(COALESCE(p_code, ''));
BEGIN
    RETURN QUERY
    UPDATE public.device_login_sessions s
    SET status = 'used',
        used_at = now()
    WHERE (s.device_code = v_code OR upper(s.user_code) = upper(replace(v_code, '-', '')))
      AND s.device_nonce_hash = p_device_nonce_hash
      AND s.status = 'approved'
      AND s.expires_at > now()
      AND s.approved_user_id IS NOT NULL
    RETURNING s.approved_user_id;
END;
$$;

REVOKE ALL ON FUNCTION public.start_device_login_session(text, text, text, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.poll_tv_login_session(text, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.get_device_login_session_info(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.approve_device_login_session(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.consume_approved_device_login(text, text) FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.start_device_login_session(text, text, text, text) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.poll_tv_login_session(text, text) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.get_device_login_session_info(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.approve_device_login_session(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.consume_approved_device_login(text, text) TO service_role;

NOTIFY pgrst, 'reload schema';
