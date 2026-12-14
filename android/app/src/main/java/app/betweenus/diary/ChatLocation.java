package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded cross-client representation inside the existing encrypted chat body. */
final class ChatLocation {
    private static final String PREFIX="[partner:location:v1] ";
    private static final String NUMBER="-?[0-9]{1,3}(?:\\.[0-9]{1,6})?";
    private static final Pattern COORDINATE=Pattern.compile("("+NUMBER+"),("+NUMBER+")");
    static final int MAX_LABEL=120;

    final String coordinates,label;
    private ChatLocation(String coordinates,String label){this.coordinates=coordinates;this.label=label;}

    String wire(){return PREFIX+coordinates+(label.isEmpty()?"":"\n"+label);}

    static ChatLocation parse(String body){
        if(body==null||body.length()>PREFIX.length()+24+MAX_LABEL||!body.startsWith(PREFIX))return null;
        int newline=body.indexOf('\n');
        String coords=body.substring(PREFIX.length(),newline<0?body.length():newline);
        Matcher m=COORDINATE.matcher(coords);
        if(!m.matches()||!valid(Double.parseDouble(m.group(1)),Double.parseDouble(m.group(2))))return null;
        String label=newline<0?"":body.substring(newline+1);
        if(newline>=0 && (label.trim().isEmpty()||label.getBytes(StandardCharsets.UTF_8).length>MAX_LABEL
            ||!label.codePoints().allMatch(ChatLocation::allowed)))return null;
        return new ChatLocation(coords,label);
    }

    static String encode(double latitude,double longitude,String label){
        if(!valid(latitude,longitude))return null;
        String coords=String.format(Locale.ROOT,"%.6f,%.6f",latitude,longitude);
        String title=cleanLabel(label);
        return PREFIX+coords+(title.isEmpty()?"":"\n"+title);
    }

    static String cleanLabel(String source){
        if(source==null)return "";
        StringBuilder out=new StringBuilder();
        int bytes=0;
        for(int index=0;index<source.length();){
            int cp=source.codePointAt(index);
            index+=Character.charCount(cp);
            if(!allowed(cp))cp=' ';
            int count=cp<=0x7f?1:cp<=0x7ff?2:cp<=0xffff?3:4;
            if(bytes+count>MAX_LABEL)break;
            bytes+=count;
            out.appendCodePoint(cp);
        }
        return out.toString().trim();
    }

    static ChatLocation manual(String value){return manual(value,"");}
    static ChatLocation manual(String value,String label){
        if(value==null||value.length()>96)return null;
        String text=value.replace('，',',').trim();
        String[] parts=text.indexOf(',')>=0?text.split(",",-1):text.split("[\\s\\p{Z}]+",-1);
        if(parts.length!=2)return null;
        String a=parts[0].replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$","");
        String b=parts[1].replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$","");
        String decimal="[+-]?(?:[0-9]{1,3}(?:\\.[0-9]{1,30})?|\\.[0-9]{1,30})";
        if(!a.matches(decimal)||!b.matches(decimal))return null;
        try{return parse(encode(Double.parseDouble(a),Double.parseDouble(b),label));}
        catch(NumberFormatException invalid){return null;}
    }
    static boolean valid(double latitude,double longitude){
        return Double.isFinite(latitude)&&Double.isFinite(longitude)
            &&Math.abs(latitude)<=90&&Math.abs(longitude)<=180;
    }

    private static boolean allowed(int cp){
        switch(Character.getType(cp)){
            case Character.CONTROL: case Character.FORMAT: case Character.SURROGATE:
            case Character.LINE_SEPARATOR: case Character.PARAGRAPH_SEPARATOR: return false;
            default: return true;
        }
    }
}
