var __defProp = Object.defineProperty;
var __name = (target, value) => __defProp(target, "name", { value, configurable: true });

// contact-worker.mjs
var uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
var encoded = /^[A-Za-z0-9_-]+$/;
var opaque = /* @__PURE__ */ __name((s, max) => typeof s === "string" && s.length >= 39 && s.length <= max && s.length % 4 !== 1 && encoded.test(s), "opaque");
var integer = /* @__PURE__ */ __name((x, min, max) => Number.isSafeInteger(x) && x >= min && x <= max, "integer");
var FRESH_MS = 45e3;
var DURATION_MS = 30 * 6e4;
var chatCap = 1e4;
async function contact({ req, u, route, env, actor, space, db: db2, stop: stop2, input: input2, assertFields: assertFields2, reply: reply2, clock = Date.now }) {
  if (env.CONTACT_V1_ENABLED !== "1") stop2(404, "not_found");
  if (u.search) stop2(400, "invalid_fields");
  const me = actor.id, s = space.id;
  let now = clock();
  const pairSQL = `j.id=? AND j.closed=0 AND j.mate IS NOT NULL AND (j.owner=? OR j.mate=?)
   AND EXISTS(SELECT 1 FROM shared_sessions live WHERE live.token=? AND live.user=? AND live.expires>?)
   AND NOT EXISTS(SELECT 1 FROM shared_blocks b WHERE (b.blocker=j.owner AND b.blocked=j.mate)
       OR (b.blocker=j.mate AND b.blocked=j.owner))`;
  const args = [s, me, me, actor.digest, me, now];
  const guard = `EXISTS(SELECT 1 FROM shared_spaces j WHERE ${pairSQL})`;
  const out = /* @__PURE__ */ __name((sql, ...v) => db2(env, sql, ...v), "out");
  const ensured = /* @__PURE__ */ __name(async () => {
    if (!await out(`SELECT 1 FROM shared_spaces j WHERE ${pairSQL}`, ...args).first()) stop2(403, "pair_required");
  }, "ensured");
  const body = /* @__PURE__ */ __name(async (fields, max = 2300) => {
    const v = await input2(req, max);
    assertFields2(v, ["space", ...fields]);
    if (v.space !== s) stop2(409, "space_changed");
    now = clock();
    args[5] = now;
    return v;
  }, "body");
  if (route === "POST /v6/contact/status") {
    await body([]);
    const r = await out(`SELECT j.id space,? actor,CASE WHEN j.owner=? THEN j.mate ELSE j.owner END peer
    FROM shared_spaces j WHERE ${pairSQL}`, me, me, ...args).first();
    if (!r) stop2(403, "pair_required");
    return reply2(r);
  }
  if (route === "POST /v6/contact/chat/send") {
    const v = await body(["id", "cipher"], 6700);
    if (typeof v.id !== "string" || !uuid.test(v.id) || !opaque(v.cipher, 5500)) stop2(400, "invalid_fields");
    const created = await out(`INSERT INTO partner_contact_chat(space,sender,message,cipher,sent)
     SELECT ?,?,?,?,? WHERE ${guard}
     AND (SELECT COUNT(*) FROM partner_contact_chat WHERE space=?) < ?
     ON CONFLICT(space,sender,message) DO NOTHING RETURNING seq,sent`, s, me, v.id, v.cipher, now, ...args, s, chatCap).first();
    if (created) return reply2({ space: s, id: v.id, ...created });
    const retry = await out(`SELECT seq,sent,cipher FROM partner_contact_chat
    WHERE space=? AND sender=? AND message=? AND ${guard}`, s, me, v.id, ...args).first();
    if (retry && retry.cipher === v.cipher) return reply2({ space: s, id: v.id, seq: retry.seq, sent: retry.sent });
    if (retry) stop2(409, "message_id_conflict");
    await ensured();
    stop2(409, "chat_full");
  }
  if (route === "POST /v6/contact/chat/poll") {
    const v = await body(["after"]);
    if (!integer(v.after, 0, Number.MAX_SAFE_INTEGER)) stop2(400, "invalid_cursor");
    const response = await out(`SELECT c.seq,c.sender,c.message id,c.cipher,c.sent FROM shared_spaces j
    LEFT JOIN partner_contact_chat c ON c.space=j.id AND c.seq>? WHERE ${pairSQL} ORDER BY c.seq LIMIT 33`, v.after, ...args).all();
    if (response.results.length === 0) stop2(403, "pair_required");
    const rows = response.results.filter((x) => x.seq !== null);
    const page = rows.slice(0, 32);
    return reply2({ space: s, rows: page, cursor: page.at(-1)?.seq ?? v.after, more: rows.length > 32 });
  }
  if (route === "POST /v6/contact/chat/receipts") {
    const v = await body(["seen", "watch"], 1600);
    const valid = /* @__PURE__ */ __name((v2) => Array.isArray(v2) && v2.length <= 32 && new Set(v2).size === v2.length && v2.every((seq) => integer(seq, 1, Number.MAX_SAFE_INTEGER)), "valid");
    if (!valid(v.seen) || !valid(v.watch)) stop2(400, "invalid_cursor");
    if (v.seen.length) {
      const slots2 = v.seen.map(() => "?").join(",");
      await out(`INSERT OR IGNORE INTO partner_contact_read(seq)
    SELECT c.seq FROM shared_spaces j JOIN partner_contact_chat c ON c.space=j.id
     AND c.sender=CASE WHEN j.owner=? THEN j.mate ELSE j.owner END AND c.seq IN (${slots2})
    WHERE ${pairSQL}`, me, ...v.seen, ...args).run();
    }
    if (!v.watch.length) {
      await ensured();
      return reply2({ space: s, read: [] });
    }
    const slots = v.watch.map(() => "?").join(",");
    const read = await out(`SELECT c.seq FROM shared_spaces j LEFT JOIN
    (partner_contact_chat c JOIN partner_contact_read r ON r.seq=c.seq)
    ON c.space=j.id AND c.sender=? AND c.seq IN (${slots}) WHERE ${pairSQL} ORDER BY c.seq`, me, ...v.watch, ...args).all();
    if (!read.results.length) stop2(403, "pair_required");
    return reply2({ space: s, read: read.results.map((row) => row.seq).filter((seq) => seq !== null) });
  }
  if (route === "POST /v6/contact/location/start") {
    await body([]);
    const lease = crypto.randomUUID(), expires = now + DURATION_MS;
    const started = await out(`INSERT INTO partner_contact_location(space,sender,token,lease,expires)
    SELECT ?,?,?,?,? WHERE ${guard}
    ON CONFLICT(space,sender) DO UPDATE SET token=excluded.token,lease=excluded.lease,expires=excluded.expires,
      tick=0,received=0,cipher=NULL RETURNING lease,expires`, s, me, actor.digest, lease, expires, ...args).first();
    if (!started) stop2(403, "pair_required");
    return reply2({ space: s, ...started, now });
  }
  if (route === "POST /v6/contact/location/update") {
    const v = await body(["lease", "tick", "cipher"]);
    if (typeof v.lease !== "string" || !uuid.test(v.lease) || !integer(v.tick, 1, 1e6) || !opaque(v.cipher, 1200)) stop2(400, "invalid_fields");
    const saved = await out(`UPDATE partner_contact_location SET tick=?,received=?,cipher=?
    WHERE space=? AND sender=? AND token=? AND lease=? AND expires>? AND tick<? AND ${guard}
    RETURNING expires`, v.tick, now, v.cipher, s, me, actor.digest, v.lease, now, v.tick, ...args).first();
    if (!saved) {
      await ensured();
      stop2(409, "location_lease_inactive");
    }
    return reply2({ space: s, expires: saved.expires, now });
  }
  if (route === "POST /v6/contact/location/stop") {
    const v = await body(["lease"]);
    if (typeof v.lease !== "string" || !uuid.test(v.lease)) stop2(400, "invalid_fields");
    await out(
      `DELETE FROM partner_contact_location WHERE space=? AND sender=? AND token=? AND lease=? AND ${guard}`,
      s,
      me,
      actor.digest,
      v.lease,
      ...args
    ).run();
    await ensured();
    return reply2({ space: s, stopped: true });
  }
  if (route === "POST /v6/contact/location/peer") {
    await body([]);
    const record = await out(`SELECT p.sender,p.lease,p.tick,p.cipher,p.received,p.expires FROM shared_spaces j
    LEFT JOIN partner_contact_location p ON p.space=j.id AND p.sender=CASE WHEN j.owner=? THEN j.mate ELSE j.owner END
      AND p.expires>? AND p.received>? AND p.cipher IS NOT NULL
      AND EXISTS(SELECT 1 FROM shared_sessions sender WHERE sender.token=p.token AND sender.user=p.sender AND sender.expires>?)
    WHERE ${pairSQL}`, me, now, now - FRESH_MS, now, ...args).first();
    if (!record) stop2(403, "pair_required");
    const point = record.sender ? { ...record, availableUntil: Math.min(record.expires, record.received + FRESH_MS) } : null;
    return reply2({ space: s, now, point });
  }
  stop2(404, "not_found");
}
__name(contact, "contact");
var ROOT = "/v6/contact/";
var encoder = new TextEncoder();
var decoder = new TextDecoder("utf-8", { fatal: true });
var Issue = class extends Error {
  static {
    __name(this, "Issue");
  }
  constructor(status, code) {
    super(code);
    this.status = status;
  }
};
var stop = /* @__PURE__ */ __name((status, code) => {
  throw new Issue(status, code);
}, "stop");
var db = /* @__PURE__ */ __name((env, query, ...args) => env.DB.prepare(query).bind(...args), "db");
var reply = /* @__PURE__ */ __name((v, status = 200) => Response.json(v, { status, headers: {
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
  "Referrer-Policy": "no-referrer"
} }), "reply");
function assertFields(v, fields) {
  if (!v || typeof v !== "object" || Array.isArray(v) || Object.keys(v).length !== fields.length || fields.some((k) => !Object.hasOwn(v, k))) stop(400, "invalid_fields");
}
__name(assertFields, "assertFields");
async function input(req, limit = 7e3) {
  if (req.headers.get("Content-Type")?.split(";")[0] !== "application/json") stop(415, "json_required");
  const reader = req.body?.getReader();
  if (!reader) stop(400, "bad_json");
  const out = new Uint8Array(limit);
  let n = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (n + value.length > limit) {
      await reader.cancel();
      stop(413, "too_large");
    }
    out.set(value, n);
    n += value.length;
  }
  try {
    return JSON.parse(decoder.decode(out.subarray(0, n)));
  } catch {
    stop(400, "bad_json");
  }
}
__name(input, "input");
async function authorize(req, env) {
  const raw = req.headers.get("Authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1];
  if (!raw) stop(401, "login_required");
  const digest = Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode("partner-v3:session:" + raw))), (b) => b.toString(16).padStart(2, "0")).join("");
  const found = await db(env, "SELECT user FROM shared_sessions WHERE token=? AND expires>?", digest, Date.now()).first();
  if (!found) stop(401, "login_required");
  return { id: found.user, digest };
}
__name(authorize, "authorize");
async function rate(actor, env) {
  if (env.CONTACT_USER_RATE) {
    if (!(await env.CONTACT_USER_RATE.limit({ key: actor.id })).success) stop(429, "slow_down");
    return;
  }
  const minute = Math.floor(Date.now() / 6e4);
  const added = await db(env, `INSERT INTO partner_contact_rate(user,bucket,hits)
    VALUES(?,?,1) ON CONFLICT(user) DO UPDATE SET bucket=excluded.bucket,
    hits=CASE WHEN partner_contact_rate.bucket=excluded.bucket THEN partner_contact_rate.hits+1 ELSE 1 END
    WHERE partner_contact_rate.bucket<>excluded.bucket OR partner_contact_rate.hits<90 RETURNING hits`, actor.id, minute).first();
  if (!added) stop(429, "slow_down");
}
__name(rate, "rate");
var contact_worker_default = {
  async fetch(req, env) {
    const u = new URL(req.url), path = u.pathname;
    try {
      if (!path.startsWith(ROOT) || u.search) stop(404, "not_found");
      if (req.method === "GET" && path === ROOT + "health") {
        if (env.CONTACT_V1_ENABLED !== "1" || !env.DB) stop(503, "contact_unavailable");
        const tables = await db(env, "SELECT COUNT(*) n FROM sqlite_master WHERE type='table' AND name IN ('partner_contact_chat','partner_contact_location','partner_contact_rate','partner_contact_read')").first();
        if (tables?.n !== 4) stop(503, "contact_unavailable");
        return reply({ ok: true, version: 1, readReceipts: true });
      }
      if (env.CONTACT_V1_ENABLED !== "1") stop(404, "not_found");
      if (req.method !== "POST" || !env.DB) stop(503, "contact_unavailable");
      const actor = await authorize(req, env);
      await rate(actor, env);
      const space = await db(env, "SELECT id,owner,mate FROM shared_spaces WHERE closed=0 AND mate IS NOT NULL AND (owner=? OR mate=?)", actor.id, actor.id).first();
      if (!space) stop(403, "pair_required");
      return await contact({ req, u, route: "POST " + path, env, actor, space, db, stop, input, assertFields, reply });
    } catch (e) {
      return e instanceof Issue ? reply({ error: e.message }, e.status) : reply({ error: "contact_unavailable" }, 503);
    }
  },
  async scheduled(_event, env, ctx) {
    if (env.CONTACT_V1_ENABLED !== "1" || !env.DB) return;
    ctx.waitUntil(retireLocation(env, Date.now()));
  }
};
async function retireLocation(env, now) {
  await db(env, "DELETE FROM partner_contact_location WHERE expires<=?", now).run();
  await db(env, "UPDATE partner_contact_location SET cipher=NULL WHERE cipher IS NOT NULL AND received<=?", now - 45e3).run();
  await db(env, "DELETE FROM partner_contact_rate WHERE bucket<?", Math.floor(now / 6e4) - 5).run();
}
__name(retireLocation, "retireLocation");
export {
  contact_worker_default as default,
  retireLocation
};
//# sourceMappingURL=contact-worker.js.map
