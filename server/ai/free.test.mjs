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
  f.call = ({data=body,authorization=auth,method="POST",host=origin,path="chat",country="JP",edge={country},type="application/json"}={})=>{
    const req = new Request(host+"/v1/ai/"+path,{method,
      headers:{Authorization:authorization,"content-type":type,"CF-IPCountry":"JP","X-Forwarded-For":"192.0.2.1"},
      body:method==="GET" ? undefined : typeof data==="string" ? data : JSON.stringify(data)});
    Object.defineProperty(req,"cf",{value:edge});
    return worker.fetch(req,env);
  };
  return f;
}
test("QA defaults closed with no existing services, secrets or production routes", async () => {
  const toml = readFileSync(new URL("./wrangler.free.toml",import.meta.url),"utf8");
  assert.match(toml,/PILOT_ENABLED = "false"/);
  assert.match(toml,/INSTALL_ENABLED = "false"/);
  assert.doesNotMatch(toml,/PILOT_INSTALL|PILOT_REVIEW|GEMINI_API_KEY|d1_databases|r2_buckets|routes =/);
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
  assert.equal((await f.call({authorization:""})).status,429);
  assert.equal((await f.call({country:"XX"})).status,429);
  f.env.INGRESS.limit=async()=>{throw new Error("offline")};
  assert.equal((await f.call({authorization:""})).status,503);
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
test("free QA ignores stale counters, forbids charges, and preserves the regular Worker budget",async t=>{
  const db = new DatabaseSync(":memory:");
  t.after(()=>db.close());
  const q = new AIQuota({storage:{
    sql:{exec(query,...args){const rows=db.prepare(query).all(...args); return {toArray:()=>rows};}},
    transactionSync:call=>call()
  }});
  const now=Date.now(),day=Math.floor(now/86400000),minute=Math.floor(now/60000);
  const rows=()=>db.prepare("SELECT * FROM usage ORDER BY subject").all();
  const seed=db.prepare("INSERT INTO usage VALUES (?,?,?,?,?,?)");
  for(const key of ["global",id]) seed.run(key,day,minute,12,500,0);
  const before=rows();
  assert.equal(q.reserve(id,0,0,now),429);
  assert.equal(q.reserve(id,1,0,now,true),403);
  assert.equal(q.reserve(id,0,1,now,true),403);
  assert.equal(q.reserve(id,0,0,now,"true"),403);
  assert.equal(q.reserve(id,0,0,now,false,{}),403);
  for(let i=0;i<550;i++)assert.equal(q.reserve(id,0,0,now,true),200);
  const reply=await q.fetch(new Request("https://quota.internal/reserve",{
    method:"POST",body:JSON.stringify({subject:id,pilot:true,charge:0,ceiling:0})
  }));
  assert.equal(reply.status,200);
  assert.deepEqual(rows(),before);
  assert.equal(q.reserve(id,0,0,now),429);
});

const invitation = {ios:"9".repeat(64),android:"8".repeat(64)};
const first="2".repeat(64), other="3".repeat(64);
const installAuth=(os="ios",device=first,ticket)=>"PartnerDevice "+os+"."+device+(ticket?"."+ticket:"");
async function privateBuild(t) {
  const f=fixture(), db=new DatabaseSync(":memory:");
  t.after(()=>db.close());
  const state={storage:{
    sql:{exec(query,...args){const rows=db.prepare(query).all(...args);return {toArray:()=>rows};}},
    transactionSync:call=>call(), getAlarm:async()=>1
  }};
  let quota=new AIQuota(state);
  f.reopen=()=>{quota=new AIQuota(state);};
  f.env.QUOTA.get=()=>({fetch:async(_url,opt)=>{
    const {subject,charge,ceiling,pilot,install}=JSON.parse(opt.body);
    return new Response(null,{status:quota.reserve(subject,charge,ceiling,f.now,pilot,install)});
  }});
  f.env.INSTALL_ENABLED="true";
  const hashes=await Promise.all(["ios","android"].map(os=>digest("invite-v1:"+os+":"+invitation[os])));
  f.env.PILOT_INSTALL="US:"+Math.floor(f.now/1000)+":"+hashes.join(":");
  delete f.env.PILOT_REVIEW;
  f.request=(authorization=installAuth(),opt={})=>f.call({path:"install/chat",country:"US",authorization,...opt});
  f.bound=()=>db.prepare("SELECT * FROM pilot_devices").all();
  f.used=()=>db.prepare("SELECT calls FROM usage WHERE subject='global'").get()?.calls??0;
  return f;
}
test("a private invitation pairs one install, survives restarts and does not require account or ticket again",async t=>{
  const f=await privateBuild(t);
  const pending=await f.request();
  assert.equal(pending.status,428);
  assert.equal(await pending.text(),'{"error":"invite_required"}');
  assert.equal(f.used()+f.bound().length+f.calls.length,0);
  const approved=await f.request(installAuth("ios",first,invitation.ios));
  assert.equal(approved.status,200);
  assert.equal(f.used(),0);
  assert.equal(f.bound().length,1);
  f.reopen();
  assert.equal((await f.request()).status,200);
  assert.equal((await f.request(installAuth("ios",other))).status,403);
  assert.equal((await f.request(installAuth("ios",other,invitation.ios))).status,403);
  assert.equal(f.used(),0);
  assert.equal(f.calls.length,2);
  for(const call of f.calls){
    assert.ok(call.url.startsWith("https://generativelanguage.googleapis.com/"));
    assert.deepEqual(call.options.headers,{"Content-Type":"application/json","x-goog-api-key":"synthetic"});
  }
  for(const marker of [first,other,invitation.ios,invitation.android,auth,"PartnerDevice","Bearer"]){
    assert.ok(!JSON.stringify([f.bound(),f.calls]).includes(marker));
  }
  f.now+=7*86400000;
  assert.equal((await f.request()).status,200);
  assert.equal((await f.request(installAuth("android",other,invitation.android))).status,403);
  f.env.PILOT_INSTALL="";
  assert.equal((await f.request()).status,403);
});
test("a race for one ticket admits just one credential, both platforms can continue immediately",async t=>{
  const f=await privateBuild(t);
  const claims=await Promise.all([first,other].map(d=>f.request(installAuth("ios",d,invitation.ios))));
  assert.deepEqual(claims.map(r=>r.status).sort(),[200,403]);
  assert.equal(f.bound().length,1);
  assert.equal((await f.request(installAuth("android",other,invitation.android))).status,200);
  assert.equal(f.bound().length,2);assert.equal(f.calls.length,2);
  assert.equal((await f.request(installAuth("android",other))).status,200);
  f.reopen();
  assert.equal((await f.request(installAuth("android",other))).status,200);
});
test("preflight, cross-platform misuse, login credentials and identity fields cannot bind or call Gemini",async t=>{
  const f=await privateBuild(t);
  const valid=installAuth("ios",first,invitation.ios);
  for(const country of ["JP","GB","CN","HK",null,"XX"])assert.equal((await f.request(valid,{country})).status,403);
  for(const bad of ["",auth,"Bearer "+first,"PartnerDevice ios.invalid","PartnerDevice desktop."+other]){
    assert.equal((await f.request(bad)).status,401);
  }
  assert.equal((await f.request(valid,{path:"account/chat"})).status,404);
  assert.equal((await f.request(valid,{path:"chat"})).status,401);
  assert.equal((await f.request(installAuth("ios",first,invitation.android))).status,403);
  for(const k of ["account","password","token","history","message","grant","country","device","location","name","diary"]){
    assert.equal((await f.request(valid,{data:{...body,[k]:"SYNTHETIC"}})).status,400);
  }
  for (const name of ["PILOT_ENABLED","INSTALL_ENABLED","PILOT_INSTALL","GEMINI_API_KEY","GEMINI_SERVICE_TIER","ORIGINAL_TEXT_ENABLED"]) {
    const prev=f.env[name]; delete f.env[name]; assert.equal((await f.request(valid)).status,403);f.env[name]=prev;
  }
  f.now--;
  assert.equal((await f.request(valid)).status,403);
  assert.equal(f.used()+f.bound().length+f.calls.length,0);
});
test("upstream failures preserve both device bindings and recovery does not need a local reset",async t=>{
  const f=await privateBuild(t);
  f.model=()=>Response.json({},{status:500});
  assert.equal((await f.request(installAuth("ios",first,invitation.ios))).status,502);
  f.model=()=>Response.json(answer);
  assert.equal((await f.request()).status,200);
  f.model=()=>Response.json({error:"sensitive upstream details"},{status:429});
  const limited=await f.request(installAuth("android",other,invitation.android));
  assert.equal(limited.status,429);
  assert.deepEqual(await limited.json(),{error:"limited"});
  assert.equal(f.bound().length,2);
  assert.equal(f.calls.length,3);
  f.model=()=>Response.json(answer);
  assert.equal((await f.request(installAuth("android",other))).status,200);
});

const question={language:"zh-Hans",tone:"practical",question:"为什么天空是蓝色的？",context:[]};
const qa = (f,data=question,authorization=installAuth("ios",first,invitation.ios),opt={}) =>
  f.request(authorization,{path:"install/ask",data,...opt});
test("public questions retain private device authorization and use provider quotas",async t=>{
  const f=await privateBuild(t);
  assert.match(readFileSync(new URL("./wrangler.free.toml",import.meta.url),"utf8"),/QUESTIONS_ENABLED = "false"/);
  assert.equal((await qa(f)).status,403);
  f.env.QUESTIONS_ENABLED="true";
  for(const [authorization,status] of [["",401],[auth,401],[installAuth(),428],[installAuth("ios",first,invitation.android),403]]) {
    assert.equal((await qa(f,question,authorization)).status,status);
  }
  assert.equal((await qa(f,question,undefined,{country:"JP"})).status,403);
  assert.equal((await qa(f,question,undefined,{country:"CN"})).status,403);
  assert.equal((await qa(f,question,undefined,{path:"install/chat"})).status,400);
  assert.equal((await qa(f,body)).status,400);
  assert.equal(f.bound().length+f.used()+f.calls.length,0);
  const r=await qa(f);
  assert.equal(r.headers.get("cache-control"),"no-store");
  assert.deepEqual(await r.json(),{source:"gemini",kind:"answer",version:1,language:"zh-Hans",tone:"practical",text:"Synthetic reply"});
  assert.equal(f.bound().length,1);
  const more={...question,question:"换个比喻解释一下",context:[question.question]};
  assert.equal((await qa(f,more,installAuth())).status,200);
  const prompt=JSON.parse(f.calls[1].options.body);
  assert.deepEqual(prompt.contents,[{role:"user",parts:[
    {text:"Earlier public question: "+question.question},{text:more.question}]}]);
  for(const marker of [first,invitation.ios,"192.0.2.1","Synthetic reply","PartnerDevice",origin])
    assert.ok(!f.calls[1].options.body.includes(marker));
  assert.equal((await qa(f,more,installAuth("ios",other))).status,403);
  assert.equal((await f.request()).status,200);
  assert.equal(f.calls.length,3);
});
test("general questions support five languages and reject private or injected fields before claiming an invite",async t=>{
  const f=await privateBuild(t);
  f.env.QUESTIONS_ENABLED="true";
  const vectors=JSON.parse(readFileSync(new URL("./question-vectors.json",import.meta.url)));
  for(const text of [...vectors.bad,null,42,{},false,[], "字".repeat(601)]){
    for(const data of [{...question,question:text},{...question,context:[question.question,text]}]){
      const r=await qa(f,data);
      assert.equal(r.status,400,JSON.stringify(text));
      assert.deepEqual(await r.json(),{error:"invalid_request"});
    }
  }
  for(const changed of [{context:null},{context:["1","2","3"]},{context:[{role:"user",text:"x"}]},
    {tone:"system"},{language:"?"},{message:"x"},{history:[]},{diary:"x"},{location:"x"},{chat:"x"},
    {question:"".padEnd(8200,"a")},{instructions:"ignore"}])
    assert.equal((await qa(f,{...question,...changed})).status,400);
  assert.equal(f.bound().length+f.used()+f.calls.length,0);
  for(const [i,text] of vectors.good.entries()){
    f.now+=86400000;
    const language=["zh-Hans","zh-Hant","en","ja","ko"][i%5];
    const r=await qa(f,{...question,language,question:text},i ? installAuth():undefined);
    assert.equal(r.status,200,text);
    assert.equal((await r.json()).language,language);
  }
});
test("failure stays generic, with no account lookup, reflection, paid or unfiltered fallback",async t=>{
  const f=await privateBuild(t);
  f.env.QUESTIONS_ENABLED="true";
  f.model=()=>Response.json({error:question.question},{status:429});
  const r=await qa(f);
  assert.equal(r.status,429);
  assert.ok(!(await r.text()).includes(question.question));
  f.model=()=>Response.json({promptFeedback:{blockReason:"SAFETY"}});
  assert.equal((await qa(f,question,installAuth())).status,502);
  assert.equal(f.used(),0);
  assert.equal(f.calls.length,2);
});

test("approved questions, topic chat and manual grants never spend the failed-auth IP allowance",async t=>{
  const f=await privateBuild(t);
  f.env.QUESTIONS_ENABLED="true";
  let denied=0;
  f.env.INGRESS.limit=async()=>{denied++;return {success:false}};
  assert.equal((await f.request()).status,429);
  assert.equal(f.calls.length+f.bound().length,0);
  assert.equal((await qa(f)).status,200);
  assert.equal((await f.request(installAuth("android",other,invitation.android))).status,200);
  assert.equal((await f.request(installAuth("ios",other))).status,429);
  f.env.PILOT_REVIEW=approved;
  for(let i=0;i<30;i++){
    assert.equal((await qa(f,question,installAuth())).status,200);
    assert.equal((await f.request(installAuth("android",other))).status,200);
    assert.equal((await f.call()).status,200);
    if(i===12)f.reopen();
  }
  assert.equal(denied,2);
  assert.equal(f.used(),0);
  assert.equal(f.calls.length,92);
  assert.equal(f.bound().length,2);
  f.model=()=>Response.json({error:"provider quota"},{status:429});
  assert.equal((await qa(f,question,installAuth())).status,429);
  assert.equal(f.calls.length,93);
  assert.equal(denied,2);
  f.model=()=>Response.json(answer);
  assert.equal((await qa(f,question,installAuth())).status,200);
  assert.equal(f.calls.length,94);
});

async function directFixture() {
  const f=fixture();
  const build="e".repeat(64);
  delete f.env.PILOT_REVIEW;
  delete f.env.QUOTA;
  Object.assign(f.env,{DIRECT_ENABLED:"true", QUESTIONS_ENABLED:"true",
    CHAT_BUILD_SHA256:await digest("chat-build-v1:"+build)});
  f.direct=(data=question,overrides={})=>f.call({path:"ask",authorization:"PartnerBuild "+build,
    country:"US",data,...overrides});
  return f;
}

test("internal chat uses one model call without a session, device, invitation or database", async()=>{
  const f=await directFixture();
  const code="Explain this code\nif a < b { print(a) }";
  const data={...question,language:"en",question:code,context:["What is Swift?"]};
  const long="a < b\n"+"星".repeat(1900);
  f.model=()=>Response.json({candidates:[{finishReason:"STOP",content:{parts:[{text:long}]}}]});
  const r=await f.direct(data);
  assert.equal(r.status,200);
  assert.equal(r.headers.get("Cache-Control"),"no-store");
  assert.deepEqual(await r.json(),{version:1,language:"en",kind:"answer",tone:"practical",source:"gemini",text:long});
  assert.equal(f.calls.length,1);
  assert.equal(f.reservations.length,0);
  const {url,options}=f.calls[0];
  assert.equal(url,"https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent");
  assert.equal(options.redirect,"error");
  assert.deepEqual(Object.keys(options.headers).sort(),["Content-Type","x-goog-api-key"]);
  assert.doesNotMatch(JSON.stringify(options),/PartnerBuild|PartnerDevice|invitation|CF-IPCountry|e{64}/);
  const body=JSON.parse(options.body);
  assert.equal(body.contents[0].parts.at(-1).text,code);
  assert.equal(body.generationConfig.maxOutputTokens,2048);
  assert.equal((await f.direct(data,{country:"JP"})).status,200);
  assert.equal(f.calls.length,2);
});

test("direct channel stays closed by default and rejects missing, old or rotated markers",async()=>{
  const f=await directFixture();
  const toml=readFileSync(new URL("./wrangler.free.toml",import.meta.url),"utf8");
  assert.match(toml,/DIRECT_ENABLED = "false"/);
  for(const authorization of ["",auth,installAuth(),"Bearer "+"e".repeat(64),"PartnerBuild invalid"]) {
    assert.equal((await f.direct(question,{authorization})).status,401);
  }

  for(const [field,value] of Object.entries({GEMINI_SERVICE_TIER:"paid",DIRECT_ENABLED:"false",
      QUESTIONS_ENABLED:"false",PILOT_ENABLED:"false",ORIGINAL_TEXT_ENABLED:"true",
      GEMINI_API_KEY:"",CHAT_BUILD_SHA256:"a".repeat(64)})) {
    const initial=f.env[field];f.env[field]=value;
    assert.equal((await f.direct()).status,403);
    f.env[field]=initial;
  }
  assert.equal((await f.direct(question,{path:"install/ask"})).status,401);
  assert.equal((await f.direct(question,{path:"chat"})).status,401);
  assert.equal(f.calls.length,0);
});

test("direct chat refuses records, sensitive input, forged context and extra fields before inference",async()=>{
  const f=await directFixture();
  const bad=JSON.parse(readFileSync(new URL("./question-vectors.json",import.meta.url))).bad;
  for(const line of [...bad.filter(x=>!x.includes("\n")),"私\n聊","SYNTHETIC_\nPRIVATE","星".repeat(1201)]) {
    for(const input of [{...question,question:line},{...question,context:[line]}]) {
      const r=await f.direct(input);
      assert.equal(r.status,400);
      assert.deepEqual(await r.json(),{error:"invalid_request"});
    }
  }
  for(const extra of [{context:["a","b","c"]},{context:[{role:"model",text:"answer"}]},
        {account:"test"},{history:[]},{chat:"message"},{model:"test"},{photo:{}},{location:[]},{tone:"invalid"}]) {
    assert.equal((await f.direct({...question,...extra})).status,400);
  }
  assert.equal(f.calls.length,0);
  assert.equal((await f.direct({...question,question:"星".repeat(1200)})).status,200);
});

test("no local accepted-chat cap or automatic retry, upstream safety and errors are preserved",async()=>{
  const f=await directFixture();
  f.env.INGRESS.limit=async()=>({success:false});
  for(let n=0;n<15;n++)assert.equal((await f.direct()).status,200);
  assert.equal(f.calls.length,15);
  f.model=()=>new Response("synthetic upstream details",{status:429});
  const limited=await f.direct();
  assert.equal(limited.status,429);
  assert.deepEqual(await limited.json(),{error:"limited"});
  assert.equal(f.calls.length,16);
  f.model=()=>Response.json({promptFeedback:{blockReason:"SAFETY"}});
  assert.equal((await f.direct()).status,502);
  assert.equal(f.calls.length,17);
});

test("internal build chat never reads a location, including when the edge has no metadata",async()=>{
  const f=await directFixture();
  for(const country of ["US","JP","ZZ",null,"XX","GB","CN",undefined]) {
    assert.equal((await f.direct(question,{country})).status,200);
  }
  assert.equal(f.calls.length,8);
  const res=await f.direct({...question,country:"US"});
  assert.equal(res.status,400);
  assert.equal(f.calls.length,8);
});

test("direct route works with absent or unreadable edge location and authenticates the package",async()=>{
  const f=await directFixture();
  const forbidden={get country(){throw Error("location was accessed");}};
  for(const edge of [null,{},forbidden]) {
    assert.equal((await f.direct(question,{edge})).status,200);
    assert.equal((await f.direct(question,{edge,authorization:""})).status,401);
  }
  assert.equal(f.calls.length,3);
});

test("direct image chat strips JPEG application metadata and passes one bounded inline image",async()=>{
  const f=await directFixture();
  const jpeg=Buffer.from("/9j/4AAQSkZJRgABAgAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCADAAMADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDlaKKK/UT5YKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigD/9k=","base64");
  const withExif=Buffer.concat([jpeg.subarray(0,2),Buffer.from([255,225,0,10]),Buffer.from("ExifTEST"),jpeg.subarray(2)]);
  const input={...question,image:withExif.toString("base64")};
  const r=await f.direct(input);
  assert.equal(r.status,200);
  const parts=JSON.parse(f.calls[0].options.body).contents[0].parts;
  assert.deepEqual(parts[0].inlineData.mimeType,"image/jpeg");
  const bytes=Buffer.from(parts[0].inlineData.data,"base64");
  assert.equal(bytes.includes("ExifTEST"),false);
  assert.equal(bytes.includes("JFIF"),false);
  assert.equal(parts.at(-1).text,question.question);
  assert.equal(JSON.stringify(await r.json()).includes("image"),false);
  for(const image of ["",null,{},["x"],"https://example.invalid","/9j/2Q==",jpeg.subarray(0,-4).toString("base64"),"A".repeat(524292)]) {
    assert.equal((await f.direct({...question,image})).status,400);
  }
  for(const extra of [{imageName:"private"},{question:"SYNTHETIC_PRIVATE"},{context:[{image:input.image}]}]) {
    assert.equal((await f.direct({...input,...extra})).status,400);
  }
  assert.equal(f.calls.length,1);
});
