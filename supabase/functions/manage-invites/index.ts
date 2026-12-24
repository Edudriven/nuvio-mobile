import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

function json(data: unknown, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function generateCode(): string {
  const bytes = new Uint8Array(12);
  crypto.getRandomValues(bytes);
  let raw = "";
  for (let i = 0; i < 12; i++) {
    raw += ALPHABET[bytes[i] % ALPHABET.length];
  }
  return `NUVIO-${raw.slice(0, 4)}-${raw.slice(4, 8)}-${raw.slice(8, 12)}`;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }
  if (req.method !== "POST") {
    return json({ error: "Method not allowed" }, 405);
  }

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
    const authHeader = req.headers.get("authorization") ?? "";
    const jwt = authHeader.replace(/^Bearer\s+/i, "").trim();
    if (!jwt) {
      return json({ error: "Missing authorization token" }, 401);
    }

    const admin = createClient(supabaseUrl, serviceRoleKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    const { data: userData, error: userErr } = await admin.auth.getUser(jwt);
    if (userErr || !userData?.user) {
      return json({ error: "Invalid session" }, 401);
    }
    const caller = userData.user;

    const { data: adminRow } = await admin
      .from("admin_users")
      .select("user_id")
      .eq("user_id", caller.id)
      .maybeSingle();

    const body = await req.json().catch(() => ({}));
    const action = String(body.action ?? "list").trim();

    if (!adminRow) {
      if (action === "check_admin") {
        return json({ isAdmin: false });
      }
      return json({ error: "Admin access required" }, 403);
    }

    if (action === "check_admin") {
      return json({ isAdmin: true });
    }

    if (action === "list") {
      const { data: invites, error } = await admin
        .from("invite_codes")
        .select("id, code, note, max_uses, uses_count, expires_at, revoked, used_by, used_at, created_at")
        .order("created_at", { ascending: false })
        .limit(100);
      if (error) return json({ error: error.message }, 500);
      return json({ invites: invites ?? [] });
    }

    if (action === "create") {
      const note = String(body.note ?? "").trim().slice(0, 80) || null;
      const maxUsesRaw = Number(body.maxUses ?? 1);
      const maxUses = Number.isFinite(maxUsesRaw) ? Math.min(Math.max(Math.trunc(maxUsesRaw), 1), 100) : 1;
      const expiresDaysRaw = body.expiresInDays != null ? Number(body.expiresInDays) : null;
      const expiresAt = expiresDaysRaw != null && Number.isFinite(expiresDaysRaw) && expiresDaysRaw > 0
        ? new Date(Date.now() + expiresDaysRaw * 86400_000).toISOString()
        : null;

      const code = generateCode();
      const { data: invite, error } = await admin
        .from("invite_codes")
        .insert({
          code,
          note,
          max_uses: maxUses,
          expires_at: expiresAt,
          created_by: caller.id,
        })
        .select("id, code, note, max_uses, uses_count, expires_at, revoked, used_by, used_at, created_at")
        .single();
      if (error) return json({ error: error.message }, 500);
      return json({ invite });
    }

    if (action === "revoke") {
      const id = String(body.id ?? "").trim();
      if (!id) return json({ error: "Missing invite id" }, 400);
      const { error } = await admin
        .from("invite_codes")
        .update({ revoked: true })
        .eq("id", id);
      if (error) return json({ error: error.message }, 500);
      return json({ ok: true });
    }

    return json({ error: "Unknown action" }, 400);
  } catch (err) {
    console.error("manage-invites unhandled error", err);
    return json({ error: "Unexpected error" }, 500);
  }
});
