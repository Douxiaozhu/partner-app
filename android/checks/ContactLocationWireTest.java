package app.betweenus.diary;
import org.json.JSONObject;
import java.util.UUID;
import java.io.IOException;
public class ContactLocationWireTest {
 static void require(boolean result){if(!result)throw new AssertionError();}
 public static void main(String[] args)throws Exception{
  String scope=UUID.randomUUID().toString(), peer=UUID.randomUUID().toString(), lease=UUID.randomUUID().toString();
  JSONObject[] answer={new JSONObject().put("space",scope).put("now",90_000).put("point",JSONObject.NULL)};
  ContactLocationWire w=new ContactLocationWire(scope,peer,(path,body)->{
      require(path.startsWith("/v6/contact/location/")&&scope.equals(body.getString("space")));return answer[0];
  });
  require(w.peer()==null);
  JSONObject p=new JSONObject().put("sender",peer).put("lease",lease).put("tick",1)
      .put("cipher","test").put("received",89000).put("availableUntil",134000).put("expires",1800000);
  answer[0].put("point",p);
  require(w.peer().remainingMs==44000);
  p.put("sender",UUID.randomUUID().toString());
  try{w.peer();throw new AssertionError("invalid peer accepted");}catch(IOException expected){}
  p.put("sender",peer).put("availableUntil",90000);
  try{w.peer();throw new AssertionError("expired point accepted");}catch(IOException expected){}
  require(ContactLocationWire.validFix(37.9,116.2,5,1000)&&!ContactLocationWire.validFix(100,116.2,5,1000));
  System.out.println("PASS Android contact location wire: null/wrong-sender/expired, monotonic remaining, coordinate bounds");
 }
}
