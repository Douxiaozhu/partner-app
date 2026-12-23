// Exercise the public contact and media handlers directly against an in-memory fixture.
// This driver has no network transport and never uses account or media files from a device.
import assert from "node:assert/strict";
import {spawn,execFileSync} from "node:child_process";
import {createHash,randomBytes,randomUUID} from "node:crypto";
import {once} from "node:events";
import {createInterface} from "node:readline";
import {readFileSync,writeFileSync} from "node:fs";
import {DatabaseSync} from "node:sqlite";
import contact from "../../../server/contact/contact-worker.deployed.js";
import attachments from "../../../server/contact-media-staging/media-worker.mjs";

process.chdir(process.argv[2]);
globalThis.fetch=()=>{throw new Error("External requests are forbidden in this fixture");};
const java=["-Djava.awt.headless=true","-cp",".:"+process.env.ORG_JSON_JAR,"app.betweenus.diary.AndroidPeer"];
execFileSync("java",[...java,"generate"]);
// The app uses mono AAC. Some sandboxed macOS installations expose only PCM to afconvert.
let encoding="AAC";
function tone(name,hz){
  const rate=16000;
  const wav=Buffer.alloc(44+rate*2);
  wav.write("RIFF");wav.writeUInt32LE(wav.length-8,4);wav.write("WAVEfmt ",8);wav.writeUInt32LE(16,16);
  wav.writeUInt16LE(1,20);wav.writeUInt16LE(1,22);wav.writeUInt32LE(rate,24);wav.writeUInt32LE(rate*2,28);
  wav.writeUInt16LE(2,32);wav.writeUInt16LE(16,34);wav.write("data",36);wav.writeUInt32LE(rate*2,40);
  for(let i=0;i<rate;i++) wav.writeInt16LE(Math.round(Math.sin(i*2*Math.PI*hz/rate)*8000),44+2*i);
  writeFileSync(name+".wav",wav);
  if(encoding==="AAC"){
    try {
      execFileSync("/usr/bin/afconvert",["-f","m4af","-d","aac","-b","32000",name+".wav",name+".m4a"],{stdio:"pipe"});
    } catch(error) {
      if(process.env.ALLOW_PCM_FIXTURE!=="1" || name!=="ios")throw error;
      encoding="PCM";
      console.warn("AAC encoder unavailable. ALLOW_PCM_FIXTURE=1 enables PCM/M4A for byte comparisons only.");
    }
  }
  if(encoding==="PCM"){
    execFileSync("/usr/bin/afconvert",["-f","m4af","-d","LEI16",name+".wav",name+".m4a"]);
  }
  const info=execFileSync("/usr/bin/afinfo",[name+".m4a"],{encoding:"utf8"});
  assert.match(info,/1 ch,\s+16000 Hz/);
  assert.match(info,/estimated duration:\s+1\.0+ sec/);
  // afinfo may print the subtype as either 'aac ' or unquoted aac.
  if(encoding==="AAC") assert.match(info,/16000 Hz,\s*'?aac\s+'?/);
  const voice=readFileSync(name+".m4a"), photo=readFileSync(name+".jpg");
  assert.equal(voice.toString("ascii",4,8),"ftyp");assert.equal(photo.readUInt16BE(),0xffd8);
  return [photo,voice];
}
const clear={ios:tone("ios",440),android:tone("android",659)};
const space=randomUUID(),circle=randomBytes(32).toString("hex");
const credentials={ios:randomBytes(32).toString("hex"),android:randomBytes(32).toString("hex")};
const actors={ios:randomUUID(),android:randomUUID()};
const hash=value=>createHash("sha256").update(value).digest("hex");
const sql=new DatabaseSync(":memory:");
sql.exec([
 "CREATE TABLE shared_sessions(token TEXT PRIMARY KEY,user TEXT,expires INTEGER)",
 "CREATE TABLE shared_spaces(id TEXT PRIMARY KEY,owner TEXT,mate TEXT,closed INTEGER DEFAULT 0)",
 "CREATE TABLE shared_blocks(blocker TEXT,blocked TEXT)",
 "CREATE TABLE partner_contact_chat(seq INTEGER PRIMARY KEY AUTOINCREMENT,space TEXT,sender TEXT,message TEXT,cipher TEXT,sent INTEGER,UNIQUE(space,sender,message))",
 "CREATE TABLE partner_contact_read(seq INTEGER PRIMARY KEY)",
 "CREATE TABLE partner_contact_location(space TEXT,sender TEXT,token TEXT,lease TEXT,expires INTEGER,tick INTEGER,received INTEGER,cipher TEXT,PRIMARY KEY(space,sender))",
 "CREATE TABLE partner_contact_rate(user TEXT PRIMARY KEY,bucket INTEGER,hits INTEGER)",
].join(";\n"));
sql.exec(readFileSync(new URL("../../../server/contact-media-staging/schema.sql",import.meta.url),"utf8"));
sql.prepare("INSERT INTO shared_spaces(id,owner,mate) VALUES (?,?,?)").run(space,actors.ios,actors.android);
for(const role of Object.keys(actors)) {
  sql.prepare("INSERT INTO shared_sessions VALUES (?,?,?)").run(hash("partner-v3:session:"+credentials[role]),actors[role],Date.now()+3600000);
}
const storage=new Map();
const backend={
  CONTACT_V1_ENABLED:"1",CONTACT_MEDIA_ENABLED:"1",
  DB:{prepare:query=>({bind:(...args)=>{
    const s=sql.prepare(query);
    return {first:()=>s.get(...args),all:()=>({results:s.all(...args)}),run:()=>s.run(...args)};
  }})},
  CONTACT_MEDIA:{
    async put(k,bytes,{sha256}){
      assert.equal(hash(bytes),Buffer.from(sha256).toString("hex"));
      assert(!storage.has(k));
      const checksums={sha256};
      storage.set(k,{bytes:bytes.slice(),checksums});return {size:bytes.length,checksums};
    },
    async get(k){
      const item=storage.get(k);
      return item?{size:item.bytes.length,body:new Blob([item.bytes]).stream(),checksums:item.checksums}:null;
    },
    async delete(k){storage.delete(k);}
  }
};
const first=new Map(), uploads=new Map();
let droppedChat=0,verifiedRetry=0,droppedMedia=0,recoveredMedia=0,receivedMedia=0;
async function forward(role,line){
  const {method,path,body}=JSON.parse(line);
  const media=path.startsWith("/v6/contact/media/"), item=media&&!path.endsWith("/capabilities");
  const headers={Authorization:"Bearer "+credentials[role]};
  if(media)headers["X-Partner-Space"]=space;
  const bytes=body===undefined?undefined:Buffer.from(body,"base64");
  if(bytes)headers["Content-Type"]=media?"application/octet-stream":"application/json";
  const request=new Request("https://fixture.invalid"+path,{method,headers,body:bytes});
  const handler=media?attachments:contact;
  const reply=await handler.fetch(request,backend);
  assert.equal(reply.status,item&&method==="POST"?201:200,"Unexpected reply on "+method+" "+(item?"attachment":path));
  assert.equal(reply.headers.get("Cache-Control"),media?"private, no-store":"no-store");
  const result=Buffer.from(await reply.arrayBuffer());
  const digest=reply.headers.get("X-Partner-Cipher-SHA256");
  const lost={status:0,type:"",body:""};
  if(path==="/v6/contact/chat/send"){
    const payload=JSON.parse(bytes), receipt=JSON.parse(result);
    assert.deepEqual(Object.keys(payload).sort(),["cipher","id","space"]);
    assert.equal(payload.space,space);
    assert.equal(receipt.id,payload.id);
    const pending=first.get(role);
    if(!pending) {
      first.set(role,{payload,receipt,recovered:false});droppedChat++;return lost;
    }
    if(!pending.recovered) {
      assert(payload.id===pending.payload.id&&payload.cipher===pending.payload.cipher);
      assert(receipt.id===pending.receipt.id&&receipt.seq===pending.receipt.seq&&receipt.sent===pending.receipt.sent);
      pending.recovered=true;verifiedRetry++;
    }
  }
  if(item&&method==="POST"){
    assert(!uploads.has(path),"An uploaded attachment was posted twice");
    const original=clear[role][Array.from(uploads.values()).filter(v=>v.role===role).length];
    assert.equal(bytes.length,original.length+28);
    assert(!bytes.includes(original));
    uploads.set(path,{role,digest:hash(bytes),verified:false,received:false});
    droppedMedia++;
    return lost;
  }
  if(item&&method==="GET"){
    const upload=uploads.get(path);
    assert(upload&&hash(result)===digest&&digest===upload.digest);
    if(role===upload.role) {
      assert(!upload.verified);upload.verified=true;recoveredMedia++;
    } else {
      assert(upload.verified&&!upload.received);upload.received=true;receivedMedia++;
    }
  }
  return {status:reply.status,body:result.toString("base64"),type:reply.headers.get("Content-Type"),digest};
}
async function peer(role,action) {
  const command=role==="ios"?["./apple"]:["java",...java];
  const child=spawn(command[0],[...command.slice(1),action],{stdio:["pipe","pipe","inherit"],timeout:30000});
  const done=once(child,"close");
  try {
    child.stdin.write(JSON.stringify({space,circle})+"\n");
    for await (const line of createInterface({input:child.stdout})){
      const response=await forward(role,line);
      child.stdin.write(JSON.stringify(response)+"\n");
    }
    assert.equal((await done)[0],0,role+" "+action);
  }finally{child.kill();}
}
try {
  await peer("ios","send");
  await peer("android","receive-and-reply");
  console.log("PASS: Swift → Java Unicode chat, JPEG, one-second "+encoding+"/M4A, decrypted bytes identical");
  await peer("ios","receive");
  console.log("PASS: Java → Swift Unicode chat, JPEG, one-second "+encoding+"/M4A, decrypted bytes identical");
  await peer("android","confirm");
  assert.equal(droppedChat,2);assert.equal(verifiedRetry,2);
  assert.equal(droppedMedia,4);assert.equal(recoveredMedia,4);assert.equal(receivedMedia,4);
  assert.equal(sql.prepare("SELECT COUNT(*) n FROM partner_contact_chat").get().n,6);
  assert.equal(sql.prepare("SELECT COUNT(*) n FROM partner_contact_read").get().n,6);
  assert.equal(sql.prepare("SELECT COUNT(*) n FROM partner_contact_media WHERE state='ready'").get().n,4);
  assert.equal(storage.size,4);
  console.log("PASS: both clients recovered 2 lost chat acknowledgments and 4 lost attachment acknowledgments; 6 unique messages, 6 read receipts, 4 private objects");
} finally {sql.close();}
