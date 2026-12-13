package app.betweenus.diary;

public final class SharedCipherTest {
    public static void main(String[] args)throws Exception{
        String space="08437aeb-c52a-4bce-b940-0139365d8df5", id="b1117deb-2e57-41e8-aa56-87c4d147f9b1", k=SharedCipher.newKey();
        String plain="{\"title\":\"双端共享 🔐\",\"day\":\"2026-12-11\"}";
        String box=SharedCipher.seal(space,id,k,plain);
        if(!SharedCipher.open(space,id,k,box).equals(plain))throw new AssertionError("UTF-8 round trip");
        if(box.equals(SharedCipher.seal(space,id,k,plain)))throw new AssertionError("Nonce reuse");
        try{SharedCipher.open(space,id,SharedCipher.newKey(),box);throw new AssertionError("wrong key");}
        catch(javax.crypto.AEADBadTagException ok){}
        try{SharedCipher.open(space,"b1117deb-2e57-41e8-aa56-87c4d147f9b2",k,box);throw new AssertionError("wrong record");}
        catch(javax.crypto.AEADBadTagException ok){}
        String invite=SharedCipher.newKey(),b=SharedCipher.bundle(space,invite,k);
        String[] parts=SharedCipher.invite(b);
        if(!space.equals(parts[0])||!invite.equals(parts[1])||!k.equals(parts[2]))throw new AssertionError("bundle");
        if(!"some_name".equals(SharedCipher.username(" Some_Name ")))throw new AssertionError("normalization");
        // Deterministic node:crypto AES-256-GCM interoperability vector.
        String vector="QUJDREVGR0hJSktMP8OXJ83UUdGQdN_BxuKOCavGaZm7KwjzSxo1-A";
        if(vector!=null && !SharedCipher.open(space,id,"000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",vector).equals("固定测试"))
            throw new AssertionError("Node AES-GCM vector mismatch");
        System.out.println("PASS: shared AES-GCM correctness, isolation, and invite format");
    }
}
