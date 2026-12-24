import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(data: unknown, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function getClientIp(req: Request): string {
  const cfIp = req.headers.get("cf-connecting-ip");
  if (cfIp) return cfIp.trim();
  const forwarded = req.headers.get("x-forwarded-for");
  if (forwarded) return forwarded.split(",")[0].trim();
  return "unknown";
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
    const turnstileSecret = Deno.env.get("TURNSTILE_SECRET_KEY") ?? "";

    const admin = createClient(supabaseUrl, serviceRoleKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    const ip = getClientIp(req);
    const { data: allowed, error: rlErr } = await admin.rpc("check_and_bump_rate_limit", {
      p_key: `signup_ip:${ip}`,
      p_max_attempts: 5,
      p_window_seconds: 900,
    });
    if (rlErr) {
      console.error("rate limit error", rlErr);
    } else if (allowed === false) {
      return json({ error: "Too many sign-up attempts. Please wait 15 minutes and try again." }, 429);
    }

    const body = await req.json().catch(() => ({}));
    const email = String(body.email ?? "").trim().toLowerCase();
    const password = String(body.password ?? "");
    const inviteCode = String(body.inviteCode ?? "").trim().toUpperCase();
    const clientType = String(body.clientType ?? "mobile").trim().toLowerCase();
    const turnstileToken = String(body.turnstileToken ?? "").trim();

    if (clientType === "web" && turnstileSecret) {
      if (!turnstileToken) {
        return json({ error: "Please complete the Turnstile verification." }, 400);
      }
      const verifyBody = new URLSearchParams({
        secret: turnstileSecret,
        response: turnstileToken,
        remoteip: ip === "unknown" ? "" : ip,
      });
      const verifyRes = await fetch("https://challenges.cloudflare.com/turnstile/v0/siteverify", {
        method: "POST",
        body: verifyBody,
      });
      const verifyJson = await verifyRes.json().catch(() => ({ success: false }));
      if (!verifyJson?.success) {
        return json({ error: "Turnstile verification failed. Please try again." }, 400);
      }
    }

    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
      return json({ error: "Please enter a valid email address." }, 400);
    }
    if (password.length < 8) {
      return json({ error: "Password must be at least 8 characters." }, 400);
    }
    if (!inviteCode) {
      return json({ error: "Invite code is required." }, 400);
    }

    const { data: consumeData, error: consumeErr } = await admin.rpc("consume_invite_code", {
      p_code: inviteCode,
      p_email: email,
    });
    if (consumeErr) {
      console.error("consume_invite_code error", consumeErr);
      return json({ error: "Unable to verify invite code." }, 500);
    }
    const resultRow = Array.isArray(consumeData) ? consumeData[0] : consumeData;
    if (!resultRow?.valid) {
      return json({ error: "Invalid or expired invite code." }, 400);
    }

    const { data: created, error: createErr } = await admin.auth.admin.createUser({
      email,
      password,
      email_confirm: true,
    });
    if (createErr || !created?.user) {
      // Best-effort rollback of the consumed use if user creation failed (e.g. duplicate email)
      await admin
        .from("invite_codes")
        .update({ uses_count: 0, used_by: null, used_at: null })
        .eq("code", inviteCode)
        .eq("uses_count", 1);
      const msg = createErr?.message?.toLowerCase().includes("already")
        ? "An account with this email already exists."
        : createErr?.message || "Failed to create account.";
      return json({ error: msg }, 400);
    }

    return json({ ok: true, userId: created.user.id, email: created.user.email });
  } catch (err) {
    console.error("signup-with-invite unhandled error", err);
    return json({ error: "Unexpected error during sign up." }, 500);
  }
});
