package app.betweenus.diary;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.json.JSONObject;
public final class DiaryExchangeRatesTest{
    static int checks;
    static void check(boolean value){if(!value)throw new AssertionError("exchange check "+(checks+1));checks++;}
    public static void main(String[] args)throws Exception{
        String csv="\uFEFFCURRENCY,TIME_PERIOD,OBS_VALUE,TITLE\r\nUSD,2026-03-20,1.25,\"a, b\"\r\n"+
            "CNY,2026-03-20,8.75,\"title\"\r\nUSD,2026-03-21,1.26,w\r\n"+
            "CNY,2026-03-23,9,w\r\nUSD,2026-03-23,1.28,w\r\n";
        String day="2026-03-22";
        DiaryExchangeRates.Quote quote=DiaryExchangeRates.extract(csv,"USD","CNY",day);
        check(quote.rate.compareTo(new BigDecimal("7"))==0&&quote.observed.equals("2026-03-20"));
        check(DiaryExchangeRates.extract(csv,"EUR","CNY",day).rate.compareTo(new BigDecimal("8.75"))==0);
        check(DiaryExchangeRates.extract(csv,"USD","CNY","2026-02-30")==null);
        check(DiaryExchangeRates.extract(csv,"USD","CNY","2026-03-19")==null);
        check(DiaryExchangeRates.extract(csv,"USD","CNY","2026-05-19")==null);
        DiaryExchangeRates.Quote persisted=DiaryExchangeRates.Quote.parseStored("USD","CNY",day,quote.stored());
        check(persisted.matches("USD","CNY",day)&&persisted.provisional(LocalDate.parse(day)));
        check(DiaryExchangeRates.Quote.parseStored("USD","CNY",day,"2026-03-20|-1")==null);
        long ts=Instant.parse("2026-03-22T00:00:00Z").toEpochMilli();
        JSONObject expense=DiaryModel.object("amount","19.99","currency","USD","date",ts);
        DiaryExchangeRates.Line usd=new DiaryExchangeRates.Line(expense,false,ZoneOffset.UTC);
        JSONObject inline=DiaryModel.object("cost","0.01","currency","CNY","when",ts);
        DiaryExchangeRates.Line cny=new DiaryExchangeRates.Line(inline,true,ZoneOffset.UTC);
        DiaryExchangeRates.Total known=DiaryExchangeRates.sum(Arrays.asList(usd,cny),"CNY",(a,b,c)->quote);
        check(known.amount.compareTo(new BigDecimal("139.94"))==0&&known.included==2&&known.missing==0);
        DiaryExchangeRates.Total missing=DiaryExchangeRates.sum(Arrays.asList(usd,cny),"CNY",(a,b,c)->null);
        check(missing.amount.compareTo(new BigDecimal("0.01"))==0&&missing.missing==1);
        check(DiaryExchangeRates.pending(Arrays.asList(usd,usd),"CNY",(a,b,c)->null,LocalDate.parse(day)).size()==1);
        JSONObject imported=DiaryModel.object("from","USD","to","CNY","requested",day,"observed","2026-03-21","rate",new BigDecimal("6.5"));
        expense.put("exchange",imported);expense.put("fxDay",day);
        DiaryExchangeRates.Line read=new DiaryExchangeRates.Line(expense,false,ZoneId.of("America/Los_Angeles"));
        check(DiaryExchangeRates.best(read,"CNY",(a,b,c)->quote).rate.compareTo(new BigDecimal("6.5"))==0);
        check(DiaryExchangeRates.best(read,"EUR",(a,b,c)->quote)==null);
        check(DiaryExchangeRates.extract(csv+"CNY,2026-03-20,8.76,w","USD","CNY",day)==null);
        System.out.println("PASS "+checks+" Android historical rates, bounds, exact totals, and imported quote checks");
    }
}
