import {createHash,hkdfSync,createCipheriv} from 'node:crypto';
// Synthetic inputs used only for deterministic interop regression. Live nonces must be random.
const domain='partner-contact-v1/media';
const circle='1337'.repeat(16);
const pair='00112233-4455-4677-8899-aabbccddeeff';
const sender='88776655-4433-4211-8811-ccee44bbdd55';
const id='a1111111-b222-4333-8444-a55555555555';
const nonce=Buffer.from('000102030405060708090a0b','hex');
const clear=Buffer.from('Partner test-only attachment\n你好');
const key=Buffer.from(hkdfSync('sha256',Buffer.from(circle,'hex'),Buffer.from(pair),Buffer.from(domain),32));
const aad=Buffer.from([domain,pair,sender,id].join('\n'));
const out=createCipheriv('aes-256-gcm',key,nonce).setAAD(aad);
const packet=Buffer.concat([nonce,out.update(clear),out.final(),out.getAuthTag()]);
const hash=createHash('sha256').update(packet).digest('hex');
process.stdout.write(JSON.stringify({circle,pair,sender,id,nonce:nonce.toString('hex'),plaintext:clear.toString('hex'),packet:packet.toString('hex'),sha256:hash},null,2)+'\n');
