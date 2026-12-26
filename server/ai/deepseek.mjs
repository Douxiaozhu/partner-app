// Dedicated, opt-in QA Worker. No account, sync or Gemini bindings.
import { Failure, fail, digest, reply, timed, readJSON } from "./provider.mjs";
import { validateQuestion, questionPrompt, chatText } from "./chat.mjs";
export { AIQuota } from "./quota.mjs";

const previews = new Map([
  ["zh-Hans", "模拟回复 · DeepSeek 尚未启用。"],
  ["zh-Hant", "模擬回覆 · 尚未啟用 DeepSeek。"],
  ["en", "Test reply · DeepSeek is not enabled."],
  ["ja", "テスト応答 · DeepSeek は無効です。"],
  ["ko", "테스트 답변 · DeepSeek가 비활성화되어 있습니다."]
]);

// No dates, counts, symptoms, notes, open text or identifiers. The model can
// prioritize one reviewed insight, never prescribe or supply a date.
function validateCycle(body) {
  if (!body || Object.keys(body).sort().join() !== "history,language,trend,variation" ||
      !previews.has(body.language) || !["short","extended"].includes(body.history) ||
      !["shorter","similar","longer"].includes(body.trend) ||
      !["narrow","wide"].includes(body.variation)) return null;
  return {language:body.language, history:body.history, variation:body.variation, trend:body.trend};
}

function payload(input, cycle) {
  const base = {model:"deepseek-flash", thinking:{type:"disabled"}, stream:false};
  if (cycle) {
    const {history,variation,trend} = input;
    return {...base,max_tokens:64,response_format:{type:"json_object"},messages:[
      {role:"system",content:"Prioritize one educational note for a calendar cycle estimate. " +
        "Choose history for limited evidence, variation for spread or trend for a recent length change. " +
        "short = 3-4 intervals, extended = 5-6. wide = spread above three days. " +
        "Return only JSON like {\"focus\":\"variation\"}. No dates or advice."},
      {role:"user",content:JSON.stringify({history,variation,trend})}
    ]};
  }
  const prompt = questionPrompt(input,true);
  const content = prompt.contents[0].parts.map(part => part.inlineData
    ? {type:"image_url",image_url:{url:"data:image/jpeg;base64," + part.inlineData.data}}
    : {type:"text",text:part.text});
  return {...base,max_tokens:1400,messages:[
    {role:"system",content:prompt.systemInstruction.parts[0].text},
    {role:"user",content:input.image ? content : content.map(x => x.text).join("\n\n")}
  ]};
}

function output(result,cycle) {
  const invalid = () => fail(502,"unavailable");
  const one = result?.choices?.[0], m = one?.message;
  if (result?.choices?.length !== 1 || one?.finish_reason !== "stop" || m?.role !== "assistant" ||
      m.tool_calls || m.refusal || typeof m.content !== "string") invalid();
  if (cycle) {
    let info;
    try { info = JSON.parse(m.content); } catch { invalid(); }
    if (!info || Object.keys(info).join() !== "focus" ||
        !["history","variation","trend"].includes(info.focus)) invalid();
    return {focus:info.focus};
  }
  const text = chatText({candidates:[{finishReason:"STOP",content:{parts:[{text:m.content}]}}]},true);
  if (!text) invalid();
  return {text};
}

async function reserve(env, subject, live) {
  const amount = v => /^[1-9]\d{0,8}$/.test(v) ? Number(v) : 0;
  const charge = live ? amount(env.MAX_CALL_MICRO_CNY) : 0;
  const ceiling = live ? amount(env.DAILY_MICRO_CNY) : 0;
  if (live && (!charge || charge > ceiling)) fail(403,"local_only");
  // One aggregate ledger across both endpoints and all builds. No refund on
  // timeout: an upstream may have already processed a cancelled request.
  const quota = env.QUOTA.get(env.QUOTA.idFromName(live ? "deepseek-live" : "deepseek-mock"));
  const r = await timed(2000, signal => quota.fetch("https://quota.internal/reserve",{
    method:"POST", signal, body:JSON.stringify({subject,charge,ceiling})
  }));
  if (r.status === 429) fail(429,"limited");
  if (r.status === 403) fail(403,"local_only");
  if (r.status !== 200) fail(503,"unavailable");
}

export function createDeepSeek(send = fetch) {
  return { async fetch(request,env) {
    try {
      const url = new URL(request.url);
      if (url.protocol !== "https:" || url.search || url.port || url.username || url.password ||
          !/^partner-ai-deepseek-qa\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.workers\.dev$/.test(url.hostname))
        fail(400,"invalid_request");
      if (url.pathname === "/v1/ai/health" && request.method === "GET") return reply({ok:true});
      const cycle = url.pathname === "/v1/ai/cycle";
      if (!cycle && url.pathname !== "/v1/ai/ask") fail(404,"not_found");
      if (request.method !== "POST") fail(405,"method_not_allowed");
      const key = await digest(request.headers.get("CF-Connecting-IP") || "unknown");
      if (!(await env.INGRESS.limit({key})).success) fail(429,"limited");
      const match = /^PartnerBuild ([0-9a-f]{64})$/.exec(request.headers.get("Authorization") ?? "");
      if (!match) fail(401,"invalid_build");
      const subject = await digest("chat-build-v1:" + match[1]);
      if (subject !== env.CHAT_BUILD_SHA256 || (cycle && env.CYCLE_ENABLED !== "true")) fail(403,"local_only");
      const live = env.AI_PROVIDER === "deepseek";
      if (live ? (env.LIVE_ENABLED !== "true" || !env.DEEPSEEK_API_KEY?.trim()) :
          (env.AI_PROVIDER !== "mock" || env.LIVE_ENABLED !== "false")) fail(403,"local_only");
      const body = await timed(2500, () => readJSON(request,cycle ? 256 : 548864,400));
      const input = cycle ? validateCycle(body) : validateQuestion(body,true);
      if (!input) fail(400,"invalid_request");
      await reserve(env,subject,live);
      const meta = {version:1,language:input.language,source:live ? "deepseek" : "mock",
        ...(cycle ? {kind:"cycle"} : {kind:"answer",tone:input.tone})};
      if (!live) return reply({...meta,...(cycle ? {focus:"history"} : {text:previews.get(input.language)})});
      const result = await timed(18000, async signal => {
        const r = await send("https://api.deepseek.com/chat/completions",{
          method:"POST",redirect:"error",signal,headers:{"Content-Type":"application/json",
            Authorization:"Bearer " + env.DEEPSEEK_API_KEY},body:JSON.stringify(payload(input,cycle))
        });
        // Never forward upstream bodies or headers. The mobile clients suppress
        // immediate chat retries for quota errors, including a depleted API balance.
        if (r.status === 402) fail(429,"provider_quota");
        if (r.status === 429) fail(429,"limited");
        if (r.status === 401 || r.status === 403) fail(502,"provider_access");
        if (r.status === 400 || r.status === 422) fail(502,"provider_request");
        if (r.status !== 200) fail(502,"unavailable");
        return readJSON(r,cycle ? 4096 : 32768,502);
      });
      return reply({...meta,...output(result,cycle)});
    } catch (e) {
      return e instanceof Failure ? reply({error:e.message},e.status) : reply({error:"unavailable"},503);
    }
  }};
}
export default createDeepSeek();
