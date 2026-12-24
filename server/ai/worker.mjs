import { validateChat, chatPrompt, chatText, validateConversation, conversationPrompt } from "./chat.mjs";
export { AIQuota } from "./quota.mjs";

const accountStatus = "https://partner-sync.shidoudou.ccwu.cc/v5/password/status";
const labels = {
  walk: ["colour walk", "sketch exchange", "photo scavenger hunt"],
  art: ["gallery game", "book swap", "drawing challenge"],
  food: ["two small dishes", "dessert tasting", "picnic"],
  cafe: ["reading cafe", "bakery", "tea house"],
  meal: ["noodle shop", "sharing plates", "set menu"],
  photo: ["architecture", "greenery", "reflections"],
  warm: ["gratitude", "ordinary days", "next year"],
  playful: ["teamwork", "dessert", "inside joke"],
  poetic: ["seasons", "light", "a journey"]
};
const schema = {
  kind: ["date", "place", "note"],
  language: ["zh-Hans", "zh-Hant", "en", "ja", "ko"],
  round: ["0", "1", "2"],
  city: ["other", "beijing", "shanghai", "guangzhou", "shenzhen", "hangzhou", "chengdu", "taipei", "tokyo", "seoul"],
  slot: ["morning", "afternoon", "evening"],
  day: ["weekday", "weekend"],
  budget: ["low", "mid", "high"]
};
const topics = { date: ["walk","art","food"], place: ["cafe","meal","photo"], note: ["warm","playful","poetic"] };
class Failure extends Error {
  constructor(status, code) { super(code); this.status = status; }
}
function fail(status, code) { throw new Failure(status, code); }
function reply(body, status = 200) {
  return Response.json(body, { status, headers: { "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" } });
}

async function readJSON(message, limit, status) {
  const reject = () => fail(status, status === 400 ? "invalid_request" : "unavailable");
  if (Number(message.headers.get("content-length")) > limit || !message.body ||
      !/^application\/json(?:\s*;\s*charset=utf-8)?$/i.test(message.headers.get("content-type") ?? "")) reject();
  const reader = message.body.getReader();
  const buffer = new Uint8Array(limit);
  let used = 0;
  try {
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      if (used + value.byteLength > limit) { void reader.cancel().catch(() => {}); reject(); }
      buffer.set(value, used);
      used += value.byteLength;
    }
    return JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(buffer.subarray(0, used)));
  } catch { reject(); }
}

// Rebuild from a finite vocabulary. No prompt, account, exact date/time, city text,
// journal fields, location, partner context or memory summary can reach a provider.
export function validate(body) {
  const invalid = () => fail(400, "invalid_request");
  if (!schema.kind.includes(body?.kind) || !topics[body.kind].includes(body.topic)) invalid();
  const keys = body.kind === "note" ? ["kind","language","round"] : Object.keys(schema);
  if (Object.keys(body).length !== keys.length + 1) invalid();
  const input = { topic: body.topic };
  for (const key of keys) {
    if (!schema[key].includes(body[key])) invalid();
    input[key] = body[key];
  }
  return Object.freeze(input);
}

async function timed(ms, action) {
  const controller = new AbortController();
  let timer;
  try {
    return await Promise.race([
      action(controller.signal),
      new Promise((_, reject) => {
        timer = setTimeout(() => { reject(new Failure(504, "timeout")); controller.abort(); }, ms);
      })
    ]);
  } finally { clearTimeout(timer); }
}
async function digest(value) {
  const data = await crypto.subtle.digest("SHA-256", new TextEncoder().encode("partner-ai-v1:" + value));
  return Array.from(new Uint8Array(data), x => x.toString(16).padStart(2, "0")).join("");
}

async function authenticate(authorization, send) {
  if (!/^Bearer [0-9a-f]{64}$/.test(authorization ?? "")) fail(401, "login_required");
  return timed(3000, async signal => {
    const res = await send(accountStatus, {
      method: "GET", redirect: "error", cache: "no-store", signal,
      headers: { Authorization: authorization }
    });
    if (res.status === 401 || res.status === 403) fail(401, "login_required");
    if (res.status === 429) fail(429, "limited");
    if (res.status !== 200 || typeof (await readJSON(res, 512, 503))?.configured !== "boolean") {
      fail(503, "unavailable");
    }
    // Both configured and legacy unconfigured accounts passed session authentication.
    return digest(authorization);
  });
}

// /generate only ranks reviewed alternatives. /chat has a separate bounded text contract.
// Interface: { name, generate(validatedInput, abortSignal) => Promise<"0"|"1"|"2"> }.
export class MockProvider {
  name = "mock";
  // The mobile client renders its own reviewed response for this validated selection.
  async chat() { return null; }
  async generate(input) {
    const offset = input.kind === "note" ? 0 :
      schema.city.indexOf(input.city) + schema.budget.indexOf(input.budget) +
      schema.day.indexOf(input.day) + schema.slot.indexOf(input.slot);
    return String((Number(input.round) + offset) % 3);
  }
}
export class GeminiProvider {
  name = "gemini";
  constructor(env, send) { this.env = env; this.send = send; }
  async generate(input, signal) {
    const prompt = "Select one idea for two adults. Return just its zero-based index (0, 1 or 2). " +
      "Use round to vary the choice. " + JSON.stringify({ ...input, choices: labels[input.topic] });
    const result = await this.infer({ contents: [{ parts: [{ text: prompt }] }],
      generationConfig: { candidateCount: 1, maxOutputTokens: 64 } }, signal, 8192);
    const candidate = result?.candidates?.[0];
    const parts = candidate?.content?.parts;
    if (candidate?.finishReason !== "STOP" || parts?.length !== 1 || typeof parts[0]?.text !== "string") {
      fail(502, "unavailable");
    }
    return parts[0].text.trim();
  }
  async chat(input, signal, original) {
    const payload = original ? conversationPrompt(input) : chatPrompt(input);
    const text = chatText(await this.infer(payload, signal, 16384));
    if (text === null) fail(502, "unavailable");
    return text;
  }
  async infer(payload, signal, limit) {
    const res = await this.send("https://generativelanguage.googleapis.com/v1beta/models/" +
      this.env.GEMINI_MODEL + ":generateContent", {
      method: "POST", redirect: "error", signal,
      headers: { "Content-Type": "application/json", "x-goog-api-key": this.env.GEMINI_API_KEY },
      body: JSON.stringify(payload)
    });
    if (res.status === 429) fail(429, "limited");
    if (!res.ok) fail(502, "unavailable");
    return readJSON(res, limit, 502);
  }
}

// For the unpaid tier, refuse paid-only territories even
// if a country was accidentally added to the allowlist. Approval remains mandatory.
const noFreeTier = new Set(("CN GB CH AT BE BG HR CY CZ DK EE FI FR DE GR HU IE IT LV LT LU " +
  "MT NL PL PT RO SK SI ES SE IS LI NO").split(" "));

function originalEnabled(env) {
  return env.AI_PROVIDER === "gemini" && env.LIVE_ENABLED === "true" &&
    env.LIVE_CHAT_ENABLED === "true" && env.ORIGINAL_TEXT_ENABLED === "true" &&
    env.GEMINI_SERVICE_TIER === "paid";
}

async function chooseProvider(request, env, subject, send, chat, original) {
  if (original && !originalEnabled(env)) fail(403, "local_only");
  if ((env.AI_PROVIDER ?? "mock") === "mock") return { provider: new MockProvider(), charge: 0, ceiling: 0 };
  const denied = () => fail(403, "local_only");
  const country = request.cf?.country;
  // No client assertion, language, selected city or Worker egress location establishes eligibility.
  // A separately reviewed private service must verify each session and actual region.
  // Mainland China is outside the current Gemini API availability list.
  // A mistaken allowlist or eligibility-fixture configuration must not turn it on.
  const tier = env.GEMINI_SERVICE_TIER ?? "free";
  if (!["free","paid"].includes(tier) || country === "CN" || (tier === "free" && noFreeTier.has(country)) || (chat && env.LIVE_CHAT_ENABLED !== "true") || env.AI_PROVIDER !== "gemini" || env.LIVE_ENABLED !== "true" ||
      !/^gemini-[a-z0-9.-]{1,64}$/.test(env.GEMINI_MODEL ?? "") ||
      !/^[A-Z]{2}$/.test(country ?? "") || country === "XX" ||
      !(env.APPROVED_COUNTRIES ?? "").split(",").includes(country) ||
      !env.ELIGIBILITY?.check) denied();
  const [charge, ceiling] = [env.MAX_CALL_MICRO_USD, env.DAILY_BUDGET_MICRO_USD].map(value =>
    /^[1-9][0-9]{0,8}$/.test(value ?? "") ? Number(value) : 0);
  if (!charge || charge > ceiling) denied();
  const proof = await timed(2000, () => env.ELIGIBILITY.check({ subject, country, tier, operation: original ? "conversation" : chat ? "chat" : "generate" }));
  if (proof?.subject !== subject || proof.country !== country || proof.adult !== true ||
      proof.audienceApproved !== true ||
      (tier === "free" ? proof.freeTierAllowed !== true :
        (proof.billedProjectVerified !== true || proof.paidUseApproved !== true)) ||
      (original && proof.originalTextApproved !== true) ||
      proof.actualRegionVerified !== true || proof.termsApproved !== true ||
      (chat && (proof.chatApproved !== true || proof.professionalUseApproved !== true)) ||
      !env.GEMINI_API_KEY) denied();
  return { provider: new GeminiProvider(env, send), charge, ceiling };
}

export function createWorker(send = fetch) {
  return {
    async fetch(request, env) {
      try {
        const url = new URL(request.url);
        if (url.protocol !== "https:" || url.search) fail(400, "invalid_request");
        if (url.pathname === "/v1/ai/health" && request.method === "GET") return reply({ ok: true });
        const original = url.pathname === "/v1/ai/conversation";
        const chat = original || url.pathname === "/v1/ai/chat";
        if (!chat && url.pathname !== "/v1/ai/generate") fail(404, "not_found");
        if (request.method !== "POST") fail(405, "method_not_allowed");
        const ip = request.headers.get("CF-Connecting-IP") || "unknown";
        if (!(await env.INGRESS.limit({ key: await digest(ip) })).success) fail(429, "limited");
        // Reject disabled text requests before reading any body. Check the session
        // and project proof before decoding private content on an enabled route.
        if (original && !originalEnabled(env)) fail(403, "local_only");
        const authorization = request.headers.get("authorization");
        const verified = original ? await authenticate(authorization, send) : null;
        const selected = original ? await chooseProvider(request,env,verified,send,true,true) : null;
        const body = await timed(2500, () => readJSON(request, original ? 24576 : 512, 400));
        const input = original ? validateConversation(body) : chat ? validateChat(body) : validate(body);
        if (!input) fail(400, "invalid_request");
        const subject = verified ?? await authenticate(authorization, send);
        const { provider, charge, ceiling } = selected ?? await chooseProvider(request, env, subject, send, chat, false);
        const limiter = env.QUOTA.get(env.QUOTA.idFromName("global-v1"));
        const receipt = await timed(2000, signal => limiter.fetch("https://quota.internal/reserve", {
          method: "POST", signal, body: JSON.stringify({ subject, charge, ceiling })
        }));
        if (receipt.status === 429) fail(429, "limited");
        if (receipt.status === 403) fail(403, "budget_exhausted");
        if (receipt.status !== 200) fail(503, "unavailable");
        if (chat) {
          const text = await timed(9000, signal => provider.chat(input, signal, original));
          if (original) return reply({version:1,kind:"conversation",source:provider.name,language:input.language,text});
          return reply({ version: 1, kind: "chat", source: provider.name, ...input, text });
        }
        const first = await timed(6500, signal => provider.generate(input, signal));
        if (!schema.round.includes(first)) fail(502, "unavailable");
        const ideas = [first, String((Number(first) + 1) % 3)].map(id => input.topic + "." + id);
        return reply({ version: 1, source: provider.name, kind: input.kind, language: input.language, ideas });
      } catch (error) {
        return error instanceof Failure ? reply({ error: error.message }, error.status) : reply({ error: "unavailable" }, 503);
      }
    }
  };
}
export default createWorker();
