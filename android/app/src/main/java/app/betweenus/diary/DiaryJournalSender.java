package app.betweenus.diary;

import java.util.Map;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/** Serial worker. Enqueues before sending, and removes only an exact accepted request. */
final class DiaryJournalSender {
    interface Transport { JSONObject push(JSONObject op) throws Exception; }
    private final String space,circle;
    private final DiaryJournalOutbox outbox;
    private final Transport remote;
    private final BooleanSupplier validLease;

    DiaryJournalSender(String space,String circle,DiaryJournalOutbox outbox,Transport remote,BooleanSupplier validLease){
        if(!SharedCipher.isID(space)||!SharedCipher.key(circle).equals(circle))throw new IllegalArgumentException();
        this.space=space;this.circle=circle;this.outbox=outbox;this.remote=remote;this.validLease=validLease;
    }
    private void requireLease()throws java.io.IOException {
        if(!validLease.getAsBoolean())throw new java.io.IOException("共同手帐的登录或绑定已变化。");
    }
    void enqueue(DiaryJournalProjection.Row row,int base,boolean deleted)throws Exception {
        requireLease();
        String id=DiaryJournalCipher.identity(circle,row.collection,row.stable);
        byte[] clear=deleted?DiaryModel.object("collection",row.collection,"value",DiaryModel.object("id",row.stable),"deleted",true)
            .toString().getBytes(java.nio.charset.StandardCharsets.UTF_8):row.cleartext();
        JSONObject prior=outbox.operation(id);
        if(prior!=null){
            if(prior.getInt("base")==base&&prior.getBoolean("deleted")==deleted&&
               java.util.Arrays.equals(clear,DiaryJournalCipher.open(circle,space,id,base+1,prior.getString("cipher")).getBytes(java.nio.charset.StandardCharsets.UTF_8)))return;
            throw new java.io.IOException("这一条有还未确认的同步改动。");
        }
        String cipher=DiaryJournalCipher.seal(circle,space,id,base+1,clear);
        outbox.hold(DiaryModel.object("space",space,"id",id,"base",base,"cipher",cipher,"deleted",deleted));
    }
    /** Reconstruct acknowledgement from the authenticated inbox after a dropped server reply. */
    static JSONObject acknowledgedInInbox(String space,String circle,JSONObject op,DiaryJournalInbox.Entry accepted)throws Exception {
        if(accepted==null||!space.equals(op.getString("space"))||!accepted.id.equals(op.getString("id"))||
           accepted.version!=op.getInt("base")+1||accepted.deleted!=op.getBoolean("deleted"))return null;
        JSONObject saved=new JSONObject(DiaryJournalCipher.open(circle,space,accepted.id,accepted.version,op.getString("cipher")));
        String section=saved.getString("collection");
        if(!accepted.collection.equals(section)||!accepted.id.equals(DiaryJournalCipher.identity(circle,section,accepted.stable)))return null;
        JSONObject value=saved.getJSONObject("value");
        if(accepted.deleted){
            if(!saved.optBoolean("deleted")||value.length()!=1||!accepted.stable.equals(value.getString("id")))return null;
        }else{
            if(saved.optBoolean("deleted"))return null;
            String expected=DiaryJournalDelta.digest(new DiaryJournalProjection.Row(section,accepted.stable,value));
            String actual=DiaryJournalDelta.digest(new DiaryJournalProjection.Row(section,accepted.stable,accepted.value));
            if(!expected.equals(actual))return null;
        }
        return DiaryModel.object("id",accepted.id,"version",accepted.version,"seq",accepted.seq);
    }
    int flush(int budget)throws Exception {
        if(budget<1||budget>32)throw new IllegalArgumentException();
        requireLease();
        int sent=0;
        for(Map.Entry<String,JSONObject> item:outbox.pending().entrySet()){
            if(sent>=budget)break;
            requireLease();
            JSONObject exact=new JSONObject(item.getValue().toString());
            JSONObject answer=remote.push(new JSONObject(exact.toString()));
            requireLease();
            if(!outbox.acknowledge(exact,answer.getString("id"),answer.getInt("version")))
                throw new java.io.IOException("同步确认不匹配，稍后自动重试。");
            sent++;
        }
        return sent;
    }
}
