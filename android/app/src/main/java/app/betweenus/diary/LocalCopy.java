package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONObject;

/** Local APK copy dictionaries. No network and no translation of persisted records. */
final class LocalCopy {
    static final String[] IDS={"zh-Hans","zh-Hant","en","ja","ko"};
    static final String[] LABELS={"简体中文","繁體中文","English","日本語","한국어"};
    private static volatile JSONObject catalog=new JSONObject();
    private LocalCopy(){}
    static void install(byte[] bytes) throws Exception {
        catalog=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
    }
    static boolean supported(String language){
        for(String id:IDS)if(id.equals(language))return true;
        return false;
    }
    static Locale locale(String language) {
        return Locale.forLanguageTag(supported(language)?language:IDS[0]);
    }
    static String text(String language,String key){
        if(key==null)return "";
        JSONObject table=catalog.optJSONObject(language);
        return table==null?key:table.optString(key,key);
    }
    static String format(String language,String key,Object...args){
        return String.format(locale(language),text(language,key),args);
    }
}
