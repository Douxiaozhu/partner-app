package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

final class DiaryModel {
    static final String FORMAT = "between-us-android-backup";
    static final String IOS_FORMAT = "between-us-local-backup";
    // Only metadata is bounded as a single document; each attachment has its own bound.
    static final int METADATA_LIMIT = 24 * 1024 * 1024;
    static final long BACKUP_LIMIT = 4L * 1024 * 1024 * 1024;
    static final int MAX_IMAGE = 9 * 1024 * 1024;
    static final int ANDROID_BACKUP_VERSION = 3, IOS_BACKUP_VERSION = 5;
    static final long APPLE_EPOCH = 978307200000L;
    static final String[] SECTIONS = {"dates","places","plans","wishes","goals","special","journals","expensesV2","todosV2"};
    final JSONObject root, diary, media;

    DiaryModel() {
        this(makeEmpty());
    }
    private DiaryModel(JSONObject root) {
        this.root = root;
        this.diary = root.optJSONObject("snapshot");
        this.media = root.optJSONObject("media");
    }
    private static JSONObject makeEmpty() {
        JSONObject model = object("format", FORMAT, "version", 1, "snapshot", new JSONObject(), "media", new JSONObject());
        JSONObject data = model.optJSONObject("snapshot");
        put(data, "profile", object("first", "", "second", ""));
        for (String k : SECTIONS) put(data,k,new JSONArray());
        return model;
    }
    static JSONObject object(Object... args) {
        JSONObject j = new JSONObject();
        for (int i = 0; i < args.length; i += 2) put(j, (String)args[i], args[i+1]);
        return j;
    }
    static void put(JSONObject j, String key, Object value) {
        try { if (value == null) j.remove(key); else j.put(key,value); }
        catch (JSONException e) { throw new IllegalArgumentException(e); }
    }
    static String id() { return UUID.randomUUID().toString().toUpperCase(Locale.ROOT); }
    static String str(JSONObject j, String key) { return j == null || j.isNull(key) ? "" : j.optString(key,""); }
    static long time(JSONObject j, String key) { return j == null ? 0 : j.optLong(key,0); }
    static String normalized(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFKD)
            .replaceAll("\\p{M}+", "").replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
    JSONObject profile() { return diary.optJSONObject("profile"); }
    DiaryModel copy() {
        // Keep private staged changes off the committed model.
        try { return new DiaryModel(new JSONObject(root.toString())); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }
    List<JSONObject> list(String key) {
        JSONArray array = diary.optJSONArray(key);
        ArrayList<JSONObject> list = new ArrayList<>();
        if (array != null) for (int i=0; i<array.length(); i++) {
            JSONObject item = array.optJSONObject(i); if (item != null) list.add(item);
        }
        return list;
    }
    List<JSONObject> order(String key, String field, boolean asc) {
        List<JSONObject> items = list(key);
        Comparator<JSONObject> comp = Comparator.comparingLong(x -> time(x,field));
        if (!asc) comp = comp.reversed();
        items.sort(comp.thenComparing(x -> str(x,"id")));
        return items;
    }
    JSONObject get(String key, String id) {
        if (id == null || id.isEmpty()) return null;
        for (JSONObject item : list(key)) if (id.equals(str(item,"id"))) return item;
        return null;
    }
    void save(String key, JSONObject item) {
        if("expensesV2".equals(key) && "约会".equals(str(item,"kind"))) {
            JSONObject linked=get("dates",str(item,"dateID"));
            if(linked!=null) linked.remove("noExpense");
        }
        ArrayList<JSONObject> values = new ArrayList<>(list(key));
        for (int i=0;i<values.size();i++) if (str(values.get(i),"id").equals(str(item,"id"))) {
            values.set(i,item); put(diary,key,new JSONArray(values)); return;
        }
        values.add(item); put(diary,key,new JSONArray(values));
    }
    void remove(String key, String id) {
        List<JSONObject> items = list(key);
        items.removeIf(x -> id.equals(str(x,"id")));
        put(diary,key,new JSONArray(items));
        if ("dates".equals(key)) {
            List<JSONObject> expenses = list("expensesV2");
            expenses.removeIf(x -> id.equals(str(x,"dateID")));
            put(diary,"expensesV2",new JSONArray(expenses));
            for (String group : new String[]{"plans","wishes"}) for (JSONObject x : list(group))
                if (id.equals(str(x,"dateLink"))) x.remove("dateLink");
        }
    }
    void mergePlace(String from, String into) {
        if (from.equals(into) || get("places",from) == null || get("places",into) == null)
            throw new IllegalArgumentException("请选择另一个已有地点。");
        for (String key : new String[]{"dates","plans","wishes"}) for (JSONObject item : list(key))
            if (from.equals(str(item,"place"))) put(item,"place",into);
        remove("places",from);
    }
    int visits(String id) {
        int n = 0; for (JSONObject date : list("dates")) if (id.equals(str(date,"place"))) n++;
        return n;
    }
    int visited() {
        Set<String> values = new HashSet<>();
        for (JSONObject date : list("dates")) if (!str(date,"place").isEmpty()) values.add(str(date,"place"));
        return values.size();
    }
    String placeLabel(String id) {
        JSONObject place = get("places",id);
        if (place == null) return "";
        String name = str(place,"name").trim(), address = str(place,"streetAddress").trim();
        String city = address.isEmpty() || normalized(address).equals(normalized(name)) ? str(place,"city").trim() : address;
        return city.isEmpty() || normalized(city).equals(normalized(name)) ? name : name + " · " + city;
    }
    String resolve(String existing, String name, String city, String address, Double lat, Double lon) {
        return resolve(existing,name,city,address,lat,lon,"其他");
    }
    String resolve(String existing, String name, String city, String address, Double lat, Double lon,String category) {
        if (get("places",existing) != null) return existing;
        if (name.trim().isEmpty()) return "";
        List<JSONObject> same = new ArrayList<>();
        for (JSONObject p : list("places")) if (normalized(name).equals(normalized(str(p,"name"))) &&
            (city.trim().isEmpty() || normalized(city).equals(normalized(str(p,"city"))))) same.add(p);
        if (!address.trim().isEmpty()) {
            for (JSONObject p : same) if (normalized(address).equals(normalized(str(p,"streetAddress")))) return str(p,"id");
        } else if (same.size()==1) return str(same.get(0),"id");
        else if (same.size()>1) throw new IllegalArgumentException("同名地点不止一个，请从已有地点选择或填写地址。");
        String id = id();
        save("places",object("id",id,"name",name.trim(),"city",city.trim(),"streetAddress",address.trim(),"latitude",lat,"longitude",lon,"category",category));
        return id;
    }
    private static final java.util.regex.Pattern CIVIL_DATE=java.util.regex.Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static LocalDate parseStartLocalDate(Object value) {
        if(!(value instanceof String)||!CIVIL_DATE.matcher((String)value).matches())return null;
        try {
            LocalDate date=LocalDate.parse((String)value);
            return date.getYear()>0?date:null;
        }catch(java.time.DateTimeException invalid){return null;}
    }
    LocalDate relationshipStart(ZoneId zone) {
        LocalDate anchored=parseStartLocalDate(profile().opt("startLocalDate"));
        if(anchored!=null)return anchored;
        long legacy=time(profile(),"start");
        return legacy==0?null:Instant.ofEpochMilli(legacy).atZone(zone).toLocalDate();
    }
    void setRelationshipStart(LocalDate value,ZoneId zone) {
        put(profile(),"startLocalDate",value==null?null:value.toString());
        put(profile(),"start",value==null?null:value.atTime(12,0).atZone(zone).toInstant().toEpochMilli());
    }
    long days(long now, ZoneId zone) {
        LocalDate a=relationshipStart(zone);
        if(a==null)return -1;
        LocalDate b=Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        // The relationship's start date is day 1, not day 0.
        return Math.max(0,ChronoUnit.DAYS.between(a,b)+1);
    }
    JSONObject nextPlan(long now) {
        for (JSONObject plan : order("plans","when",true))
            if (time(plan,"when") >= now && !"已完成".equals(str(plan,"state")) && !"已取消".equals(str(plan,"state"))) return plan;
        return null;
    }
    void convert(String planID, long now) {
        JSONObject plan = get("plans",planID);
        if (plan == null || "已取消".equals(str(plan,"state")) || !str(plan,"dateLink").isEmpty())
            throw new IllegalArgumentException("这条计划已转成约会或被取消。");
        if (str(plan,"place").isEmpty()) throw new IllegalArgumentException("请先给计划选择地点。");
        String dateID = id();
        save("dates", object("id",dateID,"title",str(plan,"title"),"when",Math.min(time(plan,"when"),now),
            "place",str(plan,"place"),"calendarActivity",str(plan,"calendarActivity"),"kind","其他","photos",new JSONArray()));
        put(plan,"state","已完成"); put(plan,"dateLink",dateID);
    }
    boolean archived() { return archivedAt()>0; }
    long archivedAt() { return time(diary,"archivedAt"); }
    void enterArchive(long now) {
        if(archived()) throw new IllegalArgumentException("手帐已经封存。");
        if(now<=0) throw new IllegalArgumentException("无法记录封存日期。");
        put(diary,"archivedAt",now);
        useVersion3();
    }
    void useVersion3() { put(root,"version",3); }
    private Set<String> datesWithSpending() {
        Set<String> ids=new java.util.HashSet<>();
        for(JSONObject e:list("expensesV2")) {
            String ref=str(e,"dateID");
            if("约会".equals(str(e,"kind")) && !ref.isEmpty())ids.add(ref);
        }
        return ids;
    }
    private boolean hasDateExpense(JSONObject date, Set<String> linked) {
        return date!=null && (!str(date,"cost").isEmpty() || linked.contains(str(date,"id")));
    }
    boolean hasDateExpense(JSONObject date) { return hasDateExpense(date,datesWithSpending()); }
    static long dateFinish(JSONObject date) {
        long start=time(date,"when"), end=time(date,"dateEnd");
        return end>start?end:start;
    }
    List<JSONObject> pendingDateExpenses(long now) {
        List<JSONObject> pending=new ArrayList<>();
        if(archived())return pending;
        Set<String> spent=datesWithSpending();
        for(JSONObject date:list("dates"))
            if(dateFinish(date)>0 && dateFinish(date)<=now && !date.optBoolean("noExpense")
                && !hasDateExpense(date,spent))pending.add(date);
        pending.sort(Comparator.comparingLong(DiaryModel::dateFinish).reversed().thenComparing(d->str(d,"id")));
        return pending;
    }
    void setDateNoExpense(String id,boolean noExpense,long now) {
        if(archived())throw new IllegalArgumentException("手帐已封存。");
        JSONObject date=get("dates",id);
        if(date==null)throw new IllegalArgumentException("这场约会已不存在。");
        if(!noExpense){date.remove("noExpense");return;}
        if(dateFinish(date)<=0 || dateFinish(date)>now)throw new IllegalArgumentException("约会结束后才能标为无开支。");
        if(hasDateExpense(date))throw new IllegalArgumentException("这场约会已经有开支。");
        put(date,"noExpense",true);useVersion3();
    }
    private boolean hasExpenseReminderShape(JSONObject date) {
        return date!=null && date.optBoolean("expenseReminder") && !date.optBoolean("noExpense") &&
            time(date,"dateEnd")>time(date,"when");
    }
    boolean isExpenseReminderEligible(JSONObject date) {
        return !archived() && hasExpenseReminderShape(date) && !hasDateExpense(date);
    }
    List<JSONObject> expenseReminderQueue(long now) {
        List<JSONObject> eligible=new ArrayList<>();
        if(archived())return eligible;
        Set<String> settled=datesWithSpending();
        for(JSONObject date:list("dates")) if(hasExpenseReminderShape(date)
                && time(date,"dateEnd")>=now-86_400_000L && !hasDateExpense(date,settled)) eligible.add(date);
        eligible.sort(Comparator.comparingLong((JSONObject d)->time(d,"dateEnd")).thenComparing(d->str(d,"id")));
        return eligible;
    }
    Map<String,BigDecimal> totals(String dateID, String kind) {
        Map<String,BigDecimal> total = new TreeMap<>();
        for (JSONObject e : list("expensesV2")) {
            if (dateID != null && !dateID.equals(str(e,"dateID"))) continue;
            if (kind != null && !kind.equals(str(e,"kind"))) continue;
            total.merge(str(e,"currency"),money(str(e,"amount")),BigDecimal::add);
        }
        if (!"送礼".equals(kind)) for (JSONObject event : list("dates")) {
            if (dateID != null && !dateID.equals(str(event,"id"))) continue;
            if (!str(event,"cost").isEmpty()) total.merge(str(event,"currency"),money(str(event,"cost")),BigDecimal::add);
        }
        return total;
    }
    static BigDecimal money(String text) {
        try { return new BigDecimal(text); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }
    private static boolean decimal(String text, boolean positive) {
        try {
            if (!text.matches("[0-9]{1,12}(?:\\.[0-9]{1,6})?")) return false;
            BigDecimal amount = new BigDecimal(text);
            return !positive || amount.signum() > 0;
        } catch (NumberFormatException e) { return false; }
    }
    static JSONArray array(JSONObject x, String key) {
        JSONArray a=x.optJSONArray(key); return a == null ? new JSONArray() : a;
    }
    Set<String> usedMedia() {
        Set<String> ids = new LinkedHashSet<>();
        for (String key : new String[]{"firstPhoto","secondPhoto"}) if (!str(profile(),key).isEmpty()) ids.add(str(profile(),key));
        for (String section : new String[]{"dates","wishes","goals","journals","expensesV2"}) for (JSONObject x : list(section)) {
            JSONArray a = array(x,"photos");
            for (int i=0;i<a.length();i++) ids.add(a.optString(i,""));
        }
        return ids;
    }
    private JSONObject photoOwner(String section,String record) {
        if (!java.util.Arrays.asList("dates","journals","wishes","goals","expensesV2").contains(section))
            throw new IllegalArgumentException("这类记录不支持照片。");
        JSONObject owner=get(section,record);
        if(owner==null || ("expensesV2".equals(section) && !"送礼".equals(str(owner,"kind"))))
            throw new IllegalArgumentException("这条照片记录已不存在。");
        return owner;
    }
    void addPhotos(String section,String record,List<String> images) {
        JSONObject owner=photoOwner(section,record);
        JSONArray photos=array(owner,"photos");
        int max="expensesV2".equals(section)?12:32;
        if(photos.length()+images.size()>max)
            throw new LocalCopy.Message("单条记录最多 %1$d 张照片。",max);
        Set<String> unique=new HashSet<>();
        for(int i=0;i<photos.length();i++)unique.add(photos.optString(i));
        for(String image:images) {
            if(image==null || !mediaID(image))throw new IllegalArgumentException("照片编号无效。");
            if(!unique.add(image))throw new IllegalArgumentException("这张照片已添加。");
        }
        for(String image:images) {
            put(media,image,image);
            photos.put(image);
        }
        if(!images.isEmpty()) {
            put(owner,"photos",photos);
            useGiftMediaVersion(section);
        }
    }
    private void useGiftMediaVersion(String section) {
        if("expensesV2".equals(section) && root.optInt("version",1)<2)put(root,"version",2);
    }
    void removePhoto(String section,String record,String photo) {
        JSONObject owner=photoOwner(section,record);
        JSONArray kept=new JSONArray(), photos=array(owner,"photos");
        for(int i=0;i<photos.length();i++)if(!photo.equals(photos.optString(i)))kept.put(photos.optString(i));
        put(owner,"photos",kept);
        if("dates".equals(section) && owner.optJSONArray("photoAdded")!=null) {
            JSONArray old=array(owner,"photoAdded"), tags=new JSONArray();
            for(int i=0;i+1<old.length();i+=2)if(!photo.equals(old.optString(i))) {
                tags.put(old.opt(i));tags.put(old.opt(i+1));
            }
            put(owner,"photoAdded",tags);
        }
    }
    // Legacy in-memory model helper for existing compatibility fixtures, not used in the app.
    void addGiftPhotos(String giftID,List<String> base64) {
        JSONObject gift=photoOwner("expensesV2",giftID);
        JSONArray photos=array(gift,"photos");
        if(photos.length()+base64.size()>12)throw new IllegalArgumentException("一条礼物记录最多 12 张照片。");
        for(String image:base64){String key=id();put(media,key,image);photos.put(key);}
        if(!base64.isEmpty()){put(gift,"photos",photos);useGiftMediaVersion("expensesV2");}
    }
    void removeGiftPhoto(String giftID,String photo){removePhoto("expensesV2",giftID,photo);}
    private static final java.util.regex.Pattern MEDIA_ID=java.util.regex.Pattern.compile(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    static boolean mediaID(String id){return id!=null && MEDIA_ID.matcher(id).matches();}
    static String canonicalMediaID(String id) {
        if(!mediaID(id))throw new IllegalArgumentException("照片编号无效。");
        return id.toUpperCase(Locale.ROOT);
    }
    void replaceMedia(Map<String,String> replacement) {
        for(String key:new String[]{"firstPhoto","secondPhoto"}) {
            String old=str(profile(),key);
            if(!old.isEmpty())put(profile(),key,replacement.get(old));
        }
        for(String section:new String[]{"dates","wishes","goals","journals","expensesV2"})
            for(JSONObject entry:list(section))if(entry.has("photos")){
                JSONArray old=array(entry,"photos"), photos=new JSONArray();
                for(int i=0;i<old.length();i++)photos.put(replacement.get(old.optString(i)));
                put(entry,"photos",photos);
            }
        List<String> oldKeys=new ArrayList<>();
        media.keys().forEachRemaining(oldKeys::add);
        for(String key:oldKeys)media.remove(key);
        for(String key:replacement.values())put(media,key,key);
    }
    void validateReferences() {
        prune(); validate(false);
        for(String key:usedMedia())if(!mediaID(key)||!key.equals(str(media,key)))
            throw new IllegalArgumentException("本地照片编号无效。");
    }
    void prune() {
        Set<String> used = usedMedia();
        List<String> remove = new ArrayList<>();
        media.keys().forEachRemaining(x -> { if (!used.contains(x)) remove.add(x); });
        for (String x : remove) media.remove(x);
    }
    static DiaryModel read(String input) throws JSONException {
        return readModel(new JSONObject(input),true,true);
    }
    static DiaryModel readModel(JSONObject original,boolean images) throws JSONException {
        return readModel(original,images,false);
    }
    static DiaryModel readModel(JSONObject original,boolean images,boolean portable) throws JSONException {
        String format = str(original,"format");
        Object rawVersion=original.opt("version");
        int version = original.optInt("version");
        boolean apple=IOS_FORMAT.equals(format);
        if (!(rawVersion instanceof Number) || ((Number)rawVersion).doubleValue()!=version || version<1
                || !((FORMAT.equals(format) && version<=ANDROID_BACKUP_VERSION) || (apple && version<=IOS_BACKUP_VERSION)))
            throw new IllegalArgumentException("不支持这种备份格式或版本。");
        JSONObject data = original.optJSONObject("snapshot"), image = original.optJSONObject("media");
        if (data==null || image==null || data.optJSONObject("profile")==null)
            throw new IllegalArgumentException("备份缺少记录或照片数据。");
        for (String key : SECTIONS) {
            if (!data.has(key) || data.isNull(key)) put(data,key,new JSONArray());
            else if (data.optJSONArray(key)==null) throw new IllegalArgumentException("备份记录格式不正确。");
        }
        DiaryModel result = new DiaryModel(original);
        if (apple) {
            JSONObject profile=data.optJSONObject("profile");
            copyTimeAlias(profile,"archivedAt",data,"archivedAt");
            changeDates(profile,"start");
            changeDates(data,"archivedAt");
            for (String key : SECTIONS) for (JSONObject row : result.list(key)) {
                switch(key) {
                    case "dates":
                        copyTimeAlias(row,"endsAt",row,"dateEnd");
                        changeDates(row,"when","dateEnd"); convertPhotoDates(row); break;
                    case "plans": changeDates(row,"when"); break;
                    case "goals": changeDates(row,"deadline","completedAt"); break;
                    case "special": changeDates(row,"date"); break;
                    case "expensesV2": changeDates(row,"date"); break;
                    case "journals": changeDates(row,"when","unlock"); break;
                    case "todosV2": changeDates(row,"created","due"); break;
                    default: break;
                }
            }
            put(original,"created",null); put(original,"format",FORMAT);
            // Apple versions 4 and 5 carry the same portable record shapes as Android v3.
            // Older fixture versions keep their native feature gate before validation.
            if(version>ANDROID_BACKUP_VERSION)put(original,"version",ANDROID_BACKUP_VERSION);
        }
        result.normalizePortableFields();
        if(portable)result.normalizeMediaIdentifiers();
        result.validate(images);
        if(portable)result.validateBackupMedia();
        return result;
    }
    private static void copyTimeAlias(JSONObject from,String key,JSONObject to,String dest) {
        if(!from.has(key))return;
        Object value=from.remove(key);
        if(value==null || value==JSONObject.NULL)return;
        Object other=to.opt(dest);
        if(!(value instanceof Number) || (other!=null && other!=JSONObject.NULL &&
                (!(other instanceof Number) || epochMillis(value)!=epochMillis(other))))
            throw new IllegalArgumentException("备份中的日期字段冲突。");
        put(to,dest,value);
    }
    private static long epochMillis(Object value) {
        if(!(value instanceof Number))throw new IllegalArgumentException("备份日期格式无效。");
        double seconds=((Number)value).doubleValue();
        if(!Double.isFinite(seconds) || Math.abs(seconds)>10_000_000_000d)
            throw new IllegalArgumentException("备份日期超出范围。");
        return Math.round(seconds*1000d+APPLE_EPOCH);
    }
    private static void changeDates(JSONObject row, String... keys) {
        for(String key:keys)if(row.has(key) && !row.isNull(key))put(row,key,epochMillis(row.opt(key)));
    }
    private static void convertPhotoDates(JSONObject row) {
        if(!row.has("photoAdded") || row.isNull("photoAdded"))return;
        JSONArray values=row.optJSONArray("photoAdded");
        if(values==null || values.length()%2!=0)throw new IllegalArgumentException("照片日期记录无效。");
        JSONArray result=new JSONArray();Set<String> used=new HashSet<>();
        for(int i=0;i<values.length();i+=2){
            String key=canonicalMediaID(values.optString(i));
            if(!used.add(key))throw new IllegalArgumentException("照片日期重复。");
            result.put(key);result.put(epochMillis(values.opt(i+1)));
        }
        put(row,"photoAdded",result);
    }
    void normalizePortableFields() {
        profile().remove("locked");
        for(JSONObject plan:list("plans"))plan.remove("calendarLink");
        for(JSONObject row:list("special")) {
            Object notify=row.opt("notify"), reminder=row.opt("remind");
            if(notify!=null && notify!=JSONObject.NULL && !(notify instanceof Boolean)
                    || reminder!=null && reminder!=JSONObject.NULL && !(reminder instanceof Boolean))
                throw new IllegalArgumentException("备份中的纪念日提醒设置无效。");
            if(notify instanceof Boolean && reminder instanceof Boolean && !notify.equals(reminder))
                throw new IllegalArgumentException("备份中的纪念日提醒设置冲突。");
            put(row,"notify",notify instanceof Boolean?notify:reminder instanceof Boolean?reminder:null);
            row.remove("remind");
        }
        for(JSONObject row:list("expensesV2"))normalizeAmount(row,"amount",true);
        for(JSONObject row:list("dates"))normalizeAmount(row,"cost",false);
    }
    private static void normalizeAmount(JSONObject row,String key,boolean positive) {
        Object value=row.opt(key);
        if(value==null || value==JSONObject.NULL)return;
        try {
            if(!(value instanceof Number || value instanceof String) || value.toString().length()>64)
                throw new NumberFormatException();
            if(value instanceof String && !decimal((String)value,positive))
                throw new NumberFormatException();
            BigDecimal amount=new BigDecimal(value.toString()).stripTrailingZeros();
            if(amount.scale()>6 || (long)amount.precision()-amount.scale()>12 || amount.signum()<0
                    || (positive && amount.signum()==0))throw new NumberFormatException();
            put(row,key,amount.toPlainString());
        }catch(NumberFormatException | ArithmeticException invalid){
            throw new IllegalArgumentException("备份金额无效。");
        }
    }
    private void normalizeMediaIdentifiers() {
        Map<String,Object> canonical=new java.util.LinkedHashMap<>();
        for(java.util.Iterator<String> keys=media.keys();keys.hasNext();){
            String old=keys.next(), key=canonicalMediaID(old);
            if(canonical.put(key,media.opt(old))!=null)throw new IllegalArgumentException("备份照片编号重复。");
        }
        List<String> oldKeys=new ArrayList<>();media.keys().forEachRemaining(oldKeys::add);
        for(String old:oldKeys)media.remove(old);
        for(Map.Entry<String,Object> entry:canonical.entrySet())put(media,entry.getKey(),entry.getValue());
        for(String key:new String[]{"firstPhoto","secondPhoto"})if(!profile().isNull(key))
            put(profile(),key,canonicalMediaID(str(profile(),key)));
        for(String section:new String[]{"dates","wishes","goals","journals","expensesV2"})for(JSONObject row:list(section)) {
            JSONArray old=row.optJSONArray("photos");
            if(old==null)continue; // Structural validation still rejects incorrectly typed photo lists.
            JSONArray normalized=new JSONArray();
            for(int i=0;i<old.length();i++)normalized.put(canonicalMediaID(old.optString(i)));
            put(row,"photos",normalized);
        }
    }
    void validateBackupMedia() {
        Set<String> canonical=new HashSet<>();
        for(java.util.Iterator<String> keys=media.keys();keys.hasNext();)
            if(!canonical.add(canonicalMediaID(keys.next())))throw new IllegalArgumentException("备份照片编号重复。");
        if(media.length()!=usedMedia().size())throw new IllegalArgumentException("备份照片与记录引用不匹配。");
    }
    void validate(boolean images) {
        if(!profile().isNull("startLocalDate")&&parseStartLocalDate(profile().opt("startLocalDate"))==null)
            throw new IllegalArgumentException("恋爱开始日期格式无效。");
        if(diary.has("archivedAt") && (!(diary.opt("archivedAt") instanceof Number) || archivedAt()<=0 || root.optInt("version")<3))
            throw new IllegalArgumentException("备份中的封存状态无效。");
        Set<String> spent=datesWithSpending();
        for(JSONObject date:list("dates")) {
            if(!date.isNull("noExpense") && (!(date.opt("noExpense") instanceof Boolean)
                    || root.optInt("version")<3 || (date.optBoolean("noExpense") && hasDateExpense(date,spent))))
                throw new IllegalArgumentException("约会开支状态无效。");
            if(!date.isNull("dateEnd") && (!(date.opt("dateEnd") instanceof Number)
                    || time(date,"dateEnd")<=time(date,"when") || root.optInt("version")<3))
                throw new IllegalArgumentException("约会结束时间必须晚于开始时间。");
            if(!date.isNull("expenseReminder") && (!(date.opt("expenseReminder") instanceof Boolean)
                    || (date.optBoolean("expenseReminder") && date.isNull("dateEnd"))))
                throw new IllegalArgumentException("约会开支提醒设置无效。");
        }
        Map<String,Set<String>> known=new java.util.HashMap<>();
        for (String section : SECTIONS) {
            JSONArray a = diary.optJSONArray(section);
            if (a == null || a.length()>30000 || list(section).size()!=a.length())
                throw new IllegalArgumentException("手帐记录格式无效。");
            Set<String> ids = new HashSet<>();
            for (JSONObject e:list(section)) if (str(e,"id").isEmpty() || !ids.add(str(e,"id")))
                throw new IllegalArgumentException("备份有无效或重复的记录编号。");
            known.put(section,ids);
        }
        for (JSONObject place : list("places")) if (str(place,"name").trim().isEmpty())
            throw new IllegalArgumentException("地点名称不能为空。");
        for (String key : new String[]{"dates","plans","wishes"}) for (JSONObject e:list(key)) {
            String p=str(e,"place"), d=str(e,"dateLink");
            if ((!p.isEmpty() && !known.get("places").contains(p)) || ("dates".equals(key) && p.isEmpty()) ||
                    (!d.isEmpty() && !known.get("dates").contains(d))) throw new IllegalArgumentException("存在缺少目标的关联。");
            if ("dates".equals(key) && !str(e,"cost").isEmpty() &&
                    (!decimal(str(e,"cost"),false) || !str(e,"currency").matches("[A-Z]{3}")))
                throw new IllegalArgumentException("旧版约会金额无效。");
        }
        for (String key:new String[]{"dates","plans","goals","special","journals","expensesV2","todosV2"})
            for (JSONObject x:list(key)) if (str(x,"title").trim().isEmpty()) throw new IllegalArgumentException("有一条记录没有标题。");
        for (JSONObject e:list("expensesV2")) {
            String kind=str(e,"kind"), d=str(e,"dateID");
            if (!decimal(str(e,"amount"),true) || !str(e,"currency").matches("[A-Z]{3}") ||
                !("送礼".equals(kind) && d.isEmpty() || "约会".equals(kind) && known.get("dates").contains(d)))
                throw new IllegalArgumentException("支出金额、币种或关联无效。");
            if(!e.isNull("photos") && !(e.opt("photos") instanceof JSONArray))
                throw new IllegalArgumentException("礼物的照片列表无效。");
            if(array(e,"photos").length()>0 && (!"送礼".equals(kind) || array(e,"photos").length()>12 || root.optInt("version")<2))
                throw new IllegalArgumentException("礼物的照片列表无效。");
        }
        for (String section:new String[]{"dates","wishes","goals","journals","expensesV2"}) for(JSONObject e:list(section)) {
            if(e.has("photos") && !e.isNull("photos") && !(e.opt("photos") instanceof JSONArray))
                throw new IllegalArgumentException("照片列表无效。");
            JSONArray photos=array(e,"photos");
            Set<String> unique=new HashSet<>();
            for(int i=0;i<photos.length();i++)if(!(photos.opt(i) instanceof String)
                    || photos.optString(i).isEmpty() || !unique.add(photos.optString(i)))
                throw new IllegalArgumentException("照片编号缺失或重复。");
        }
        for (String key:usedMedia()) {
            String value=str(media,key);
            if (value.isEmpty()) throw new IllegalArgumentException("备份缺少引用的照片。");
            if (images) {
                byte[] raw;
                try { raw=Base64.getDecoder().decode(value); }
                catch (IllegalArgumentException e) { throw new IllegalArgumentException("照片编码损坏。"); }
                if (raw.length<4 || raw.length>MAX_IMAGE || raw[0]!=(byte)0xff || raw[1]!=(byte)0xd8)
                    throw new IllegalArgumentException("备份中有不受支持的照片。");
            }
        }
    }
}

