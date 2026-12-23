import { createClient } from "jsr:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function jsonResponse(body: Record<string, unknown>, status: number) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

async function sha256Hex(input: string): Promise<string> {
  const data = new TextEncoder().encode(input);
  const hashBuffer = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(hashBuffer))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }
  if (req.method !== "POST") {
    return jsonResponse({ error: "Method not allowed" }, 405);
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  if (!supabaseUrl || !serviceRoleKey || !anonKey) {
    return jsonResponse({ error: "Server misconfigured" }, 500);
  }

  let body: { code?: string; device_nonce?: string };
  try {
    body = await req.json();
  } catch {
    return jsonResponse({ error: "Invalid JSON body" }, 400);
  }

  const code = (body.code ?? "").trim();
  const deviceNonce = (body.device_nonce ?? "").trim();
  if (!code || deviceNonce.length < 8) {
    return jsonResponse({ error: "Missing code or device_nonce" }, 400);
  }

  const nonceHash = await sha256Hex(deviceNonce);

  const supabaseAdmin = createClient(supabaseUrl, serviceRoleKey, {
    auth: { autoRefreshToken: false, persistSession: false },
  });

  // Atomically mark session as 'used' so replay is impossible
  const { data: consumed, error: consumeError } = await supabaseAdmin.rpc(
    "consume_approved_device_login",
    {
      p_code: code,
      p_device_nonce_hash: nonceHash,
    },
  );

  if (consumeError) {
    console.error("consume_approved_device_login failed:", consumeError.message);
    return jsonResponse({ error: "Failed to verify login session" }, 500);
  }

  const approvedUserId = Array.isArray(consumed)
    ? consumed[0]?.approved_user_id
    : null;
  if (!approvedUserId) {
    return jsonResponse({ error: "Session not approved, invalid, or expired" }, 401);
  }

  // Fetch the approved user's email
  const { data: userLookup, error: userLookupError } =
    await supabaseAdmin.auth.admin.getUserById(approvedUserId);
  const email = userLookup?.user?.email;
  if (userLookupError || !email) {
    console.error("getUserById failed:", userLookupError?.message);
    return jsonResponse({ error: "Approved user not found" }, 404);
  }

  // Mint a single-use magiclink token in memory (no email is sent)
  const { data: linkData, error: linkError } =
    await supabaseAdmin.auth.admin.generateLink({
      type: "magiclink",
      email,
    });
  const hashedToken = linkData?.properties?.hashed_token;
  if (linkError || !hashedToken) {
    console.error("generateLink failed:", linkError?.message);
    return jsonResponse({ error: "Failed to mint device session" }, 500);
  }

  // Immediately exchange the one-time token for a genuine Supabase session
  const supabasePublic = createClient(supabaseUrl, anonKey, {
    auth: { autoRefreshToken: false, persistSession: false },
  });
  const { data: verified, error: verifyError } =
    await supabasePublic.auth.verifyOtp({
      type: "magiclink",
      token_hash: hashedToken,
    });

  if (verifyError || !verified?.session) {
    console.error("verifyOtp failed:", verifyError?.message);
    return jsonResponse({ error: "Failed to exchange device session" }, 500);
  }

  const { session, user } = verified;
  return jsonResponse(
    {
      access_token: session.access_token,
      refresh_token: session.refresh_token,
      token_type: session.token_type,
      expires_in: session.expires_in,
      user,
    },
    200,
  );
});
