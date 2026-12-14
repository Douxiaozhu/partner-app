package app.betweenus.diary;

import java.nio.file.Files;
import java.nio.file.Paths;

public final class LocalizationErrorsTest {
    public static void main(String[] args)throws Exception{
        LocalCopy.install(Files.readAllBytes(Paths.get("app/src/main/res/raw/partner_copy.json")));
        String fallback="操作未完成，请重试。";
        for(String locale:LocalCopy.IDS){
            String key="无法读取待同步记录。";
            check(LocalCopy.presentError(locale,new java.io.IOException(key),fallback),LocalCopy.text(locale,key));
            check(LocalCopy.presentError(locale,new java.io.IOException("/data/private.txt secret-record"),fallback),LocalCopy.text(locale,fallback));
            check(LocalCopy.presentError(locale,new LocalCopy.Message("单条记录最多 %1$d 张照片。",12),fallback),
                LocalCopy.format(locale,"单条记录最多 %1$d 张照片。",12));
            check(SyncPilot.explain(locale,new SyncPilot.Problem(403,"unexpected_response","Cloudflare 错误 1010 · Ray private-ref")),
                LocalCopy.format(locale,"Cloudflare 错误 %1$s（HTTP %2$d）。","1010",403));
            check(SyncPilot.explain(locale,new SyncPilot.Problem(500,"internal_details","secret")),
                LocalCopy.format(locale,"同步服务未接受操作（HTTP %1$d）。",500));
            check(SyncPilot.explain(locale,new SyncPilot.Problem(401,"login_required")),
                LocalCopy.text(locale,"登录已失效，请重新登录。"));
        }
        System.out.println("PASS 30 Android localized errors: catalog keys, opaque fallback, numeric formats, and provider diagnostics");
    }
    private static void check(String actual,String expected){
        if(!actual.equals(expected)||actual.contains("private-ref")||actual.contains("secret"))throw new AssertionError(actual);
    }
}
