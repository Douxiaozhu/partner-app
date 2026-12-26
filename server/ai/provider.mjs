export class Failure extends Error {
  constructor(status, code) { super(code); this.status = status; }
}
export function fail(status, code) { throw new Failure(status, code); }
export function reply(body, status = 200) {
  return Response.json(body, { status, headers: { "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" } });
}

export async function readJSON(message, limit, status) {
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

export async function timed(ms, action) {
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
export async function digest(value) {
  const data = await crypto.subtle.digest("SHA-256", new TextEncoder().encode("partner-ai-v1:" + value));
  return Array.from(new Uint8Array(data), x => x.toString(16).padStart(2, "0")).join("");
}

export async function infer(env, send, payload, signal, limit) {
  const res = await send("https://generativelanguage.googleapis.com/v1beta/models/" +
    env.GEMINI_MODEL + ":generateContent", {
    method: "POST", redirect: "error", signal,
    headers: { "Content-Type": "application/json", "x-goog-api-key": env.GEMINI_API_KEY },
    body: JSON.stringify(payload)
  });
  if (res.status === 429) fail(429, "limited");
  if (!res.ok) fail(502, "unavailable");
  return readJSON(res, limit, 502);
}
