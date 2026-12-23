package app.betweenus.diary;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.json.*;
import static app.betweenus.diary.DiaryModel.object;

public final class AndroidPeer {
    private static final BufferedReader input =
        new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static JSONObject exchange(String request) throws IOException {
        System.out.println(request);
        System.out.flush();
        String line = input.readLine();
        if (line == null) throw new EOFException();
        return new JSONObject(line);
    }

    private static final String USER = "huawei";
    // The temporary file replaces only Android's secure storage API. Each action runs in a new JVM.
    private static AndroidPeer connect(String action) throws Exception {
        String token = input.readLine();
        String session = object("name",USER,"token",token).toString();
        var file = Path.of("synthetic-binding.json");
        var saved = Files.exists(file) ? new JSONObject(Files.readString(file)) : new JSONObject();
        var binding = new JournalBinding(name -> "last_session".equals(name) ? session : saved.optString(name,null),
            (name,value) -> {
                if (value == null) saved.remove(name); else saved.put(name,value);
                Files.writeString(file,saved.toString());
            },saved);
        String pending = JournalBinding.pending(USER);
        if ("both-invited".equals(action)) {
            String[] parts = SharedCipher.invite(input.readLine());
            try {
                binding.join(USER,token,parts,(route,body,auth) -> {
                    check("me".equals(route) && body == null && token.equals(auth));
                    return exchange("me"); // No join POST is allowed while we own a pending invitation.
                });
                throw new AssertionError("Expected pending owner invitation");
            } catch (SyncPilot.Problem expected) {
                check(expected.status == 409 && "own_invite_pending".equals(expected.code));
            }
            check(!Files.exists(file) && !binding.enabled(USER) && !binding.accepted(USER,parts[0]));
            return null;
        }
        if ("join".equals(action)) {
            String[] parts = SharedCipher.invite(input.readLine());
            for (var service : SyncConnection.Service.values()) check(service.ready(exchange(service.path)));
            try {
                binding.join(USER,token,parts,(route,body,auth) -> {
                    check(token.equals(auth));
                    if ("me".equals(route)) {
                        check(body == null);
                        var pair = exchange("me");
                        check(!pair.getBoolean("bound") && pair.get("role") == JSONObject.NULL
                              && pair.get("space") == JSONObject.NULL);
                        return pair;
                    }
                    check("join".equals(route) && body.length() == 1 && parts[1].equals(body.get("invite")));
                    check(saved.has(pending) && !binding.enabled(USER));
                    return exchange("join " + body);
                });
                throw new AssertionError("Expected lost join reply");
            } catch (EOFException expected) {}
            check(saved.has(pending) && !saved.has("circle:"+USER+":"+parts[0]) && !binding.enabled(USER));
            return null;
        }
        // No invitation is provided again. Only the stored intent and authenticated /me can restore the key.
        var pair = exchange("me");
        boolean restored = binding.observe(USER,token,pair);
        String space = pair.getString("space");
        check(restored == "recover".equals(action) && !saved.has(pending) && binding.accepted(USER,space));
        return new AndroidPeer(space,saved.getString("circle:"+USER+":"+space));
    }

    private final String space, circle;
    private final Map<String,DiaryJournalInbox.Entry> inbox = new HashMap<>();
    private long cursor;
    private AndroidPeer(String space,String circle) { this.space = space; this.circle = circle; }
    private DiaryJournalOutbox queue() { return new DiaryJournalOutbox(new File("."),USER,space); }
    private void pull() throws Exception {
        check(exchange("status").getBoolean("live"));
        DiaryJournalInbox.Page page;
        do {
            page = DiaryJournalInbox.read(exchange("pull " + cursor),space,circle,cursor,inbox);
            for (var entry : page.entries) inbox.put(entry.id,entry);
            cursor = page.cursor;
        } while (page.more);
    }
    private DiaryModel snapshot() throws Exception {
        var rows = new ArrayList<DiaryJournalProjection.Row>();
        for (var entry : inbox.values()) rows.add(entry.record());
        return DiaryJournalProjection.candidate(rows,new DiaryModel(),Set.of());
    }

    private void edit(DiaryModel book) throws Exception {
        var wish = book.list("wishes").get(0);
        check(!wish.getBoolean("done") && "一起去".equals(wish.getString("note")));
        wish.put("done",true).put("dateLink",book.list("dates").get(0).getString("id"));
        book.save("journals",object("id",DiaryModel.id(),"title","回忆","body","安卓新增 🌿",
                "photos",new JSONArray(),"when",1798000123000L));
        book.save("expensesV2",object("id",DiaryModel.id(),"title","私密礼物","kind","送礼","amount","55",
                "currency","CNY","date",1798000000000L,"note","仅安卓本机","photos",new JSONArray().put(DiaryModel.id())));
        var projection = DiaryJournalProjection.collect(book);
        check(projection.rows.size() == 5 && projection.photos.isEmpty());
        var offline = new DiaryJournalSender(space,circle,queue(),op -> {
            throw new EOFException("Offline");
        },() -> true);
        for (var row : projection.rows.values()) {
            check(!row.value.toString().contains("仅安卓本机"));
            String id = DiaryJournalCipher.identity(circle,row.collection,row.stable);
            var previous = inbox.get(id);
            String before = previous == null ? null : DiaryJournalDelta.digest(previous.record());
            String now = DiaryJournalDelta.digest(row);
            int version = previous == null ? 0 : previous.version;
            var action = DiaryJournalDelta.plan(version,before,version,false,now,now.equals(before));
            if (action == DiaryJournalDelta.Next.PUSH) offline.enqueue(row,version,false);
            else check(action == DiaryJournalDelta.Next.NOTHING);
        }
        try { offline.flush(2); throw new AssertionError("Expected offline"); }
        catch (EOFException expected) {}

        // Reopen the disk queue. Lose the first reply after commit, then recover it from a verified pull.
        var reopened = queue();
        check(reopened.pending().size() == 2);
        var first = reopened.pending().values().iterator().next();
        var interrupted = new DiaryJournalSender(space,circle,reopened,op -> {
            exchange(op.toString());
            throw new EOFException("Reply lost");
        },() -> true,true);
        try { interrupted.sendOne(first); throw new AssertionError("Expected lost reply"); }
        catch (EOFException expected) {}
        check(queue().pending().size() == 2);
        pull();
        var sender = new DiaryJournalSender(space,circle,reopened,op -> exchange(op.toString()),() -> true,true);
        var receipt = DiaryJournalSender.acknowledgedInInbox(space,circle,first,inbox.get(first.getString("id")));
        check(receipt != null && sender.confirm(first,receipt));
        check(sender.flush(2) == 1 && queue().pending().isEmpty() && queue().accepted().size() == 2);
        pull();
        check(cursor == 6 && inbox.size() == 5 && snapshot().list("journals").size() == 1);
    }

    public static void main(String[] args) throws Exception {
        var peer = connect(args[0]);
        if (peer == null || "recover".equals(args[0])) return;
        peer.pull();
        var book = peer.snapshot();
        check(book.list("places").size() == 1 && "测试公园".equals(book.list("places").get(0).getString("name")));
        check(book.list("wishes").size() == 1 && book.list("dates").size() == 1);
        check(book.list("expensesV2").size() == 1 && "25".equals(book.list("expensesV2").get(0).getString("amount")));
        if ("edit".equals(args[0])) {
            check(peer.cursor == 4 && peer.inbox.size() == 4);
            peer.edit(book);
            System.err.println("PASS: Android verified two pages, recovered offline edits and reconciled a lost reply");
        } else {
            check(peer.cursor == 8 && peer.inbox.size() == 5 && peer.queue().pending().isEmpty());
            check(!book.list("wishes").get(0).getBoolean("done") && book.list("wishes").get(0).isNull("dateLink"));
            check(book.list("journals").size() == 1 && "手机端已收到 🌿".equals(book.list("journals").get(0).getString("body")));
        }
    }
}
