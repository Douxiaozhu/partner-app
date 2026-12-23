import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { createWorker, validate, AIQuota } from "./worker.mjs";

const sample = { kind: "date", language: "zh-Hans", topic: "walk", round: "0", city: "tokyo",
  day: "weekend", slot: "morning", budget: "low" };
const note = { kind: "note", language: "ko", topic: "warm", round: "2" };
const bearer = "Bearer " + "a".repeat(64);
const url = "https://partner.invalid/v1/ai/";
function storage() {
  const db = new DatabaseSync(":memory:");
  let alarm = null;
  return {
    sql: { exec(query, ...args) {
      const rows = db.prepare(query).all(...args);
      return { toArray: () => rows };
    } },
    transactionSync(callback) {
      db.exec("BEGIN");
      try { const value = callback(); db.exec("COMMIT"); return value; }
      catch (e) { db.exec("ROLLBACK"); throw e; }
    },
    async getAlarm() { return alarm; },
    async setAlarm(time) { alarm = time; }
  };
}
function harness(overrides = {}) {
  const calls = [];
  const state = storage();
  const limiter = new AIQuota({ storage: state });
  const env = {
    INGRESS: { limit: async () => ({ success: true }) },
    QUOTA: { idFromName: key => key, get: () => ({ fetch: (url, init) => limiter.fetch(new Request(url, init)) }) },
    ...overrides
  };
  const worker = createWorker(async (path, options) => {
    calls.push({ path, options });
    if (path === "https://partner-sync.shidoudou.ccwu.cc/v5/password/status") {
      return env.auth ? env.auth() : Response.json({ configured: false });
    }
    return env.model();
  });
  async function post(body = sample, auth = bearer, country = "JP", type = "application/json") {
    const request = new Request(url + "generate", {
      method: "POST", headers: { authorization: auth, "Content-Type": type },
      body: typeof body === "string" ? body : JSON.stringify(body)
    });
    Object.defineProperty(request, "cf", { value: { country } });
    return worker.fetch(request, env);
  }
  return { env, post, calls, worker, state, limiter };
}

test("health is anonymous, minimal and does not touch bindings or a provider", async () => {
  const { worker, calls } = harness();
  const res = await worker.fetch(new Request(url + "health"), {});
  assert.deepEqual(await res.json(), { ok: true });
  assert.equal(res.headers.get("cache-control"), "no-store");
  assert.equal((await worker.fetch(new Request(url + "generate"), {})).status, 405);
  assert.equal((await worker.fetch(new Request(url + "health?x"), {})).status, 400);
  assert.equal((await worker.fetch(new Request(url.replace("https:", "http:") + "health"), {})).status, 400);
  assert.equal(calls.length, 0);
});
test("auth is mandatory, accepts only existing active sessions, fails closed on bad replies", async () => {
  const { post, calls, env } = harness();
  for (const auth of ["", "Basic abc", "Bearer fake", bearer + "x"]) assert.equal((await post(sample, auth)).status, 401);
  assert.equal(calls.length, 0);
  for (const [code, expected] of [[401,401],[403,401],[429,429],[500,503],[302,503]]) {
    env.auth = () => new Response(null, { status: code });
    assert.equal((await post()).status, expected);
  }
  env.auth = () => Response.json({ configured: "yes" });
  assert.equal((await post()).status, 503);
  env.auth = () => { throw Error("synthetic account outage"); };
  assert.deepEqual(await (await post()).json(), { error: "unavailable" });
  assert.equal(calls[0].options.redirect, "error");
  assert.equal(calls[0].options.method, "GET");
  assert.equal(calls[0].options.body, undefined);
});
test("strict schema rejects personal fields, arbitrary text, bad kinds, encoded and oversized inputs", async () => {
  const { post, calls } = harness();
  for (const field of ["name","chat","photo","gift","location","journal","account","prompt","provider","date","__proto__"]) {
    assert.equal((await post({ ...sample, [field]: "fixture" })).status, 400);
  }
  for (const body of ["{", "null", "[]", " ".repeat(600) + JSON.stringify(note),
    { ...note, city: "tokyo" }, { ...note, kind: "memory" }, { ...sample, city: ["other"] },
    { ...sample, city: "free text" }, { ...sample, topic: "warm" }, { ...note, language: "ko\n" },
    { ...sample, round: 2 }, { ...sample, slot: "10:00" }]) {
    assert.equal((await post(body)).status, 400);
  }
  assert.equal((await post(note, bearer, "JP", "text/plain")).status, 400);
  assert.equal(calls.length, 0);
});
test("mock ranks two reviewed options in all languages, never calls a model", async () => {
  for (const language of ["zh-Hans","zh-Hant","en","ja","ko"]) {
    const { post, calls } = harness();
    for (const input of [sample, { ...sample, kind: "place", topic: "photo" }, note]) {
      const res = await post({ ...input, language });
      const out = await res.json();
      assert.equal(res.status, 200);
      assert.equal(out.source, "mock");
      assert.equal(out.language, language);
      assert.equal(out.kind, input.kind);
      assert.equal(new Set(out.ideas).size, 2);
      assert.ok(out.ideas.every(x => new RegExp("^" + input.topic + "[.][012]$").test(x)));
    }
    assert.equal(calls.length, 3);
  }
});

test("ingress and distributed quotas fail closed, persist and reserve atomically", async () => {
  const { post, env, limiter, calls, state } = harness();
  env.INGRESS.limit = () => ({ success: false });
  assert.equal((await post()).status, 429);
  assert.equal(calls.length, 0);
  env.INGRESS.limit = () => ({ success: true });
  const responses = await Promise.all(Array.from({ length: 9 }, () => post()));
  assert.equal(responses.filter(r => r.status === 200).length, 4);
  assert.equal(responses.filter(r => r.status === 429).length, 5);
  assert.equal((await post(note, "Bearer " + "b".repeat(64))).status, 200);
  assert.equal(JSON.stringify(state.sql.exec("SELECT * FROM usage").toArray()).includes("a".repeat(64)), false);
  env.QUOTA = undefined;
  assert.equal((await post()).status, 503);
  const next = new AIQuota({ storage: state });
  for (let i = 0; i < 20; i++) assert.equal(next.reserve("a", 1, 21, i * 60000), 200);
  assert.equal(limiter.reserve("a", 1, 21, 3600000), 429);
  assert.equal(next.reserve("b", 2, 21, 3600000), 403);
  assert.equal(next.reserve("b", 1, 21, 3600000), 200);
  assert.equal(next.reserve("a", 2, 21, 86400000), 200);
  for (let n = 1; n < 500; n++) assert.equal(next.reserve("u" + n, 0, 0, 86400000), 200);
  assert.equal(next.reserve("last", 0, 0, 86400000), 429);
  await next.alarm();
  assert.equal(state.sql.exec("SELECT 1 FROM usage WHERE day < 2").toArray().length, 0);
  assert.equal(state.sql.exec("SELECT 1 FROM usage").toArray().length, 2);
});

// All HTTP is injected, including eligibility and the upstream contract. No process environment.
const eligible = ({ subject, country }) => ({ subject, country, adult: true, audienceApproved: true,
  actualRegionVerified: true, freeTierAllowed: true, termsApproved: true });
const stub = {
  AI_PROVIDER: "gemini", LIVE_ENABLED: "true", GEMINI_MODEL: "gemini-fixture",
  APPROVED_COUNTRIES: "JP", MAX_CALL_MICRO_USD: "2", DAILY_BUDGET_MICRO_USD: "4",
  ELIGIBILITY: { check: eligible }, GEMINI_API_KEY: "not-a-key"
};
test("no live fallback on missing approval, unsupported regions or unconfirmed budgets", async () => {
  for (const override of [{ LIVE_ENABLED: "false" }, { GEMINI_MODEL: "" }, { GEMINI_API_KEY: "" },
    { APPROVED_COUNTRIES: "" }, { DAILY_BUDGET_MICRO_USD: "0" }, { AI_PROVIDER: "other" },
    { ELIGIBILITY: undefined }, ...["adult","actualRegionVerified","audienceApproved","freeTierAllowed","termsApproved"]
      .map(key => ({ ELIGIBILITY: { check: arg => ({ ...eligible(arg), [key]: false }) } }))]) {
    const { post, calls } = harness({ ...stub, ...override });
    assert.equal((await post()).status, 403);
    assert.equal(calls.length, 1);
  }
  assert.equal((await harness(stub).post(sample, bearer, "XX")).status, 403);
});
test("synthetic upstream receives only normalized fields, never auth or arbitrary output", async () => {
  const { post, calls, env } = harness(stub);
  const candidate = text => Response.json({ candidates: [{ finishReason: "STOP", content: { parts: [{ text }] } }] });
  env.model = () => candidate("2");
  assert.deepEqual((await (await post(note)).json()).ideas, ["warm.2","warm.0"]);
  const { options, path } = calls[1];
  assert.ok(path.startsWith("https://generativelanguage.googleapis.com/") && !path.includes("?"));
  assert.equal(options.redirect, "error");
  assert.ok(!JSON.stringify(options).includes(bearer));
  assert.ok(!options.body.includes("not-a-key") && !options.body.includes("country"));
  assert.equal(JSON.parse(options.body).generationConfig.maxOutputTokens, 64);
  env.model = () => candidate("Invented restaurant, open all night");
  assert.equal((await post()).status, 502);
  assert.equal((await post()).status, 403);
  assert.equal(calls.length, 5);
  assert.throws(() => validate({ ...sample, topic: "system" }));
});
test("timeouts abort upstream and return only a stable code", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const started = Promise.withResolvers();
  const { post } = harness({ auth: () => { started.resolve(); return new Promise(() => {}); } });
  const pending = post();
  await started.promise;
  t.mock.timers.tick(3100);
  const res = await pending;
  assert.equal(res.status, 504);
  assert.deepEqual(await res.json(), { error: "timeout" });
});

test("the same contract vectors run in Swift, Java and the Worker", async () => {
  const vectors = (await import("./vectors.json", { with: { type: "json" } })).default;
  const { post } = harness();
  for (const vector of vectors) {
    assert.deepEqual(await (await post(vector.request)).json(), vector.response);
  }
});

test("CN and missing country cannot invoke live generation even with mistaken approval", async () => {
  for (const country of ["CN", "XX", "", "cn", "T1", null]) {
    let checked = false;
    const {post, calls} = harness({...stub, APPROVED_COUNTRIES: "JP,CN,XX,T1",
      ELIGIBILITY: {check: arg => { checked = true; return eligible(arg); }}});
    const res = await post(sample, bearer, country);
    assert.equal(res.status, 403);
    assert.deepEqual(await res.json(), {error:"local_only"});
    assert.equal(checked, false);
    assert.equal(calls.length, 1); // auth only, never the provider
  }
});

test("mock with CN metadata still requires auth, shares no city with any model and obeys quota", async () => {
  const {post, calls} = harness();
  assert.equal((await post(sample, "", "CN")).status, 401);
  const res = await post({...sample,city:"beijing"}, bearer, "CN");
  assert.equal(res.status, 200);
  assert.equal((await res.json()).source, "mock");
  assert.equal(calls.length, 1);
  assert.equal(calls[0].options.body, undefined);
  for (const extra of [{city:"nanjing"}, {duration:180}, {venue:"arbitrary"}]) {
    assert.equal((await post({...sample,...extra}, bearer, "CN")).status, 400);
  }
  assert.equal(calls.length,1);
  const limited = harness({INGRESS:{limit:async()=>({success:false})}});
  assert.equal((await limited.post(sample,bearer,"CN")).status, 429);
  assert.equal(limited.calls.length,0);
});

test("DNS failure, timeout-like disconnect and captive portal cannot leak errors or trigger replay", async () => {
  for (const auth of [async () => {throw new TypeError("synthetic DNS error");},
                      async () => {throw new DOMException("synthetic timeout", "TimeoutError");},
                      async () => new Response("<html>portal</html>", {status:200}),
                      async () => Response.redirect("https://portal.invalid/",302)]) {
    const { post, calls } = harness({...stub, auth});
    const response = await post();
    assert.equal(response.status,503);
    assert.deepEqual(await response.json(),{error:"unavailable"});
    assert.equal(calls.length,1);
  }
});
