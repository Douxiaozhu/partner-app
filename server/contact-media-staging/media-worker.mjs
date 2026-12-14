/**
 * Standalone encrypted chat attachments prototype. No production routing is configured.
 * Use the existing Partner DB only on controlled deployment, and a dedicated PRIVATE bucket.
 */
const PREFIX = "/v6/contact/media/";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const DIGEST = /^[0-9a-f]{64}$/;
const encoder = new TextEncoder();
export const MAX_BYTES = 8 * 1024 * 1024;
export const MAX_PAIR_BYTES = 128 * 1024 * 1024;
export const MAX_PAIR_ITEMS = 32;
export const MAX_REQUESTS_PER_MINUTE = 12;
const LEASE_MS = 10 * 60 * 1000;
const TTL_MS = 7 * 24 * 60 * 60 * 1000;
const HEADERS = {
  "Cache-Control": "private, no-store",
  "X-Content-Type-Options": "nosniff",
  "Referrer-Policy": "no-referrer",
};

class Fault extends Error {
  constructor(status, code) { super(code); this.status = status; }
}
const stop = (status, code) => { throw new Fault(status, code); };
const respond = (body, status = 200) => Response.json(body, { status, headers: HEADERS });
const db = (env, sql, ...bindings) => env.DB.prepare(sql).bind(...bindings);
const enabled = env => env.CONTACT_MEDIA_ENABLED === "1" && env.DB && env.CONTACT_MEDIA;
const hex = bytes => Array.from(new Uint8Array(bytes), n => n.toString(16).padStart(2, "0")).join("");
const lookup = "SELECT sender,object_key,digest,size,state,pending_until,expires FROM partner_contact_media";

// Matches the deployed contact Worker's live membership/session/block guard.
// Always takes authenticated actor and peer identity from the DB, never from client-supplied actor fields.
const pairSQL = `SELECT 1 FROM shared_spaces j WHERE j.id=?
 AND j.closed=0 AND j.mate IS NOT NULL AND (j.owner=? OR j.mate=?)
 AND EXISTS(SELECT 1 FROM shared_sessions live WHERE live.token=? AND live.user=? AND live.expires>?)
 AND NOT EXISTS(SELECT 1 FROM shared_blocks b
   WHERE (b.blocker=j.owner AND b.blocked=j.mate)
      OR (b.blocker=j.mate AND b.blocked=j.owner))`;
const pairArgs = (scope, now) => [scope.space, scope.actor, scope.actor, scope.token, scope.actor, now];
const guarded = `EXISTS(${pairSQL})`;
async function stillPaired(env, scope, now) {
  if (!await db(env, pairSQL, ...pairArgs(scope, now)).first()) stop(403, "pair_required");
}
async function authenticatedScope(req, env, now) {
  const raw = req.headers.get("Authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1];
  if (!raw) stop(401, "login_required");
  const token = hex(await crypto.subtle.digest("SHA-256", encoder.encode("partner-v3:session:" + raw)));
  const session = await db(env, "SELECT user FROM shared_sessions WHERE token=? AND expires>?", token, now).first();
  if (!session) stop(401, "login_required");
  const space = req.headers.get("X-Partner-Space");
  if (!UUID.test(space ?? "")) stop(400, "invalid_space");
  const scope = { space, actor: session.user, token };
  await stillPaired(env, scope, now);
  return scope;
}
async function rate(env, actor, now) {
  const minute = Math.floor(now / 60_000);
  const accepted = await db(env, `INSERT INTO partner_contact_media_rate(actor,minute,count) VALUES(?,?,1)
    ON CONFLICT(actor) DO UPDATE SET minute=excluded.minute,
      count=CASE WHEN partner_contact_media_rate.minute=excluded.minute THEN partner_contact_media_rate.count+1 ELSE 1 END
    WHERE partner_contact_media_rate.minute < excluded.minute OR
      (partner_contact_media_rate.minute=excluded.minute AND partner_contact_media_rate.count<?)
    RETURNING count`, actor, minute, MAX_REQUESTS_PER_MINUTE).first();
  if (!accepted) stop(429, "slow_down");
}
async function cipherBytes(req) {
  if (req.headers.get("Content-Type")?.trim().toLowerCase() !== "application/octet-stream" || req.headers.has("Content-Encoding")) {
    stop(415, "ciphertext_required");
  }
  const len = req.headers.get("Content-Length");
  if (len !== null && !/^(0|[1-9][0-9]{0,14})$/.test(len)) stop(400, "bad_length");
  const size = len === null ? null : Number(len);
  if (size !== null && size > MAX_BYTES) stop(413, "too_large");
  if (!req.body || (size !== null && size < 29)) stop(400, "bad_length");
  // Trust neither Content-Length nor chunk count. Bounded buffer even for chunked requests.
  const bytes = new Uint8Array(size ?? MAX_BYTES);
  const reader = req.body.getReader();
  let count = 0;
  try {
    while (true) {
      const part = await reader.read();
      if (part.done) break;
      if (part.value.byteLength > MAX_BYTES - count || count + part.value.byteLength > bytes.length) {
        await reader.cancel().catch(() => {});
        stop(413, "too_large");
      }
      bytes.set(part.value, count);
      count += part.value.byteLength;
    }
  } finally { reader.releaseLock(); }
  if (count < 29 || (size !== null && size !== count)) stop(400, "bad_length");
  return bytes.subarray(0, count);
}
const answer = (id, row, status) => respond({id,bytes:row.size,sha256:row.digest,expiresAt:row.expires}, status);
async function upload(req, env, scope, id, clock) {
  const bytes = await cipherBytes(req);
  const sha = await crypto.subtle.digest("SHA-256", bytes);
  const digest = hex(sha), now = clock(), expires = now + TTL_MS;
  const key = `media-v1/${crypto.randomUUID()}`;
  // Quotas and reservation are a single conditional SQLite write. Count pending objects as well.
  // Expired rows remain counted until actual deletion, avoiding storage growth during a cleanup backlog.
  const row = await db(env, `INSERT INTO partner_contact_media
      (space,id,sender,object_key,digest,size,state,pending_until,expires)
    SELECT ?,?,?,?,?,?,'pending',?,? WHERE ${guarded}
      AND (SELECT COUNT(*) FROM partner_contact_media WHERE space=?) < ?
      AND (SELECT COALESCE(SUM(size),0) FROM partner_contact_media WHERE space=?) <= ?
    ON CONFLICT(space,id) DO NOTHING RETURNING expires`,
    scope.space,id,scope.actor,key,digest,bytes.length,now+LEASE_MS,expires,
    ...pairArgs(scope, now),scope.space,MAX_PAIR_ITEMS,scope.space,MAX_PAIR_BYTES-bytes.length).first();
  if (!row) {
    const refreshed = clock();
    await stillPaired(env, scope, refreshed);
    const prior = await db(env, `${lookup} WHERE space=? AND id=? AND ${guarded}`,
      scope.space,id,...pairArgs(scope,refreshed)).first();
    if (!prior) stop(429, "media_quota");
    if (prior.expires <= refreshed) stop(410, "media_expired");
    if (prior.sender !== scope.actor || prior.digest !== digest || prior.size !== bytes.length) stop(409, "media_conflict");
    if (prior.state !== "ready") stop(409, "upload_pending");
    return answer(id, prior, 200);
  }
  try {
    const inserted = await env.CONTACT_MEDIA.put(key, bytes, { sha256: sha });
    if (!inserted?.checksums?.sha256 || inserted.size !== bytes.length ||
        hex(inserted.checksums.sha256) !== digest) stop(503, "media_unavailable");
    const doneAt = clock();
    const committed = await db(env, `UPDATE partner_contact_media SET state='ready'
      WHERE space=? AND id=? AND object_key=? AND state='pending' AND pending_until>?
      AND ${guarded} RETURNING size,digest,expires`, scope.space,id,key,doneAt,...pairArgs(scope,doneAt)).first();
    if (!committed) {
      await stillPaired(env, scope, doneAt);
      stop(409, "upload_expired");
    }
    return answer(id, committed, 201);
  } catch (error) {
    // Delete this reservation only (never another writer's key). If cleanup fails, retain for retry by sweep/lifecycle.
    try {
      await env.CONTACT_MEDIA.delete(key);
      await db(env, "DELETE FROM partner_contact_media WHERE space=? AND id=? AND object_key=? AND state='pending'",
        scope.space,id,key).run();
    } catch { /* scheduled best-effort retry, no sensitive output */ }
    throw error;
  }
}
async function download(env, scope, id, clock) {
  const now = clock();
  const row = await db(env, `${lookup} WHERE space=? AND id=? AND state='ready' AND expires>?
    AND ${guarded}`, scope.space,id,now,...pairArgs(scope,now)).first();
  if (!row) stop(404, "not_found");
  const object = await env.CONTACT_MEDIA.get(row.object_key);
  const sha = object?.checksums?.sha256;
  if (!object?.body) stop(404, "not_found");
  if (object.size !== row.size || !sha || !DIGEST.test(row.digest) || hex(sha) !== row.digest) {
    await object.body.cancel().catch(() => {});
    stop(503, "media_unavailable");
  }
  try {
    // Recheck after storage I/O, including expiry/membership/logout/block while fetching.
    const after = clock();
    const current = await db(env, `SELECT 1 FROM partner_contact_media
       WHERE space=? AND id=? AND object_key=? AND state='ready' AND expires>? AND ${guarded}`,
       scope.space,id,row.object_key,after,...pairArgs(scope,after)).first();
    if (!current) stop(404, "not_found");
    return new Response(object.body, { headers: {
      ...HEADERS, "Content-Type":"application/octet-stream", "Content-Length":String(row.size),
      "X-Partner-Cipher-SHA256":row.digest,
    }});
  } catch (error) {
    await object.body.cancel().catch(() => {});
    throw error;
  }
}
export async function fetchMedia(req, env, clock = Date.now) {
  try {
    const u = new URL(req.url), id = u.pathname.startsWith(PREFIX) ? u.pathname.slice(PREFIX.length) : "";
    const capability = id === "capabilities";
    if (!enabled(env) || (!capability && !UUID.test(id)) || u.search) stop(404, "not_found");
    if (req.method !== "GET" && (capability || req.method !== "POST")) stop(405, "method_not_allowed");
    const now = clock();
    const scope = await authenticatedScope(req, env, now);
    await rate(env, scope.actor, now);
    if (capability) return respond({protocol:"partner-contact-media-v1",maxPhotos:3,maxVoiceMs:60_000,maxObjectBytes:MAX_BYTES});
    return req.method === "POST" ? await upload(req,env,scope,id,clock) : await download(env,scope,id,clock);
  } catch (error) {
    return error instanceof Fault ? respond({error:error.message},error.status) : respond({error:"media_unavailable"},503);
  }
}
export async function sweep(env, now = Date.now()) {
  if (!enabled(env)) return;
  // Claim for deletion before touching object storage; races with finalization fail closed.
  const dead = await db(env, `UPDATE partner_contact_media SET state='purging'
    WHERE object_key IN (SELECT object_key FROM partner_contact_media
      WHERE expires<=? OR (state='pending' AND pending_until<=?) OR state='purging' LIMIT 50)
    RETURNING object_key`,now,now).all();
  for (const {object_key} of dead.results) {
    // If R2 deletion fails, keep the DB row and retry later. Lifecycle is a second cleanup layer.
    try {
      await env.CONTACT_MEDIA.delete(object_key);
      await db(env, "DELETE FROM partner_contact_media WHERE object_key=? AND state='purging'",object_key).run();
    } catch { /* no metadata or provider exceptions in logs */ }
  }
  await db(env, "DELETE FROM partner_contact_media_rate WHERE minute<?",Math.floor(now/60_000)-10).run();
}
export default {
  fetch: (req,env) => fetchMedia(req,env),
  scheduled: (_event,env,ctx) => ctx.waitUntil(sweep(env)),
};
