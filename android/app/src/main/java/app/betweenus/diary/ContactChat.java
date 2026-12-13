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
        boolean invalidatesScope() {
            return status == 401 || status == 403 || code.equals("login_required")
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
        Receipt send(Pending pending) throws Exception {
            if (!scope.space.equals(pending.space) || !scope.actor.equals(pending.sender)) throw local("bad_scope");
            decodeText(pending.sender, pending.id, pending.cipher);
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
