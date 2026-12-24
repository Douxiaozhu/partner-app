// Separate development-only entry point. No account, diary, paid or raw-text route.
import { Failure, fail, reply, readJSON, digest, timed, infer } from "./provider.mjs";
import { validatePilot, chatPrompt, chatText } from "./chat.mjs";
export { AIQuota } from "./quota.mjs";

const model = "gemini-3.1-flash-lite";
// This private pilot is limited to reviewed adult developers physically in Japan or the United States. Each approval is for one country.
const week = 7 * 86400000;
function reviewed(value, country, subject, now) {
  if ((country !== "JP" && country !== "US") || typeof value !== "string" || value.length > 160) return false;
  const grants = value.split(",");
  if (grants.length > 2) return false;
  return grants.some(grant => {
    const match = /^adult-pro-unbilled:([A-Z]{2}):(\d{4}-\d\d-\d\d):([a-f0-9]{32})$/.exec(grant);
    if (!match || match[0] !== grant || match[1] !== country || match[3] !== subject) return false;
    const start = Date.parse(match[2] + "T00:00:00Z");
    return Number.isFinite(start) && new Date(start).toISOString().startsWith(match[2]) &&
      now >= start && now < start + week;
  });
}

export function createPilot(send = fetch, clock = Date.now) {
  return {
    async fetch(request, env) {
      try {
        const url = new URL(request.url);
        if (url.protocol !== "https:" || url.search || url.port || url.username || url.password ||
            !/^partner-ai-free-qa\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.workers\.dev$/.test(url.hostname))
          fail(400, "invalid_request");
        if (url.pathname === "/v1/ai/health" && request.method === "GET") return reply({ok:true});
        if (url.pathname !== "/v1/ai/chat") fail(404, "not_found");
        if (request.method !== "POST") fail(405, "method_not_allowed");
        const key = await digest(request.headers.get("CF-Connecting-IP") || "unknown");
        if (!(await env.INGRESS.limit({key})).success) fail(429,"limited");
        const auth = request.headers.get("Authorization") ?? "";
        if (!/^PartnerQA [0-9a-f]{64}$/.test(auth)) fail(401,"approval_required");
        const subject = (await digest(auth)).slice(0,32);
        // The owner records a reviewed adult professional-development session
        // in a non-billed project. A Google key by itself cannot grant access.
        if (!reviewed(env.PILOT_REVIEW, request.cf?.country, subject, clock()) ||
            !env.GEMINI_API_KEY || env.GEMINI_SERVICE_TIER !== "free" ||
            env.ORIGINAL_TEXT_ENABLED !== "false" || env.PILOT_ENABLED !== "true")
          fail(403,"local_only");
        const input = validatePilot(await timed(2500, () => readJSON(request, 512, 400)));
        if (!input) fail(400,"invalid_request");
        const limiter = env.QUOTA.get(env.QUOTA.idFromName("free-qa-v1"));
        const receipt = await timed(2000, signal => limiter.fetch("https://quota.internal/reserve", {
          method:"POST", signal, body: JSON.stringify({subject, charge:0, ceiling:0, pilot:true})
        }));
        if (receipt.status === 429) fail(429,"limited");
        if (receipt.status !== 200) fail(503,"unavailable");
        const project = {GEMINI_MODEL:model,GEMINI_API_KEY:env.GEMINI_API_KEY};
        const result = await timed(9000, signal => infer(project,send,chatPrompt(input),signal,16384));
        const text = chatText(result);
        if (text === null) fail(502,"unavailable");
        return reply({version:1,kind:"chat",source:"gemini",...input,text});
      } catch (error) {
        return error instanceof Failure ? reply({error:error.message}, error.status) : reply({error:"unavailable"},503);
      }
    }
  };
}
export default createPilot();
