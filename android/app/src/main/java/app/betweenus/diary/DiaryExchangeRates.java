package app.betweenus.diary;

import java.io.*;
import java.math.BigDecimal;
import java.math.MathContext;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Public reference rates only. No diary metadata is passed to the transport. */
final class DiaryExchangeRates {
    static final String[] CODES={"CNY","USD","HKD","JPY","KRW","EUR","GBP","CAD","AUD","SGD","CHF","NZD","THB","SEK"};
    private static final int MAX_CSV=512_000;
    static boolean supported(String code){return Arrays.asList(CODES).contains(code);}
    private static LocalDate day(String text){
        try{return text!=null&&text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")?LocalDate.parse(text):null;}
        catch(java.time.DateTimeException invalid){return null;}
    }
    static final class Quote {
        final String from,to,requested,observed;
        final BigDecimal rate;
        Quote(String from,String to,String requested,String observed,BigDecimal rate){
            this.from=from;this.to=to;this.requested=requested;this.observed=observed;this.rate=rate;
        }
        boolean valid(){
            LocalDate req=day(requested),obs=day(observed);
            return from!=null&&from.matches("[A-Z]{3}")&&to!=null&&to.matches("[A-Z]{3}")&&!from.equals(to)&&
                req!=null&&obs!=null&&!obs.isAfter(req)&&!obs.isBefore(req.minusDays(14))&&rate!=null&&rate.signum()>0&&
                rate.precision()<=45&&rate.scale()>=-12&&rate.scale()<=45;
        }
        boolean matches(String currency,String base,String requestDay){
            return valid()&&from.equals(currency)&&to.equals(base)&&requested.equals(requestDay);
        }
        boolean provisional(LocalDate today){
            LocalDate requestedDay=day(requested);
            return requestedDay!=null&&observed.compareTo(requested)<0&&!requestedDay.isAfter(today)&&!requestedDay.isBefore(today.minusDays(1));
        }
        String stored(){return observed+"|"+rate.toPlainString();}
        static Quote parseStored(String from,String to,String requested,String encoded){
            if(encoded==null||encoded.length()>110)return null;
            String[] parts=encoded.split("\\|",-1);
            return parts.length==2?make(from,to,requested,parts[0],parts[1]):null;
        }
        static Quote imported(JSONObject json){
            if(json==null)return null;
            return make(json.optString("from"),json.optString("to"),json.optString("requested"),json.optString("observed"),json.optString("rate"));
        }
        private static Quote make(String from,String to,String requested,String observed,String value){
            try{
                if(value.length()>85)return null;
                Quote q=new Quote(from,to,requested,observed,new BigDecimal(value));return q.valid()?q:null;
            }catch(NumberFormatException error){return null;}
        }
    }
    static final class Line{
        final BigDecimal amount;
        final String currency,date;
        final Quote saved;
        Line(JSONObject row,boolean legacy,ZoneId clock){
            amount=DiaryModel.money(DiaryModel.str(row,legacy?"cost":"amount"));
            currency=DiaryModel.str(row,"currency");
            String recorded=DiaryModel.str(row,legacy?"legacyExpenseDay":"fxDay");
            long instant=DiaryModel.time(row,legacy?"when":"date");
            String fallback=instant>0?Instant.ofEpochMilli(instant).atZone(clock).toLocalDate().toString():"";
            date=day(recorded)!=null?recorded:fallback;
            saved=Quote.imported(row.optJSONObject(legacy?"legacyExchange":"exchange"));
        }
    }
    interface RateSource{Quote quote(String currency,String base,String day);}
    static final class Total{
        final BigDecimal amount;final int included,missing;
        Total(BigDecimal amount,int included,int missing){this.amount=amount;this.included=included;this.missing=missing;}
    }
    static List<Line> lines(DiaryModel source,String kind,ZoneId clock){
        List<Line> result=new ArrayList<>();
        for(JSONObject row:source.list("expensesV2"))
            if(kind.equals(DiaryModel.str(row,"kind")))result.add(new Line(row,false,clock));
        if("约会".equals(kind))for(JSONObject row:source.list("dates"))
            if(!DiaryModel.str(row,"cost").isEmpty())result.add(new Line(row,true,clock));
        return result;
    }
    static String key(String from,String to,String day){return from+"/"+to+"/"+day;}
    static Quote best(Line row,String base,RateSource rates){
        Quote stored=row.saved;
        if(stored!=null&&!stored.matches(row.currency,base,row.date))stored=null;
        Quote fetched=rates.quote(row.currency,base,row.date);
        if(fetched!=null&&fetched.matches(row.currency,base,row.date)&&
            (stored==null||fetched.observed.compareTo(stored.observed)>0))return fetched;
        return stored;
    }
    static Total sum(List<Line> lines,String base,RateSource rates){
        BigDecimal value=BigDecimal.ZERO;int included=0,missing=0;
        for(Line row:lines){
            if(base.equals(row.currency)){value=value.add(row.amount);included++;}
            else{
                Quote q=best(row,base,rates);
                if(q==null)missing++;
                else{value=value.add(row.amount.multiply(q.rate,MathContext.DECIMAL128));included++;}
            }
        }
        return new Total(value,included,missing);
    }
    static List<Line> pending(List<Line> lines,String base,RateSource rates,LocalDate today){
        LinkedHashMap<String,Line> requests=new LinkedHashMap<>();
        for(Line row:lines){
            if(!supported(row.currency)||!supported(base)||row.currency.equals(base)||day(row.date)==null)continue;
            Quote quote=best(row,base,rates);
            if(quote==null||quote.provisional(today))requests.putIfAbsent(key(row.currency,base,row.date),row);
        }
        return new ArrayList<>(requests.values());
    }
    private static List<List<String>> csv(String source){
        List<List<String>> table=new ArrayList<>();
        StringBuilder field=new StringBuilder();List<String> row=new ArrayList<>();
        boolean quoted=false;
        for(int i=0;i<source.length();i++){
            char c=source.charAt(i);
            if(c=='"'){
                if(quoted&&i+1<source.length()&&source.charAt(i+1)=='"'){field.append(c);i++;}
                else quoted=!quoted;
            }else if(c==','&&!quoted){row.add(field.toString());field.setLength(0);}
            else if((c=='\n'||c=='\r')&&!quoted){
                row.add(field.toString());table.add(row);row=new ArrayList<>();field.setLength(0);
                if(c=='\r'&&i+1<source.length()&&source.charAt(i+1)=='\n')i++;
            }else field.append(c);
        }
        if(quoted)return Collections.emptyList();
        if(field.length()>0||!row.isEmpty()){row.add(field.toString());table.add(row);}
        return table;
    }
    static Quote extract(String source,String from,String to,String requested){
        LocalDate request=day(requested);
        if(source==null||source.length()>MAX_CSV||request==null||!supported(from)||!supported(to)||from.equals(to))return null;
        List<List<String>> table=csv(source);
        if(table.isEmpty())return null;
        List<String> hdr=table.get(0);if(!hdr.isEmpty())hdr.set(0,hdr.get(0).replace("\uFEFF",""));
        int code=hdr.indexOf("CURRENCY"),time=hdr.indexOf("TIME_PERIOD"),value=hdr.indexOf("OBS_VALUE");
        if(code<0||time<0||value<0)return null;
        TreeMap<LocalDate,Map<String,BigDecimal>> observed=new TreeMap<>(Collections.reverseOrder());
        for(List<String> row:table.subList(1,table.size())){
            if(row.size()<=Math.max(code,Math.max(time,value)))continue;
            String curr=row.get(code).trim();
            LocalDate day=day(row.get(time).trim());
            String sample=row.get(value).trim();
            if((!curr.equals(from)&&!curr.equals(to))||day==null||day.isAfter(request)||day.isBefore(request.minusDays(14))||sample.length()>64)continue;
            try{
                BigDecimal raw=new BigDecimal(sample);
                if(raw.signum()>0&&raw.precision()<=25&&raw.scale()>=-12&&raw.scale()<=25){
                    Map<String,BigDecimal> items=observed.computeIfAbsent(day,d->new HashMap<>());
                    BigDecimal former=items.putIfAbsent(curr,raw);
                    if(former!=null&&former.compareTo(raw)!=0)return null;
                }
            }catch(NumberFormatException ignored){}
        }
        for(Map.Entry<LocalDate,Map<String,BigDecimal>> entry:observed.entrySet()){
            BigDecimal a="EUR".equals(from)?BigDecimal.ONE:entry.getValue().get(from);
            BigDecimal b="EUR".equals(to)?BigDecimal.ONE:entry.getValue().get(to);
            if(a==null||b==null)continue;
            Quote q=new Quote(from,to,requested,entry.getKey().toString(),b.divide(a,MathContext.DECIMAL128));
            if(q.valid())return q;
        }
        return null;
    }
    static Quote fetch(String from,String to,String requested)throws IOException{
        LocalDate request=day(requested);
        if(request==null||!supported(from)||!supported(to)||from.equals(to))throw new IOException("invalid rate lookup");
        TreeSet<String> currencies=new TreeSet<>(Arrays.asList(from,to));currencies.remove("EUR");
        URL url=new URL("https://data-api.ecb.europa.eu/service/data/EXR/D."+String.join("+",currencies)
            +".EUR.SP00.A?startPeriod="+request.minusDays(14)+"&endPeriod="+requested+"&format=csvdata&detail=dataonly");
        HttpsURLConnection connection=(HttpsURLConnection)url.openConnection();
        connection.setConnectTimeout(7000);connection.setReadTimeout(7000);connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept","text/csv");
        try{
            if(connection.getResponseCode()!=200)throw new IOException("reference rate unavailable");
            try(InputStream in=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] block=new byte[8192];int read;
                while((read=in.read(block))!=-1){
                    if(out.size()+read>MAX_CSV||Thread.currentThread().isInterrupted())throw new IOException("reference response interrupted");
                    out.write(block,0,read);
                }
                Quote q=extract(new String(out.toByteArray(),StandardCharsets.UTF_8),from,to,requested);
                if(q==null)throw new IOException("reference rate unavailable");
                return q;
            }
        }finally{connection.disconnect();}
    }
}
