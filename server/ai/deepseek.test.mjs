import {test} from "node:test";
import assert from "node:assert/strict";
import {createDeepSeek} from "./deepseek.mjs";
import {digest} from "./provider.mjs";

const host="https://partner-ai-deepseek-qa.example.workers.dev/v1/ai/";
const token="a".repeat(64);
const auth="PartnerBuild "+token;
const question={language:"en",context:["What is snow?"],tone:"warm",question:"How do crystals form?"};
const cycle={language:"zh-Hans",history:"short",trend:"similar",variation:"narrow"};
const ok = (content, reason="stop") => Response.json({choices:[{finish_reason:reason,message:{role:"assistant",content}}]});
async function fixture() {
  const calls=[],reservations=[];
  const env={CHAT_BUILD_SHA256:await digest("chat-build-v1:"+token),AI_PROVIDER:"mock",LIVE_ENABLED:"false",
    INGRESS:{limit:async()=>({success:true})},QUOTA:{idFromName:v=>v,get:()=>({fetch:async (_,opts)=>{
      reservations.push(JSON.parse(opts.body));return new Response(null);
    }})}};
  const f={env,calls,reservations,respond:()=>ok("Ice forms."),
    enable(){Object.assign(env,{AI_PROVIDER:"deepseek",LIVE_ENABLED:"true",DEEPSEEK_API_KEY:"fixture",
      MAX_CALL_MICRO_CNY:"10",DAILY_MICRO_CNY:"50",CYCLE_ENABLED:"true"});}};
  const worker=createDeepSeek(async (url,opts)=>{calls.push({url,...opts});return f.respond();});
  f.run=(body=question,path="ask",authorization=auth)=>worker.fetch(new Request(host+path,{
    method:"POST",headers:{"Content-Type":"application/json",Authorization:authorization},body:JSON.stringify(body)
  }),env);
  f.probe=()=>worker.fetch(new Request(host+"health"),env);
  return f;
}

test("anonymous probe is inert, default mock is labelled and gated",async()=>{
  const f=await fixture();
  assert.deepEqual(await (await f.probe()).json(),{ok:true});
  assert.equal((await f.run(question,"ask","")).status,401);
  assert.equal((await f.run(question,"ask","PartnerBuild "+"b".repeat(64))).status,403);
  assert.equal((await f.run(cycle,"cycle")).status,403);
  assert.equal((await (await f.run()).json()).source,"mock");
  assert.equal(f.calls.length,0);
  assert.equal(f.reservations.length,1);
});
test("real transport has independent configuration, ingress and budget gates",async()=>{
  const f=await fixture();f.enable();
  for(const key of ["LIVE_ENABLED","DEEPSEEK_API_KEY","DAILY_MICRO_CNY","MAX_CALL_MICRO_CNY","AI_PROVIDER"]){
    f.env[key]="";assert.equal((await f.run()).status,403);f.enable();
  }
  f.env.QUOTA.get=()=>({fetch:async()=>new Response(null,{status:403})});
  assert.equal((await f.run()).status,403);
  f.env.INGRESS.limit=async()=>({success:false});
  assert.equal((await f.run()).status,429);assert.equal(f.calls.length,0);
});
test("general chat uses fixed upstream, no ambient request information",async()=>{
  const f=await fixture();f.enable();
  const result=await(await f.run()).json();
  assert.equal(result.source,"deepseek");assert.equal(result.text,"Ice forms.");
  const call=f.calls[0],payload=JSON.parse(call.body);
  assert.equal(call.url,"https://api.deepseek.com/chat/completions");assert.equal(call.redirect,"error");
  assert.equal(call.headers.Authorization,"Bearer fixture");
  assert.equal(payload.model,"deepseek-flash");assert.ok(!call.body.includes(token));
  assert.ok(payload.messages[1].content.endsWith(question.question));
  assert.equal(f.reservations[0].charge,10);
  for(const extra of [{image:"http://example.org"},{notes:"private"},{context:["x","y","z"]}])
    assert.equal((await f.run({...question,...extra})).status,400);
  assert.equal(f.calls.length,1);
});
test("cycle route rejects extra data at the boundary and only accepts reviewed focus codes",async()=>{
  const f=await fixture();f.enable();
  for(const extra of [{date:"2026-01-01"},{symptoms:1},{trend:"free text"},{language:"en-US"},{history:["short"]},{question}])
    assert.equal((await f.run({...cycle,...extra},"cycle")).status,400);
  assert.equal(f.calls.length,0);
  f.respond=()=>ok('{"focus":"trend"}');
  assert.deepEqual(await(await f.run(cycle,"cycle")).json(),{kind:"cycle",version:1,language:"zh-Hans",source:"deepseek",focus:"trend"});
  const payload=JSON.parse(f.calls[0].body);
  assert.deepEqual(JSON.parse(payload.messages[1].content),{history:"short",trend:"similar",variation:"narrow"});
  assert.equal(payload.response_format.type,"json_object");
  for(const data of ["","advice",'{"focus":"diagnosis"}','{"focus":"trend","extra":1}']){
    f.respond=()=>ok(data);assert.equal((await f.run(cycle,"cycle")).status,502);
  }
});
test("no retries, raw upstream content, partial answers or tool use",async()=>{
  const f=await fixture();f.enable();
  for(const [result,status] of [[ok("secret","length"),502],[ok(""),502],[ok("https://example.org"),502],
      [new Response("secret",{status:401}),502],[new Response("secret",{status:429}),429]]){
    f.respond=()=>result;const r=await f.run();assert.equal(r.status,status);assert.ok(!(await r.text()).includes("secret"));
  }
  assert.equal(f.calls.length,5);
});

test("vision strips JPEG metadata, preserves the last question and sends no remote URL",async()=>{
  const f=await fixture();f.enable();
  const jpeg=Buffer.from("/9j/4AAQSkZJRgABAgAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCADAAMADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDlaKKK/UT5YKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigD/9k=","base64");
  const meta=Buffer.concat([jpeg.subarray(0,2),Buffer.from([255,225,0,10]),Buffer.from("ExifTEST"),jpeg.subarray(2)]);
  const result=await f.run({...question,image:meta.toString("base64")});
  assert.equal(result.status,200);
  const content=JSON.parse(f.calls[0].body).messages[1].content;
  assert.equal(content.length,3);
  assert.equal(content[1].type,"image_url");
  const prefix="data:image/jpeg;base64,";
  const url=content[1].image_url.url;
  assert.ok(url.startsWith(prefix));
  const bytes=Buffer.from(url.slice(prefix.length),"base64");
  assert.ok(!bytes.includes("ExifTEST")&&!bytes.includes("JFIF"));
  assert.deepEqual(content[2],{type:"text",text:question.question});
  assert.ok(!("image" in await result.json()));
});

test("both endpoints share one live reservation and stop on a denied reservation",async()=>{
  const f=await fixture();f.enable();
  const ids=[];
  f.env.QUOTA.idFromName=name=>{ids.push(name);return name;};
  assert.equal((await f.run()).status,200);
  f.env.QUOTA.get=()=>({fetch:async()=>new Response(null,{status:429})});
  assert.equal((await f.run(cycle,"cycle")).status,429);
  assert.equal(f.calls.length,1);assert.deepEqual(ids,["deepseek-live","deepseek-live"]);
});

test("authenticated provider failure categories suppress immediate quota retries without disclosing the upstream response",async()=>{
  for (const [upstream,status,error] of [
    [401,502,"provider_access"],[403,502,"provider_access"],[402,429,"provider_quota"],
    [400,502,"provider_request"],[422,502,"provider_request"],[429,429,"limited"],[503,502,"unavailable"]
  ]) {
    for (const [path,body] of [["ask",question],["cycle",cycle]]) {
      const f=await fixture();f.enable();
      f.respond=()=>new Response("synthetic provider detail",{status:upstream,headers:{"x-internal-test":"no"}});
      const r=await f.run(body,path);
      assert.equal(r.status,status);
      assert.equal(r.headers.get("x-internal-test"),null);
      assert.equal(r.headers.get("cache-control"),"no-store");
      assert.deepEqual(await r.json(),{error});
      assert.equal(f.calls.length,1);
      assert.equal(f.reservations.length,1);
      assert.deepEqual(await (await f.probe()).json(),{ok:true});
      assert.equal(f.calls.length,1);
    }
  }
});
