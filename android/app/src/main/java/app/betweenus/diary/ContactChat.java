package app.betweenus.diary;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pair-scoped text chat. No diary, location, subscription, push or backup integration. */
final class ContactChat {
    private static final long MAX_CURSOR = 9007199254740991L;
    private static final Pattern ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private static final Pattern HEX = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern OPAQUE = Pattern.compile("[A-Za-z0-9_-]+");
    private static final SecureRandom RANDOM = new SecureRandom();

    enum Kind {
        CHAT("chat", 4000, 5500), LOCATION("location", 800, 1200);
        final String domain;
        final int maxPlain, maxWire;
        Kind(String name, int maxPlain, int maxWire) {
            this.domain = "partner-contact-v1/" + name;
            this.maxPlain = maxPlain;
            this.maxWire = maxWire;
        }
    }

    static final class Problem extends Exception {
        private static final long serialVersionUID = 1L;
        final int status;
        final String code;
        Problem(int status, String code) {
            super(code != null && code.matches("[a-z0-9_]{1,48}") ? code : "bad_response");
            this.status = status;
            this.code = getMessage();
        }
        boolean definitiveSendFailure(){
            return "chat_full".equals(code)||"too_long".equals(code)||"empty".equals(code)||
                "bad_scope".equals(code)||"invalid_cipher".equals(code)||
                status>=400&&status<500&&status!=408&&status!=425&&status!=429;
        }
        boolean invalidatesScope() {
            return status == 401 || code.equals("login_required")
                || code.equals("pair_required") || code.equals("space_changed");
        }
    }

    static final class Scope {
        final String space, actor, peer;
        private final SecretKeySpec key;
        Scope(String space, String actor, String peer, String circle) throws GeneralSecurityException, Problem {
            if (!validID(space) || !validID(actor) || !validID(peer) || actor.equals(peer)) throw local("bad_scope");
            this.space = space;
            this.actor = actor;
            this.peer = peer;
            this.key = key(Kind.CHAT, circle, space);
        }
        boolean member(String sender) { return actor.equals(sender) || peer.equals(sender); }
    }

    /** Retry with this exact envelope. Persist only this sealed object in private, excluded storage. */
    static final class Pending {
        final String space, sender, id, cipher;
        Pending(String space, String sender, String id, String cipher) {
            this.space = space; this.sender = sender; this.id = id; this.cipher = cipher;
        }
        JSONObject toJSON() throws Exception {
            return new JSONObject().put("space", space).put("sender", sender).put("id", id).put("cipher", cipher);
        }
        static Pending fromJSON(JSONObject value) throws Exception {
            if (value == null || value.length() != 4) throw local("bad_response");
            return new Pending(string(value, "space"), string(value, "sender"), string(value, "id"), string(value, "cipher"));
        }
    }

    static final class Quote {
        final String quote, body;
        Quote(String q,String b){quote=q;body=b;}
    }
    static Quote splitQuote(String text) {
        if(text.startsWith("↪ ")){
            int end=text.indexOf("\n\n");
            if(end>2&&end+2<text.length()){
                String q=text.substring(2,end);
                if(q.codePointCount(0,q.length())<=84&&!q.contains("\n"))return new Quote(q,text.substring(end+2));
            }
        }
        return new Quote(null,text);
    }
    static String excerpt(String text) {
        String value=splitQuote(text).body.replaceAll("[\\s\\p{Z}]+"," ").trim();
        return value.codePointCount(0,value.length())<=80?value:value.substring(0,value.offsetByCodePoints(0,79))+"…";
    }
    static String quoted(String text,String quote) {
        return quote==null||quote.isEmpty()?text:"↪ "+excerpt(quote)+"\n\n"+text;
    }
    static int wireBytes(String body)throws Exception{
        return encodeStrict(new JSONObject().put("text",body).toString()).length;
    }
    static boolean isDelivery(Pending pending,Message delivered){
        return pending!=null&&delivered!=null&&pending.id.equals(delivered.id)&&pending.sender.equals(delivered.sender);
    }
    static boolean startsTimeGroup(long now,Long prior,java.time.ZoneId zone) {
        return prior==null || now<prior || now-prior>=300_000
            || !java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                .equals(java.time.Instant.ofEpochMilli(prior).atZone(zone).toLocalDate());
    }
    static String fingerprint(String text)throws Exception {
        return encode(java.security.MessageDigest.getInstance("SHA-256").digest(utf8(text)));
    }

    /** Readable legacy snapshot plus independently authenticated private, append-only frames. */
    static final class HistoryDisk {
        private static final int LIMIT=110*1024*1024, MAX_FRAME=256*1024, MAX_MESSAGES=10_000;
        private final java.nio.file.Path root;
        private Snapshot cache;
        HistoryDisk(java.nio.file.Path root){this.root=root;}
        private String context(Scope scope){return "partner-android-chat-history-v1\n"+scope.space+"\n"+scope.actor+"\n"+scope.peer;}
        private java.nio.file.Path file(Scope scope)throws Exception{return root.resolve(fingerprint(context(scope))+".sealed");}
        private java.nio.file.Path frames(Scope scope)throws Exception{return root.resolve(fingerprint(context(scope))+".appended");}
        private SecretKeySpec keyFor(Scope scope)throws Exception{
            Mac mac=Mac.getInstance("HmacSHA256");
            byte[] wire=scope.key.getEncoded();
            try{
                mac.init(new SecretKeySpec(wire,"HmacSHA256"));
                return new SecretKeySpec(mac.doFinal(utf8(context(scope))),"AES");
            }finally{java.util.Arrays.fill(wire,(byte)0);}
        }
        private Cipher cipher(int mode,Scope scope,byte[] iv)throws Exception{
            return cipher(mode,scope,iv,false);
        }
        private Cipher cipher(int mode,Scope scope,byte[] iv,boolean frame)throws Exception{
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode,keyFor(scope),new GCMParameterSpec(128,iv));
            c.updateAAD(utf8(context(scope)+(frame?"\nappend-v1":"")));
            return c;
        }
        private static final class FileMark {
            final Object identity;
            final long size;
            final java.nio.file.attribute.FileTime changed;
            FileMark(Object identity,long size,java.nio.file.attribute.FileTime changed){this.identity=identity;this.size=size;this.changed=changed;}
            boolean same(FileMark other){
                return other!=null&&identity!=null&&identity.equals(other.identity)&&size==other.size&&
                    java.util.Objects.equals(changed,other.changed);
            }
        }
        private static FileMark mark(java.nio.file.Path path)throws java.io.IOException{
            try{
                java.nio.file.attribute.BasicFileAttributes a=java.nio.file.Files.readAttributes(path,
                    java.nio.file.attribute.BasicFileAttributes.class,java.nio.file.LinkOption.NOFOLLOW_LINKS);
                if(!a.isRegularFile()||a.isSymbolicLink())throw new java.io.IOException("invalid local history");
                return new FileMark(a.fileKey(),a.size(),a.lastModifiedTime());
            }catch(java.nio.file.NoSuchFileException missing){return new FileMark("missing",0,null);}
        }
        private static final class Snapshot{
            final Scope scope;
            final ArrayList<Message> rows;
            final FileMark base,log;
            final long verifiedLength;
            Snapshot(Scope scope,ArrayList<Message> rows,FileMark base,FileMark log,long verifiedLength){
                this.scope=scope;this.rows=rows;this.base=base;this.log=log;this.verifiedLength=verifiedLength;
            }
            long cursor(){return historyCursor(rows);}
            boolean matches(Scope target,FileMark a,FileMark b){
                return scope.space.equals(target.space)&&scope.actor.equals(target.actor)&&scope.peer.equals(target.peer)&&
                    scope.key.equals(target.key)&&base.same(a)&&log.same(b);
            }
        }
        static final class Gap extends java.io.IOException{
            final List<Message> verified;
            Gap(List<Message> verified){super("local chat cache requires resync");this.verified=new ArrayList<>(verified);}
        }
        private byte[] openLocal(Scope scope,byte[] raw,boolean frame)throws Exception{
            return cipher(Cipher.DECRYPT_MODE,scope,java.util.Arrays.copyOf(raw,12),frame).doFinal(raw,12,raw.length-12);
        }
        private ArrayList<Message> decodeRows(Scope scope,JSONArray rows,long after,int cap)throws Exception{
            if(rows.length()>cap)throw local("bad_response");
            ArrayList<Message> saved=new ArrayList<>(rows.length());
            long prior=after;
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                long seq=number(row,"seq",1),sent=number(row,"sent",1);
                String id=string(row,"id"),sender=string(row,"sender"),text=string(row,"text");
                if(!scope.member(sender)||!validID(id)||seq<=prior||blank(text)||utf8(text).length>Kind.CHAT.maxPlain)
                    throw local("bad_response");
                saved.add(new Message(id,seq,sender,text,sent));prior=seq;
            }
            return saved;
        }
        private ArrayList<Message> readOld(Scope scope,FileMark old){
            if(old.size<29||old.size>LIMIT)return new ArrayList<>();
            try{
                byte[] raw=java.nio.file.Files.readAllBytes(file(scope));
                if(raw.length<29||raw.length>LIMIT)throw local("bad_response");
                byte[] clear=openLocal(scope,raw,false);
                try{return decodeRows(scope,new JSONArray(decodeStrict(clear)),0,MAX_MESSAGES);}
                finally{java.util.Arrays.fill(clear,(byte)0);}
            }catch(Exception corrupt){return new ArrayList<>();}
        }
        private Snapshot load(Scope scope)throws Exception{
            java.nio.file.Path stream=frames(scope);
            FileMark old=mark(file(scope)), appended=mark(stream);
            if(cache!=null&&cache.matches(scope,old,appended))return cache;
            ArrayList<Message> rows=readOld(scope,old);
            long complete=0;
            if(appended.size>0&&appended.size<=LIMIT){
                try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.BufferedInputStream(java.nio.file.Files.newInputStream(stream)))){
                    while(appended.size-complete>=4){
                        int length=in.readInt();
                        if(length<29||length>MAX_FRAME||appended.size-complete-4<length)break;
                        byte[] raw=new byte[length];in.readFully(raw);
                        try{
                            byte[] clear=openLocal(scope,raw,true);
                            try{
                                JSONObject frame=new JSONObject(decodeStrict(clear));
                                long before=historyCursor(rows);
                                if(frame.length()!=2||number(frame,"after",0)!=before)break;
                                ArrayList<Message> page=decodeRows(scope,frame.getJSONArray("rows"),before,32);
                                if(page.isEmpty()||rows.size()+page.size()>MAX_MESSAGES)break;
                                rows.addAll(page);
                            }finally{java.util.Arrays.fill(clear,(byte)0);}
                        }catch(Exception corrupt){break;}
                        complete+=4L+length;
                    }
                }catch(java.io.EOFException partial){/* Only the authenticated prefix is visible. */}
            }
            cache=new Snapshot(scope,rows,old,appended,complete);
            return cache;
        }
        synchronized List<Message> read(Scope scope){
            try{return new ArrayList<>(load(scope).rows);}
            catch(Exception unavailable){cache=null;return new ArrayList<>();}
        }
        synchronized void requireCursor(Scope scope,long after)throws Exception{
            Snapshot persisted=load(scope);
            if(persisted.cursor()!=after)throw new Gap(persisted.rows);
        }
        synchronized List<Message> append(Scope scope,Page page,long after)throws Exception{
            Snapshot saved=load(scope);
            long cursor=saved.cursor();
            if(cursor>=page.cursor)return new ArrayList<>(saved.rows);
            if(cursor<after)throw new Gap(saved.rows);
            if(page.messages.isEmpty()||page.messages.size()>32||page.messages.get(page.messages.size()-1).seq!=page.cursor)
                throw local("bad_response");
            JSONArray changes=new JSONArray();
            long prior=after;
            for(Message row:page.messages){
                if(row.seq<=prior||!scope.member(row.sender)||!validID(row.id)||row.sent<1||blank(row.text)||
                    utf8(row.text).length>Kind.CHAT.maxPlain)throw local("bad_response");
                prior=row.seq;
                if(row.seq>cursor)changes.put(new JSONObject().put("id",row.id).put("seq",row.seq)
                    .put("sender",row.sender).put("text",row.text).put("sent",row.sent));
            }
            if(changes.length()==0||saved.rows.size()+changes.length()>MAX_MESSAGES)throw local("bad_response");
            byte[] iv=new byte[12];RANDOM.nextBytes(iv);
            byte[] clear=utf8(new JSONObject().put("after",cursor).put("rows",changes).toString()), sealed;
            try{sealed=cipher(Cipher.ENCRYPT_MODE,scope,iv,true).doFinal(clear);}
            finally{java.util.Arrays.fill(clear,(byte)0);}
            int length=iv.length+sealed.length;
            long baseBytes=saved.base.size>LIMIT?0:saved.base.size;
            if(length>MAX_FRAME||baseBytes+saved.verifiedLength+4L+length>LIMIT)throw local("bad_response");
            java.nio.file.Files.createDirectories(root);
            java.nio.file.Path output=frames(scope);
            // Any interrupted tail is outside verifiedLength. Repair only after an authenticated
            // server replacement is ready; legacy data and all verified frames remain untouched.
            try(java.io.RandomAccessFile out=new java.io.RandomAccessFile(output.toFile(),"rw")){
                if(out.length()<saved.verifiedLength)throw new Gap(saved.rows);
                out.setLength(saved.verifiedLength);
                out.seek(saved.verifiedLength);
                out.writeInt(length);out.write(iv);out.write(sealed);out.getFD().sync();
            }catch(Exception failure){cache=null;throw failure;}
            ArrayList<Message> merged=new ArrayList<>(saved.rows);
            for(Message row:page.messages)if(row.seq>cursor)merged.add(row);
            cache=new Snapshot(scope,merged,saved.base,mark(output),saved.verifiedLength+4L+length);
            return new ArrayList<>(merged);
        }
        synchronized void remove(Scope scope){
            cache=null;
            try{java.nio.file.Files.deleteIfExists(file(scope));}catch(Exception ignored){}
            try{java.nio.file.Files.deleteIfExists(frames(scope));}catch(Exception ignored){}
        }
    }
    static long historyCursor(List<Message> history){
        return history.isEmpty()?0:history.get(history.size()-1).seq;
    }

    static final class Receipt {
        final String space, id;
        final long seq, sent;
        Receipt(String space, String id, long seq, long sent) { this.space=space; this.id=id; this.seq=seq; this.sent=sent; }
    }
    static final class Message {
        final String id, sender, text;
        final long seq, sent;
        Message(String id, long seq, String sender, String text, long sent) {
            this.id=id; this.seq=seq; this.sender=sender; this.text=text; this.sent=sent;
        }
    }
    static final class Page {
        final List<Message> messages;
        final long cursor;
        final boolean more;
        Page(List<Message> messages, long cursor, boolean more) {
            this.messages = Collections.unmodifiableList(new ArrayList<>(messages));
            this.cursor=cursor; this.more=more;
        }
    }
    /** Injectable app transport: HTTPS dedicated host, authenticated, no redirects or body/request logging. */
    interface Request { HTTP post(String literalPath, JSONObject postJSON) throws Exception; }
    static final class HTTP {
        final int status;
        final JSONObject json;
        HTTP(int status, JSONObject json) { this.status=status; this.json=json; }
    }
    static final class Client {
        final Scope scope;
        private final Request request;
        Client(Scope scope, Request request) { this.scope=scope; this.request=request; }

        Pending prepare(String text) throws Exception {
            if (text == null || blank(text)) throw local("empty");
            if (text.length() > Kind.CHAT.maxPlain) throw local("too_long");
            byte[] clear = encodeStrict(new JSONObject().put("text", text).toString());
            if (clear.length > Kind.CHAT.maxPlain) throw local("too_long");
            String id = UUID.randomUUID().toString();
            String wire = seal(Kind.CHAT, scope.key, aad(Kind.CHAT, scope.space, scope.actor, id, 0), clear);
            return new Pending(scope.space, scope.actor, id, wire);
        }
        String preview(Pending pending) throws Exception {
            if (!scope.space.equals(pending.space) || !scope.actor.equals(pending.sender)) throw local("bad_scope");
            return decodeText(pending.sender, pending.id, pending.cipher);
        }
        Receipt send(Pending pending) throws Exception {
            preview(pending);
            JSONObject result = perform("/v6/contact/chat/send",
                new JSONObject().put("space", pending.space).put("id", pending.id).put("cipher", pending.cipher));
            if (!scope.space.equals(string(result, "space")) || !pending.id.equals(string(result, "id"))) throw local("bad_response");
            return new Receipt(scope.space, pending.id, number(result, "seq", 1), number(result, "sent", 1));
        }
        Page poll(long after) throws Exception {
            if (after < 0 || after > MAX_CURSOR) throw local("bad_response");
            JSONObject result = perform("/v6/contact/chat/poll", new JSONObject().put("space", scope.space).put("after", after));
            Object list = result.opt("rows"), more = result.opt("more");
            if (!scope.space.equals(string(result, "space")) || !(list instanceof JSONArray)
                || !(more instanceof Boolean)) throw local("bad_response");
            JSONArray rows = (JSONArray)list;
            int count = rows.length();
            if (count > 32 || ((Boolean)more && count != 32)) throw local("bad_response");
            List<Message> page = new ArrayList<>(count);
            long cursor = after;
            for (int i=0; i<count; i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) throw local("bad_response");
                long seq = number(row, "seq", 1), sent = number(row, "sent", 1);
                if (seq <= cursor) throw local("bad_response");
                String sender=string(row, "sender"), id=string(row, "id");
                page.add(new Message(id, seq, sender, decodeText(sender,id,string(row,"cipher")), sent));
                cursor = seq;
            }
            if (cursor != number(result, "cursor", 0)) throw local("bad_response");
            return new Page(page, cursor, (Boolean)more);
        }
        java.util.Set<Long> readReceipts(List<Long> seen,List<Long> watch)throws Exception {
            java.util.Set<Long> watched=new java.util.HashSet<>(watch);
            if(!validSequences(seen)||!validSequences(watch))throw local("bad_response");
            JSONObject result=perform("/v6/contact/chat/receipts",new JSONObject()
                .put("space",scope.space).put("seen",new JSONArray(seen)).put("watch",new JSONArray(watch)));
            Object raw=result.opt("read");
            if(!scope.space.equals(string(result,"space"))||!(raw instanceof JSONArray))throw local("bad_response");
            JSONArray list=(JSONArray)raw;
            if(list.length()>32)throw local("bad_response");
            java.util.Set<Long> read=new java.util.HashSet<>();
            for(int i=0;i<list.length();i++){
                Object value=list.get(i);
                if(!(value instanceof Long)&&!(value instanceof Integer))throw local("bad_response");
                long seq=((Number)value).longValue();
                if(!watched.contains(seq)||!read.add(seq))throw local("bad_response");
            }
            return read;
        }
        private boolean validSequences(List<Long> items){
            if(items.size()>32||new java.util.HashSet<>(items).size()!=items.size())return false;
            for(Long seq:items)if(seq==null||seq<1||seq>MAX_CURSOR)return false;
            return true;
        }
        private JSONObject perform(String path, JSONObject value) throws Exception {
            HTTP result = request.post(path, value);
            if (result == null) throw local("bad_response");
            if (result.status < 200 || result.status > 299)
                throw new Problem(result.status, result.json == null ? null : result.json.optString("error"));
            if (result.json == null) throw local("bad_response");
            return result.json;
        }
        private String decodeText(String sender, String id, String cipher) throws Exception {
            if (!scope.member(sender)) throw local("bad_scope");
            byte[] clear=open(Kind.CHAT, scope.key, aad(Kind.CHAT,scope.space,sender,id,0), cipher);
            // Discard provider exceptions rather than presenting raw message content.
            try {
                JSONObject value=new JSONObject(decodeStrict(clear));
                String text=string(value, "text");
                if (value.length() != 1 || blank(text)) throw local("invalid_cipher");
                return text;
            } catch (Exception ignored) { throw local("invalid_cipher"); }
            finally { java.util.Arrays.fill(clear,(byte)0); }
        }
    }

    static String seal(Kind kind, String circle, String space, String sender, String id, long tick, byte[] clear) throws Exception {
        return seal(kind, key(kind,circle,space), aad(kind,space,sender,id,tick), clear);
    }
    static byte[] open(Kind kind, String circle, String space, String sender, String id, long tick, String cipher) throws Exception {
        return open(kind, key(kind,circle,space), aad(kind,space,sender,id,tick), cipher);
    }
    private static SecretKeySpec key(Kind kind, String circle, String space) throws GeneralSecurityException, Problem {
        if (kind == null || !validID(space) || circle == null || !HEX.matcher(circle).matches()) throw local("bad_scope");
        byte[] raw=new byte[32];
        for (int i=0;i<32;i++) raw[i]=(byte)Integer.parseInt(circle.substring(i*2,i*2+2), 16);
        // RFC 5869: Extract; one Expand block suffices for a 32-byte AES key.
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(utf8(space), "HmacSHA256"));
        byte[] prk=mac.doFinal(raw);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(utf8(kind.domain));
        mac.update((byte)1);
        byte[] key=mac.doFinal();
        SecretKeySpec aes=new SecretKeySpec(key,"AES");
        java.util.Arrays.fill(raw,(byte)0);
        java.util.Arrays.fill(prk,(byte)0);
        java.util.Arrays.fill(key,(byte)0);
        return aes;
    }
    private static byte[] aad(Kind kind, String space, String sender, String id, long tick) throws Problem {
        if (kind == null || !validID(space) || !validID(sender) || !validID(id)
            || (kind == Kind.CHAT ? tick != 0 : tick < 1 || tick > 1000000)) throw local("bad_scope");
        return utf8(kind.domain+"\n"+space+"\n"+sender+"\n"+id+"\n"+tick);
    }
    private static String seal(Kind kind, SecretKeySpec key, byte[] aad, byte[] clear) throws Exception {
        if (clear == null || clear.length == 0 || clear.length > kind.maxPlain) throw local("too_long");
        byte[] nonce=new byte[12];
        RANDOM.nextBytes(nonce);
        Cipher gcm=Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,nonce));
        gcm.updateAAD(aad);
        byte[] body=gcm.doFinal(clear);
        return encode(ByteBuffer.allocate(nonce.length+body.length).put(nonce).put(body).array());
    }
    private static byte[] open(Kind kind, SecretKeySpec key, byte[] aad, String cipher) throws Exception {
        if (cipher == null || cipher.length() < 39 || cipher.length() > kind.maxWire || cipher.length()%4==1
            || !OPAQUE.matcher(cipher).matches()) throw local("invalid_cipher");
        try {
            byte[] raw=Base64.getUrlDecoder().decode(cipher);
            if (raw.length<29 || raw.length>kind.maxPlain+28 || !encode(raw).equals(cipher)) throw local("invalid_cipher");
            Cipher gcm=Cipher.getInstance("AES/GCM/NoPadding");
            gcm.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,raw,0,12));
            gcm.updateAAD(aad);
            return gcm.doFinal(raw,12,raw.length-12);
        } catch (GeneralSecurityException|IllegalArgumentException ignored) { throw local("invalid_cipher"); }
    }

    private static boolean validID(String value) { return value!=null && ID.matcher(value).matches(); }
    private static Problem local(String code) { return new Problem(0,code); }
    private static String encode(byte[] value) { return Base64.getUrlEncoder().withoutPadding().encodeToString(value); }
    private static byte[] utf8(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static String decodeStrict(byte[] raw) throws Exception {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
    }
    private static byte[] encodeStrict(String value) throws Problem {
        try {
            ByteBuffer raw=StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(value));
            byte[] result=new byte[raw.remaining()];
            raw.get(result);
            return result;
        } catch (Exception ignored) { throw local("invalid_text"); }
    }
    private static boolean blank(String s) {
        for (int i=0;i<s.length();) {
            int cp=s.codePointAt(i);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) return false;
            i+=Character.charCount(cp);
        }
        return true;
    }
    private static long number(JSONObject value, String field, int minimum) throws Problem {
        Object raw=value.opt(field);
        if (!(raw instanceof Long) && !(raw instanceof Integer)) throw local("bad_response");
        long n=((Number)raw).longValue();
        if (n < minimum || n > MAX_CURSOR) throw local("bad_response");
        return n;
    }
    private static String string(JSONObject value, String field) throws Problem {
        Object raw=value.opt(field);
        if (!(raw instanceof String)) throw local("bad_response");
        return (String)raw;
    }
}
