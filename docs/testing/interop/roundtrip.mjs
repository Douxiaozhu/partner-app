// Invoke the archived Worker directly. The native test processes only exchange lines over pipes.
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {randomBytes, pbkdf2Sync} from 'node:crypto';
import {once} from 'node:events';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {createInterface} from 'node:readline';
import {DatabaseSync} from 'node:sqlite';
import {pathToFileURL} from 'node:url';

process.chdir(process.argv[2]);
const {default: worker} = await import(pathToFileURL(resolve('worker.mjs')));
const sql = new DatabaseSync(':memory:');
sql.exec(readFileSync('schema.sql', 'utf8'));
const random = (n=32) => randomBytes(n).toString('hex');
// Only the D1 operations used by these routes. SQLite executes the original SQL and triggers.
const DB = {
  prepare(query) {
    const stmt = sql.prepare(query);
    return {bind: (...args) => ({
      first: () => stmt.get(...args),
      all: async () => ({results: stmt.all(...args)}),
      run: () => ({meta: stmt.run(...args)})
    })};
  },
  batch(items) {
    sql.exec('BEGIN');
    try {
      const result = items.map(item => item.run());
      sql.exec('COMMIT');
      return result;
    } catch (err) { sql.exec('ROLLBACK'); throw err; }
  }
};
const env = {DB, LIMIT_SALT: random(), PASSWORD_PEPPER: random()};
async function call(path, token, body, expected=200) {
  const headers = {'Content-Type':'application/json'};
  if (token) headers.Authorization = 'Bearer ' + token;
  const req = new Request('https://fixture.invalid/' + path, {
    method: body ? 'POST' : 'GET', headers, body: JSON.stringify(body)
  });
  const response = await worker.fetch(req, env);
  const result = await response.json();
  assert.equal(response.status, expected, path.split('?')[0] + ': ' + result.error);
  return result;
}
async function account(accountNumber) {
  const salt = random(16);
  const proof = pbkdf2Sync(random(), Buffer.from(salt,'hex'), 600000, 32, 'sha256').toString('hex');
  await call('v5/register', null, {accountNumber, displayName:'Test', key:random(), salt, proof});
  assert.equal((await call('v5/password/salt?accountNumber='+accountNumber)).salt, salt);
  const login = await call('v5/login', null, {accountNumber, proof});
  return login.session;
}
const apple = await account('123456'), android = await account('654321');
const {space, invite} = await call('v3/invite', apple, {});
const bundle = ['partner3', space, invite, random()].join('.');
const mate = {space, role:'mate', bound:true};
const health = [];
const journal = 'v4/journal/';
const own = await call('v3/invite', android, {});
assert.notEqual(own.space, space);
assert.equal((await peer(android, 'both-invited')).length, 0);
assert.equal((await call('v3/cancel_invite', android, {})).ok, true);
console.log('PASS: Android diagnosed own_invite_pending without posting or granting consent before cancellation');
await peer(android, 'join');
assert.deepEqual(health, ['/v5/password/health','/v3/health','/v4/health']);
await peer(android, 'recover');
assert.deepEqual(await call('v3/me', apple), {space, role:'owner', bound:true});
console.log('PASS: Android checked three services and restored a lost join via /v3/me in a fresh JVM');
assert.equal((await call(journal+'consent', apple, {space})).ready, false);
assert.equal((await call(journal+'finish_import', apple, {space}, 409)).error, 'consent_required');
assert.equal((await call(journal+'consent', android, {space})).ready, true);
console.log('PASS: isolated v5 accounts, binding and two-sided consent');

async function peer(token, action) {
  const command = token === apple ? ['./apple'] :
    ['java', '-cp', '.:' + process.env.ORG_JSON_JAR, 'app.betweenus.diary.AndroidPeer'];
  const child = spawn(command[0], [...command.slice(1), action], {
    stdio:['pipe','pipe','inherit'], timeout:30000
  });
  const closed = once(child,'close');
  const pushes = [];
  let pairChecks = 0;
  try {
    if (token === android) child.stdin.write(token + '\n');
    if (token === apple || action === 'join' || action === 'both-invited') child.stdin.write(bundle + '\n');
    for await (const request of createInterface({input:child.stdout})) {
      let reply;
      if (request.endsWith('/health')) {
        health.push(request);
        reply = await call(request.slice(1));
      } else if (request === 'me') {
        pairChecks++;
        reply = await call('v3/me', token);
        if (action === 'both-invited') assert.deepEqual(reply, {space:own.space, role:'owner', bound:false});
        else assert.deepEqual(reply, action === 'join' ? {space:null, role:null, bound:false} : mate);
      } else if (request.startsWith('join ')) {
        assert.equal(action, 'join');
        assert.deepEqual(await call('v3/join', token, JSON.parse(request.slice(5))), mate);
        child.stdin.end(); // Drop the reply after the server commits.
        continue;
      } else if (request === 'status') reply = await call(journal+'status', token);
      else if (/^pull [0-9]+$/.test(request)) {
        reply = await call(journal+'pull?space='+space+'&after='+request.slice(5), token);
      } else {
        const op = JSON.parse(request);
        reply = await call(journal+'push', token, op);
        pushes.push({...reply, op});
      }
      child.stdin.write(JSON.stringify(reply) + '\n');
    }
    assert.equal((await closed)[0], 0, action);
    if (action === 'both-invited') assert.equal(pairChecks, 1);
    return pushes;
  } finally { child.kill(); }
}

const seed = await peer(apple, 'seed');
assert.equal(seed.length, 5);
assert.ok(seed[1].replayed && seed[1].seq === seed[0].seq && seed[1].id === seed[0].id);
assert.equal((await call(journal+'finish_import', apple, {space})).live, false);
assert.equal((await call(journal+'finish_import', android, {space})).live, true);
console.log('PASS: Apple lost receipt and exact retry produced four unique records');
const edits = await peer(android, 'edit');
assert.equal(edits.length, 2);
assert.equal((await peer(apple, 'reply')).length, 2);
const firstEdit = edits.find(({op}) => op.base === 1);
assert.ok(firstEdit);
assert.equal((await call(journal+'push', android, firstEdit.op, 409)).error, 'edit_conflict');
assert.equal((await peer(android, 'verify')).length, 0);
const counts = sql.prepare('SELECT records,seq FROM shared_journal_usage').get();
assert.ok(counts.records === 5 && counts.seq === 8);
sql.close();
console.log('PASS: Swift → Java → Swift → Java, 5 shared records, 8 revisions, stale edit rejected');
