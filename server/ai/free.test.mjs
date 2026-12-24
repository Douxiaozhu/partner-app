import test from "node:test";
import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import { AIQuota, createPilot } from "./free.mjs";
import { digest } from "./provider.mjs";

const origin = "https://partner-ai-free-qa.example.workers.dev";
const auth = "PartnerQA " + createHmac("sha256","a".repeat(64)).update("partner-free-qa-v1:" + origin).digest("hex");
const id = "da8cff6a639f929f968f6f8710d9285f";
const approved = "adult-pro-unbilled:JP:2026-12-01:" + id;
const body = {language:"zh-Hans",topic:"date",variant:"0",mode:"detail",tone:"warm"};
const answer = {candidates:[{finishReason:"STOP",content:{parts:[{text:"Synthetic reply"}]}}]};
function fixture() {
  const calls = [], reservations = [];
  const env = { PILOT_ENABLED:"true", GEMINI_SERVICE_TIER:"free", ORIGINAL_TEXT_ENABLED:"false",
    PILOT_REVIEW:approved, GEMINI_API_KEY:"synthetic",
    INGRESS:{limit:async()=>({success:true})},
    QUOTA:{idFromName:s=>s,get:()=>({fetch: async (_,init)=>{
      reservations.push(JSON.parse(init.body)); return new Response(null);
    }})}
  };
  const f = {env,calls,reservations, now:Date.parse("2026-12-01T00:00:00Z"), model:()=>Response.json(answer)};
  const worker = createPilot(async (url, options)=>{
    calls.push({url,options});return f.model();
  },()=>f.now);
  f.call = ({data=body,authorization=auth,method="POST",host=origin,path="chat",country="JP",type="application/json"}={})=>{
    const req = new Request(host+"/v1/ai/"+path,{method,
      headers:{Authorization:authorization,"content-type":type,"CF-IPCountry":"JP","X-Forwarded-For":"192.0.2.1"},
      body:method==="GET" ? undefined : typeof data==="string" ? data : JSON.stringify(data)});
    Object.defineProperty(req,"cf",{value:{country}});
    return worker.fetch(req,env);
  };
  return f;
}
test("QA defaults closed with no existing services, secrets or production routes", async () => {
  const toml = readFileSync(new URL("./wrangler.free.toml",import.meta.url),"utf8");
  assert.match(toml,/PILOT_ENABLED = "false"/);
  assert.doesNotMatch(toml,/PILOT_REVIEW|GEMINI_API_KEY|d1_databases|r2_buckets|routes =/);
  const f=fixture();
  const health=await f.call({path:"health",method:"GET",authorization:""});
  assert.deepEqual(await health.json(),{ok:true});
  assert.equal(health.headers.get("cache-control"),"no-store");
  for(const path of ["conversation","generate","chat/","register"]) assert.equal((await f.call({path})).status,404);
  assert.equal((await f.call({method:"GET"})).status,405);
  for (const host of ["https://attacker.invalid",origin+".invalid",origin+":4567",origin.replace("https:","http:")])
    assert.equal((await f.call({host})).status,400);
  assert.equal((await f.call({path:"chat?x=test"})).status,400);
  assert.equal(f.calls.length,0);
});
test("approved client vector matches iOS and Android, one official call, no user text or headers", async () => {
  assert.equal((await digest(auth)).slice(0,32),id);
  for (const language of ["zh-Hans","zh-Hant","en","ja","ko"]) for(const tone of ["warm","playful","practical"]){
    const f=fixture();
    const data={...body,language,tone};
    const res=await f.call({data});
    assert.deepEqual(await res.json(),{version:1,kind:"chat",source:"gemini",...data,text:"Synthetic reply"});
    assert.equal(f.calls.length,1);
    const {url,options}=f.calls[0];
    assert.equal(url,"https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent");
    assert.deepEqual(options.headers,{"Content-Type":"application/json","x-goog-api-key":"synthetic"});
    assert.equal(options.redirect,"error");
    const prompt=JSON.parse(options.body);
    assert.equal(prompt.contents.length,1);
    assert.match(prompt.contents[0].parts[0].text,/colour walk/);
    assert.match(prompt.contents[0].parts[0].text,{warm:/sincere/,playful:/gentle humour/,practical:/simple/}[tone]);
    assert.equal(prompt.generationConfig.maxOutputTokens,768);
    for(const marker of [auth,id,approved,"192.0.2.1",origin])assert.ok(!options.body.includes(marker));
    assert.deepEqual(f.reservations,[{subject:id,charge:0,ceiling:0,pilot:true}]);
  }
});
test("no account bearer, self-enrolment, stale approvals, disallowed territory or billing fallback", async ()=>{
  const f=fixture();
  for(const authorization of ["","Bearer "+"a".repeat(64),"PartnerQA "+id,"PartnerQA "+"d".repeat(64)]) {
    assert.ok([401,403].includes((await f.call({authorization})).status));
  }
  for(const grant of ["",approved.replace("JP","US"),approved.replace("adult-pro-unbilled","paid"),approved.repeat(3),
    approved.replace("12-01","02-30"),approved.replace("12-01","12-02")]){
    f.env.PILOT_REVIEW=grant;
    assert.equal((await f.call()).status,403);
  }
  for(const country of ["CA","TW","SG","KR","CN","HK","RU","GB","CH","FR","DE","IS","NO","XX","T1",null]){
    f.env.PILOT_REVIEW=approved.replace("JP",country);
    assert.equal((await f.call({country})).status,403);
  }
  f.env.PILOT_REVIEW=approved;
  for(const [k,v] of [["PILOT_ENABLED","false"],["GEMINI_SERVICE_TIER","paid"],["ORIGINAL_TEXT_ENABLED","true"],["GEMINI_API_KEY",""]]){
    const old=f.env[k]; f.env[k]=v;
    assert.equal((await f.call({data:"{"})).status,403);
    f.env[k]=old;
  }
  f.now+=7*86400000;
  assert.equal((await f.call()).status,403);
  assert.equal(f.reservations.length+f.calls.length,0);
  f.now--;
  assert.equal((await f.call()).status,200);
});
test("Japan and US require independent matching country reviews and ignore client country headers", async () => {
  const f=fixture();
  const usa=approved.replace(":JP:",":US:");
  assert.equal((await f.call({country:"US"})).status,403);
  f.env.PILOT_REVIEW=usa;
  assert.equal((await f.call({country:"JP"})).status,403);
  assert.equal((await f.call({country:"US",data:{...body,country:"US"}})).status,400);
  assert.equal((await f.call({country:"US"})).status,200);
  assert.equal(f.calls.length,1);
  assert.ok(!f.calls[0].options.body.includes("adult-pro-unbilled"));
  f.env.PILOT_REVIEW=approved+","+usa;
  assert.equal((await f.call({country:"US"})).status,200);
  assert.equal((await f.call({country:"JP"})).status,200);
  assert.equal((await f.call({country:"CN"})).status,403);
  assert.equal((await f.call({country:"GB"})).status,403);
  assert.equal((await f.call({country:"us"})).status,403);
  assert.equal(f.calls.length,3);
});
test("never forward journal text, history, cycle, custom values, extra properties or wrong content type",async()=>{
  const f=fixture();
  for (const name of ["cycle","password","message","journal","history","location","prompt","gift","account","tone","topic","language","variant","mode","__proto__"]){
    const res=await f.call({data:{...body,[name]:"SYNTHETIC_PRIVATE"}});
    assert.equal(res.status,400);
    assert.ok(!(await res.text()).includes("SYNTHETIC_PRIVATE"));
  }
  for(const data of ["null","[]","{"," ".repeat(513),{...body,tone:["warm"]},{...body,tone:null}]){
    assert.equal((await f.call({data})).status,400);
  }
  assert.equal((await f.call({type:"text/plain"})).status,400);
  assert.equal(f.reservations.length+f.calls.length,0);
});
test("ingress, unavailable quota, upstream throttling, unsafe output and errors fail closed without retries",async()=>{
  const f=fixture();
  f.env.INGRESS.limit=async()=>({success:false});
  assert.equal((await f.call()).status,429);
  f.env.INGRESS.limit=async()=>({success:true});
  for(const status of [429,503]){
    f.env.QUOTA.get=()=>({fetch:async()=>new Response(null,{status})});
    assert.equal((await f.call()).status,status);
  }
  assert.equal(f.calls.length,0);
  for(const [model,code] of [
    [()=>new Response("SYNTHETIC_PRIVATE",{status:429}),429],
    [()=>new Response("SYNTHETIC_PRIVATE",{status:400}),502],
    [()=>Response.json({promptFeedback:{blockReason:"SAFETY"}}),502],
    [()=>{throw Error("SYNTHETIC_PRIVATE");},503]
  ]){
    const t=fixture();t.model=model;
    const res=await t.call();
    assert.equal(res.status,code);assert.ok(!(await res.text()).includes("SYNTHETIC_PRIVATE"));
    assert.equal(t.calls.length,1);assert.equal(t.reservations.length,1);
  }
});
test("free QA SQLite quotas bound both devices to two per minute and ten per UTC day",()=>{
  const db = new DatabaseSync(":memory:");
  const q = new AIQuota({storage:{
    sql:{exec(query,...args){const rows=db.prepare(query).all(...args); return {toArray:()=>rows};}},
    transactionSync:call=>call()
  }});
  const reserve=(key,minute)=>q.reserve(key,0,0,minute*60000,true);
  for(let minute=0;minute<5;minute++){
    assert.equal(reserve("one",minute),200);
    assert.equal(reserve("two",minute),200);
    assert.equal(reserve("one",minute),429);
  }
  assert.equal(reserve("two",6),429);
  assert.equal(reserve("one",1440),200);
  db.close();
});
