// Separate development-only entry point. No account, diary, personal conversation or paid route.
import { Failure, fail, reply, readJSON, digest, timed, infer } from "./provider.mjs";
import { validatePilot, chatPrompt, chatText, validateQuestion, questionPrompt } from "./chat.mjs";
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

// Distribution is private. A ticket can bind one independently generated
// installation credential. Neither a Partner identity nor a phone ID is used.
async function installation(auth, env, country, now) {
  const fields = /^PartnerDevice (ios|android)\.([0-9a-f]{64})(?:\.([0-9a-f]{64}))?$/.exec(auth);
  if (!fields) fail(401,"approval_required");
  if (country !== "US" || env.INSTALL_ENABLED !== "true" ||
      typeof env.PILOT_INSTALL !== "string") fail(403,"local_only");
  const grants = /^US:(\d{10}):([0-9a-f]{64}):([0-9a-f]{64})$/.exec(env.PILOT_INSTALL);
  if (!grants || grants[2] === grants[3]) fail(403,"local_only");
  const issued = Number(grants[1]) * 1000;
  if (now < issued) fail(403,"local_only");
  const [,platform,credential,ticket] = fields;
  const invitation = grants[platform === "ios" ? 2 : 3];
  if (ticket && await digest("invite-v1:"+platform+":"+ticket) !== invitation) fail(403,"local_only");
  return {
    subject:await digest("device-v1:"+platform+":"+credential),
    install:{invitation,presented:!!ticket,open:now < issued + week}
  };
}

// Internal release channel only. Shared by both test packages, never derived from
// a phone, account, installation, IP address or Partner session. No enrollment.
async function checkBuild(auth, env, country) {
  const match = /^PartnerBuild ([a-f0-9]{64})$/.exec(auth);
  if (!match) fail(401,"invalid_build");
  if (env.DIRECT_ENABLED !== "true" || !["JP","US"].includes(country) ||
      !/^[0-9a-f]{64}$/.test(env.CHAT_BUILD_SHA256 ?? "") ||
      await digest("chat-build-v1:" + match[1]) !== env.CHAT_BUILD_SHA256) fail(403,"local_only");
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
        const direct = url.pathname === "/v1/ai/ask";
        const ask = direct || url.pathname === "/v1/ai/install/ask";
        const deviceChat = !direct && (ask || url.pathname === "/v1/ai/install/chat");
        if (!direct && !deviceChat && url.pathname !== "/v1/ai/chat") fail(404, "not_found");
        if (request.method !== "POST") fail(405, "method_not_allowed");
        const auth = request.headers.get("Authorization") ?? "";
        if (!direct && !deviceChat && !/^PartnerQA [0-9a-f]{64}$/.test(auth)) fail(401,"approval_required");
        if (deviceChat && !auth) fail(401,"approval_required");
        if ((ask && env.QUESTIONS_ENABLED !== "true") || !env.GEMINI_API_KEY || env.GEMINI_SERVICE_TIER !== "free" ||
            env.ORIGINAL_TEXT_ENABLED !== "false" || env.PILOT_ENABLED !== "true") fail(403,"local_only");
        let legacy;
        if (direct) {
          await checkBuild(auth,env,request.cf?.country);
        } else {
          const {subject,install} = deviceChat
            ? await installation(auth,env,request.cf?.country,clock())
            : {subject:(await digest(auth)).slice(0,32)};
          if (!deviceChat && !reviewed(env.PILOT_REVIEW,request.cf?.country,subject,clock())) fail(403,"local_only");
          legacy = {subject, install, charge:0, ceiling:0, pilot:true};
        }
        const limit = direct ? 16384 : ask ? 8192 : 512;
        const body = await timed(2500, () => readJSON(request, limit, 400));
        const input = ask ? validateQuestion(body,direct) : validatePilot(body);
        if (!input) fail(400,"invalid_request");
        if (legacy) {
          const authorization = env.QUOTA.get(env.QUOTA.idFromName("free-qa-v1"));
          const receipt = await timed(2000, signal => authorization.fetch("https://quota.internal/reserve", {
            method:"POST", signal, body: JSON.stringify(legacy)
          }));
          // Only this pre-inference challenge permits a single automatic resubmission.
          if (deviceChat && receipt.status === 428) fail(428,"invite_required");
          if (receipt.status === 403) fail(403,"local_only");
          if (receipt.status === 429) fail(429,"limited");
          if (receipt.status !== 200) fail(503,"unavailable");
        }
        const project = {GEMINI_MODEL:model,GEMINI_API_KEY:env.GEMINI_API_KEY};
        const prompt = ask ? questionPrompt(input,direct) : chatPrompt(input);
        const result = await timed(14000, signal => infer(project,send,prompt,signal,direct ? 32768 : 16384));
        const text = chatText(result,direct);
        if (text === null) fail(502,"unavailable");
        if (ask) return reply({version:1,kind:"answer",source:"gemini",language:input.language,tone:input.tone,text});
        return reply({version:1,kind:"chat",source:"gemini",...input,text});
      } catch (error) {
        if (!(error instanceof Failure)) return reply({error:"unavailable"},503);
        // Throttle rejected credentials and first-use challenges only. An IP
        // shared by both phones must never impose a second chat quota.
        if ([401,403,428].includes(error.status)) {
          try {
            const key = await digest(request.headers.get("CF-Connecting-IP") || "unknown");
            if (!(await env.INGRESS.limit({key})).success) return reply({error:"limited"},429);
          } catch {
            return reply({error:"unavailable"},503);
          }
        }
        return reply({error:error.message},error.status);
      }
    }
  };
}
export default createPilot();
