import assert from "node:assert/strict";
import {test} from "node:test";
import {readFileSync} from "node:fs";
import {DatabaseSync} from "node:sqlite";
import {createHash,randomUUID} from "node:crypto";
import {fetchMedia,sweep,MAX_BYTES,MAX_PAIR_ITEMS} from "./media-worker.mjs";

const clock0 = 1_799_999_999_000;
const url = id => "https://stage.example.invalid/v6/contact/media/" + id;
const actors = ["a","b","c","d"];
const secrets = Object.fromEntries(actors.map(k=>[k,k.repeat(64)]));
const aPair = randomUUID(), bPair = randomUUID();
const encrypted = Uint8Array.from({length:43},(_,i)=>i+1);
const hash = bytes => createHash("sha256").update(bytes).digest("hex");
function fake() {
  const sqlite = new DatabaseSync(":memory:");
  sqlite.exec(`
    CREATE TABLE shared_sessions (token TEXT PRIMARY KEY, user TEXT NOT NULL, expires INTEGER NOT NULL);
    CREATE TABLE shared_spaces (id TEXT PRIMARY KEY, owner TEXT NOT NULL, mate TEXT, closed INTEGER DEFAULT 0);
    CREATE TABLE shared_blocks (blocker TEXT NOT NULL, blocked TEXT NOT NULL);
  `);
  sqlite.exec(readFileSync(new URL("./schema.sql", import.meta.url),"utf8"));
  sqlite.prepare("INSERT INTO shared_spaces(id,owner,mate) VALUES(?,?,?)").run(aPair,"a","b");
  sqlite.prepare("INSERT INTO shared_spaces(id,owner,mate) VALUES(?,?,?)").run(bPair,"c","d");
  for (const actor of actors) sqlite.prepare("INSERT INTO shared_sessions VALUES(?,?,?)").run(
    hash("partner-v3:session:"+secrets[actor]),actor,clock0+8*24*60*60*1000);
  const DB = {
    prepare(query) { const s=sqlite.prepare(query); return { bind(...args) {
      return { first:async()=>s.get(...args)??null, run:async()=>s.run(...args), all:async()=>({results:s.all(...args)}) };
    }}; }
  };
  const storage = new Map();
  let onPut,onGet,onDelete;
  const CONTACT_MEDIA = {
    put: async(k,bytes,{sha256}) => {
      const copy=Uint8Array.from(bytes);
      assert.equal(hash(copy),Buffer.from(sha256).toString("hex"));
      const checksums={sha256:sha256.slice(0)};
      storage.set(k,{bytes:copy, checksums});
      if (onPut) await onPut(k);
      return {size:copy.length,checksums};
    },
    get: async k => {
      const v=storage.get(k);
      if (onGet) await onGet(k);
      return v?{size:v.bytes.length,checksums:v.checksums,body:new Blob([v.bytes]).stream()}:null;
    },
    delete: async k => { if(onDelete) await onDelete(k); storage.delete(k); },
  };
  let now=clock0;
  const env={CONTACT_MEDIA_ENABLED:"1",DB,CONTACT_MEDIA};
  return {sqlite,storage,env,setTime:n=>{now=n},setPut:f=>{onPut=f},setGet:f=>{onGet=f},setDelete:f=>{onDelete=f},
    async request({actor="a",id,space=aPair,method="GET",body,more={},overrideURL,mediaEnv=env}) {
      const headers={ "Authorization":"Bearer "+secrets[actor], "X-Partner-Space":space, ...more};
      if (method==="POST" && !("Content-Type" in more)) headers["Content-Type"]="application/octet-stream";
      return fetchMedia(new Request(overrideURL??url(id),{method,body,headers,duplex:"half"}),mediaEnv,()=>now);
    }
  };
}
test("explicit feature flag and binding; does not consume old chat routes", async ()=>{
  const f=fake(),id=randomUUID();
  assert.equal((await f.request({id,mediaEnv:{...f.env,CONTACT_MEDIA_ENABLED:"0"}})).status,404);
  assert.equal((await f.request({id,mediaEnv:{...f.env,CONTACT_MEDIA:undefined}})).status,404);
  assert.equal((await f.request({id,overrideURL:"https://stage.example.invalid/v6/contact/chat/send"})).status,404);
  assert.equal((await f.request({id,overrideURL:url(id)+"?secret=bad"})).status,404);
  assert.equal((await f.request({id:"sample.pdf"})).status,404);
  assert.equal(f.storage.size,0);
});
test("valid upload retry, same-pair exact authenticated ciphertext download, immutable per ID", async ()=>{
  const f=fake(),id=randomUUID();
  const put=await f.request({id,method:"POST",body:encrypted});
  assert.equal(put.status,201);
  assert.match(put.headers.get("Cache-Control"),/no-store/);
  const ack=await put.json();
  assert.deepEqual(ack,{id,bytes:encrypted.length,sha256:hash(encrypted),expiresAt:clock0+7*24*60*60*1000});
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,200);
  const other=Uint8Array.from(encrypted); other[0]=255;
  assert.equal((await f.request({id,method:"POST",body:other})).status,409);
  assert.equal((await f.request({actor:"b",id,method:"POST",body:encrypted})).status,409);
  const get=await f.request({actor:"b",id});
  assert.equal(get.status,200);
  assert.equal(get.headers.get("Content-Type"),"application/octet-stream");
  assert.equal(get.headers.get("X-Partner-Cipher-SHA256"),ack.sha256);
  assert.equal(get.headers.get("Content-Disposition"),null);
  assert.deepEqual(new Uint8Array(await get.arrayBuffer()),encrypted);
  const key=[...f.storage.keys()][0];
  assert.ok(!key.includes(id) && !key.includes(aPair));
});
test("wrong pair in URL context or header, unknown and revoked session, block and unbind",async()=>{
  const f=fake(), id=randomUUID();
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,201);
  assert.equal((await f.request({actor:"c",id})).status,403);
  assert.equal((await f.request({actor:"c",id,method:"POST",body:encrypted})).status,403);
  assert.equal((await f.request({actor:"c",space:bPair,id})).status,404);
  assert.equal((await f.request({actor:"b",id,more:{Authorization:"Bearer "+"f".repeat(64)}})).status,401);
  f.sqlite.prepare("INSERT INTO shared_blocks VALUES(?,?)").run("b","a");
  assert.equal((await f.request({actor:"b",id})).status,403);
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,403);
  f.sqlite.exec("DELETE FROM shared_blocks; UPDATE shared_spaces SET closed=1 WHERE owner='a';");
  assert.equal((await f.request({actor:"b",id})).status,403);
  f.sqlite.exec("UPDATE shared_spaces SET closed=0; DELETE FROM shared_sessions WHERE user='b';");
  assert.equal((await f.request({actor:"b",id})).status,401);
});
test("type and length constraints; maximum accepted exactly, oversize chunked input rejected",async()=>{
  const f=fake(), id=randomUUID();
  assert.equal((await f.request({id,method:"POST",body:encrypted,more:{"Content-Type":"image/png"}})).status,415);
  assert.equal((await f.request({id,method:"POST",body:new Uint8Array(28)})).status,400);
  assert.equal((await f.request({id,method:"POST",body:encrypted,more:{"Content-Length":"8388609"}})).status,413);
  assert.equal((await f.request({id,method:"POST",body:encrypted,more:{"Content-Length":"99"}})).status,400);
  const oversize=new ReadableStream({start(c){c.enqueue(new Uint8Array(MAX_BYTES));c.enqueue(Uint8Array.of(1));c.close();}});
  assert.equal((await f.request({id,method:"POST",body:oversize})).status,413);
  assert.equal(f.storage.size,0);
  assert.equal((await f.request({id,method:"POST",body:new Uint8Array(MAX_BYTES)})).status,201);
});
test("D1 cap reserves pending bytes before storage and enforces per-user request quota",async()=>{
  const f=fake();
  const rows=f.sqlite.prepare("INSERT INTO partner_contact_media VALUES(?,?,?,?,?,?,?, ?,?)");
  for (let n=0;n<16;n++) rows.run(aPair,randomUUID(),"a",randomUUID(),"0".repeat(64),MAX_BYTES,"pending",clock0+99999,clock0+999999);
  assert.equal((await f.request({id:randomUUID(),method:"POST",body:encrypted})).status,429);
  f.sqlite.exec("DELETE FROM partner_contact_media;");
  for (let n=0;n<MAX_PAIR_ITEMS;n++) rows.run(aPair,randomUUID(),"a",randomUUID(),"0".repeat(64),29,"ready",clock0+99999,clock0+999999);
  assert.equal((await f.request({id:randomUUID(),method:"POST",body:encrypted})).status,429);
  for(let n=0;n<10;n++) assert.equal((await f.request({id:randomUUID()})).status,404);
  assert.equal((await f.request({id:randomUUID()})).status,429);
  assert.equal(f.storage.size,0);
});
test("session/pair rechecked after I/O; corrupt checksum fails closed",async()=>{
  const f=fake(), id=randomUUID();
  f.setPut(()=>f.sqlite.exec("INSERT INTO shared_blocks VALUES('b','a')"));
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,403);
  assert.equal(f.storage.size,0);
  f.setPut(undefined);
  f.sqlite.exec("DELETE FROM shared_blocks;");
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,201);
  const v=[...f.storage.values()][0],original=v.checksums;
  v.checksums={sha256:new Uint8Array(32).buffer};
  assert.equal((await f.request({id})).status,503);
  v.checksums=original;
  f.setGet(()=>f.sqlite.exec("INSERT INTO shared_blocks VALUES('b','a')"));
  assert.equal((await f.request({id})).status,404);
});
test("expired ready objects cannot be fetched and sweep retries failed deletions",async()=>{
  const f=fake(), id=randomUUID();
  const r=await f.request({id,method:"POST",body:encrypted}),{expiresAt}=await r.json();
  f.setTime(expiresAt+1);
  assert.equal((await f.request({actor:"b",id})).status,404);
  f.setDelete(()=>{throw Error("synthetic storage failure");});
  await sweep(f.env,expiresAt+1);
  assert.equal(f.storage.size,1);
  assert.equal(f.sqlite.prepare("SELECT state FROM partner_contact_media").get().state,"purging");
  f.setDelete(undefined);
  await sweep(f.env,expiresAt+1);
  assert.equal(f.storage.size,0);
  assert.equal(f.sqlite.prepare("SELECT count(*) n FROM partner_contact_media").get().n,0);
});
test("overlapping duplicate reserves once; stalled upload cannot commit after lease sweep",async()=>{
  const f=fake(), id=randomUUID();
  let entered,release;
  const started=new Promise(resolve=>{entered=resolve;});
  const wait=new Promise(resolve=>{release=resolve;});
  f.setPut(async()=>{entered();await wait;});
  const first=f.request({id,method:"POST",body:encrypted});
  await started;
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,409);
  assert.equal(f.storage.size,1);
  f.setTime(clock0+11*60*1000);
  await sweep(f.env,clock0+11*60*1000);
  release();
  assert.equal((await first).status,409);
  assert.equal(f.storage.size,0);
  assert.equal(f.sqlite.prepare("SELECT count(*) n FROM partner_contact_media").get().n,0);
  f.setPut(undefined);
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,201);
  assert.equal((await f.request({id,method:"POST",body:encrypted})).status,200);
});
test("capability probe is bounded, authenticated and feature-gated; never creates a media object", async () => {
  const f=fake();
  const yes=await f.request({id:"capabilities"});
  assert.equal(yes.status,200);
  assert.deepEqual(await yes.json(),{protocol:"partner-contact-media-v1",maxPhotos:3,maxVoiceMs:60_000,maxObjectBytes:MAX_BYTES});
  assert.equal(yes.headers.get("cache-control"),"private, no-store");
  assert.equal((await f.request({actor:"c",id:"capabilities"})).status,403);
  assert.equal((await f.request({id:"capabilities",more:{Authorization:""}})).status,401);
  assert.equal((await f.request({id:"capabilities",method:"POST",body:encrypted})).status,405);
  assert.equal((await f.request({id:"capabilities",mediaEnv:{...f.env,CONTACT_MEDIA_ENABLED:"0"}})).status,404);
  assert.equal(f.storage.size,0);
});
