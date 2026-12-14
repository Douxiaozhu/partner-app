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
    private final boolean keepAcceptance;

    DiaryJournalSender(String space,String circle,DiaryJournalOutbox outbox,Transport remote,BooleanSupplier validLease){
        this(space,circle,outbox,remote,validLease,false);
    }
    DiaryJournalSender(String space,String circle,DiaryJournalOutbox outbox,Transport remote,BooleanSupplier validLease,boolean keepAcceptance){
        this.keepAcceptance=keepAcceptance;
        if(!SharedCipher.isID(space)||!SharedCipher.key(circle).equals(circle))throw new IllegalArgumentException();
        this.space=space;this.circle=circle;this.outbox=outbox;this.remote=remote;this.validLease=validLease;
    }
    private void requireLease()throws java.io.IOException {
        if(!validLease.getAsBoolean())throw new java.io.IOException("共同手帐的登录或绑定已变化。");
    }
    private static byte[] packet(DiaryJournalProjection.Row row,boolean deleted){
        return deleted?DiaryModel.object("collection",row.collection,"value",DiaryModel.object("id",row.stable),"deleted",true)
            .toString().getBytes(java.nio.charset.StandardCharsets.UTF_8):row.cleartext();
    }
    private JSONObject operation(DiaryJournalProjection.Row row,int base,boolean deleted)throws Exception {
        String id=DiaryJournalCipher.identity(circle,row.collection,row.stable);
        String cipher=DiaryJournalCipher.seal(circle,space,id,base+1,packet(row,deleted));
        return DiaryModel.object("space",space,"id",id,"base",base,"cipher",cipher,"deleted",deleted);
    }
    void enqueue(DiaryJournalProjection.Row row,int base,boolean deleted)throws Exception {
        requireLease();
        String id=DiaryJournalCipher.identity(circle,row.collection,row.stable);
        JSONObject prior=outbox.operation(id);
        if(prior!=null){
            if(prior.getInt("base")==base&&prior.getBoolean("deleted")==deleted&&
               java.util.Arrays.equals(packet(row,deleted),DiaryJournalCipher.open(circle,space,id,base+1,prior.getString("cipher")).getBytes(java.nio.charset.StandardCharsets.UTF_8)))return;
            throw new java.io.IOException("这一条有还未确认的同步改动。");
        }
        outbox.hold(operation(row,base,deleted));
    }
    void replaceUnaccepted(JSONObject prior,DiaryJournalProjection.Row latest,boolean deleted,int verifiedRemoteVersion)throws Exception {
        requireLease();
        outbox.replaceUnaccepted(prior,latest==null?null:operation(latest,verifiedRemoteVersion,deleted),verifiedRemoteVersion);
    }
    boolean confirm(JSONObject op,JSONObject answer)throws Exception {
        requireLease();
        String id=answer.getString("id");int version=answer.getInt("version");
        boolean receipt=keepAcceptance&&!"media".equals(clearOperation(space,circle,op).getString("collection"));
        return receipt?outbox.retainAcceptance(op,id,version):outbox.acknowledge(op,id,version);
    }
    static JSONObject clearOperation(String space,String circle,JSONObject op)throws Exception {
        return new JSONObject(DiaryJournalCipher.open(circle,space,op.getString("id"),op.getInt("base")+1,op.getString("cipher")));
    }
    static String operationDigest(String space,String circle,JSONObject op)throws Exception {
        if(op.getBoolean("deleted"))return null;
        JSONObject clear=clearOperation(space,circle,op);
        return DiaryJournalDelta.digest(new DiaryJournalProjection.Row(clear.getString("collection"),"",clear.getJSONObject("value")));
    }
    void sendOne(JSONObject exact)throws Exception {
        requireLease();
        JSONObject answer=remote.push(new JSONObject(exact.toString()));
        if(!confirm(exact,answer))throw new java.io.IOException("同步确认不匹配，稍后自动重试。");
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
            if(!java.util.Objects.equals(expected,actual))return null;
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
            sendOne(exact);
            sent++;
        }
        return sent;
    }
}
