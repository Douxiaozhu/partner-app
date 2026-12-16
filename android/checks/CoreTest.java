package app.betweenus.diary;

import java.math.BigDecimal;
import java.time.ZoneId;
import org.json.JSONArray;
import org.json.JSONObject;

import static app.betweenus.diary.DiaryModel.*;

public final class CoreTest {
    private static int count=0;
    private static void check(boolean ok,String label) {
        if (!ok) throw new AssertionError(label);
        System.out.println("PASS "+(++count)+": "+label);
    }
    public static void main(String[] args) throws Exception {
        DiaryModel d=new DiaryModel();
        long base=1709164800000L;
        put(d.profile(),"start",base);
        check(d.days(base+172800000L,ZoneId.of("UTC"))==3,"inclusive civil day count across leap day");
        String a=d.resolve("","  Café ","上海","",null,null);
        check(a.equals(d.resolve("","CAFE","上海","",null,null)),"normalized fallback place match");
        String b=d.resolve("","Cafe","上海","外滩二号",31.23,121.45);
        check(!a.equals(b),"same chain, distinct address");
        JSONObject visit=object("id",id(),"title","下午茶","when",base,"place",a,"kind","吃饭","calendarActivity","喝茶","story","私人日记");
        JSONObject again=object("id",id(),"title","看展览","when",base+3600000,"place",a,"cost",12,"currency","CNY");
        d.save("dates",visit);d.save("dates",again);
        check(d.visits(a)==2 && d.visited()==1,"two same-day dates, one place");
        JSONObject plan=object("id",id(),"title","约会计划","when",base+7200000,"place",b,"state","待安排","calendarActivity","一起看展");
        d.save("plans",plan);
        check(!str(d.nextPlan(base),"id").isEmpty(),"select next active plan");
        d.convert(str(plan,"id"),base+7200000);
        check(d.list("dates").size()==3 && "已完成".equals(str(plan,"state")),"convert plan and retain reference");
        boolean duplicate=false;try{d.convert(str(plan,"id"),base+7200000);}catch(IllegalArgumentException e){duplicate=true;}
        check(duplicate,"duplicate conversion rejected");
        JSONObject expense=object("id",id(),"title","车费","kind","约会","dateID",str(visit,"id"),"amount","8.20","currency","CNY","date",base);
        JSONObject gift=object("id",id(),"title","礼物","kind","送礼","amount","5","currency","USD","date",base);
        d.save("expensesV2",expense);d.save("expensesV2",gift);
        check(d.totals(null,null).get("CNY").compareTo(new BigDecimal("20.20"))==0
                && d.totals(null,"送礼").get("USD").intValue()==5,"legacy expense plus new lines, separate currencies");
        d.save("todosV2",object("id",id(),"title","订餐","created",base,"due",base+86400000,"notify",true,"done",false));
        d.mergePlace(b,a);
        check(d.visited()==1 && d.visits(a)==3,"merge rewires visits and plan");
        check(d.placeLabel(a).contains("上海"),"calendar has the saved location label");
        d.validate(true);
        DiaryModel copy=DiaryModel.read(d.root.toString());
        check(copy.list("todosV2").size()==1 && copy.list("expensesV2").size()==2,"native backup round trip");
        copy.remove("dates",str(visit,"id"));
        check(copy.list("expensesV2").size()==1&&d.list("expensesV2").size()==2,"delete cascades only its expenses and preserves original copy");
        JSONObject ip=object("id",id(),"name","旧地点","city","北京");
        JSONObject ie=object("id",id(),"title","旧约会","place",str(ip,"id"),"when",733017600.0,"photos",new JSONArray());
        JSONObject it=object("id",id(),"title","测试待办","created",733017600.0);
        JSONObject ios=object("format",IOS_FORMAT,"version",3,"snapshot",object("profile",object("first","测试","start",733017600.0),
                  "dates",new JSONArray().put(ie),"places",new JSONArray().put(ip),"todosV2",new JSONArray().put(it)),"media",new JSONObject());
        DiaryModel migrated=DiaryModel.read(ios.toString());
        check(time(migrated.profile(),"start")==APPLE_EPOCH+733017600000L &&
                time(migrated.list("todosV2").get(0),"created")==APPLE_EPOCH+733017600000L,"iOS dates convert Apple epoch exactly once");
        check(migrated.list("dates").size()==1&&migrated.list("expensesV2").isEmpty(),"iOS snapshot preserves date and defaults missing sections");
        put(ie,"place","missing");
        boolean rejected=false;try{DiaryModel.read(ios.toString());}catch(IllegalArgumentException ex){rejected=true;}
        check(rejected,"reject broken iOS record links before replace");
        put(ie,"place",str(ip,"id"));put(ie,"photos",new JSONArray().put(id()));
        rejected=false;try{DiaryModel.read(ios.toString());}catch(IllegalArgumentException ex){rejected=true;}
        check(rejected,"missing photos invalidate backup");
    }
}

