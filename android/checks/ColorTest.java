package app.betweenus.diary;

import java.util.HashSet;
import java.util.Set;

public final class ColorTest {
    private static int count;

    private static double linear(int channel) {
        double fraction=channel/255.0;
        return fraction<=0.04045 ? fraction/12.92 : Math.pow((fraction+0.055)/1.055,2.4);
    }
    private static double luminance(int color) {
        return 0.2126*linear((color>>16)&255)+0.7152*linear((color>>8)&255)+0.0722*linear(color&255);
    }
    private static double contrast(int a,int b) {
        double x=luminance(a),y=luminance(b);
        return (Math.max(x,y)+0.05)/(Math.min(x,y)+0.05);
    }
    private static void check(boolean ok,String label) {
        if(!ok)throw new AssertionError(label);
        System.out.println("PASS "+(++count)+": "+label);
    }
    public static void main(String[] args) {
        check(DiaryColor.fromId(null)==DiaryColor.ROSE && DiaryColor.fromId("")==DiaryColor.ROSE &&
                DiaryColor.fromId("future_color")==DiaryColor.ROSE,"missing or unknown local preference safely falls back");
        check(DiaryColor.values().length==10,"ten aligned iPhone palettes");
        int[] ios={0xFFBD4774,0xFF7850A8,0xFFBC593B,0xFF2A709D,0xFF33775F,0xFFA63C57,
                0xFF4A5BA2,0xFF896047,0xFF28737C,0xFF566273};
        String[] names={"玫瑰粉","薰衣草紫","蜜桃橙","海盐蓝","薄荷绿","莓果红","夜空蓝","奶茶棕","湖水青","石墨灰"};
        check(DiaryColor.fromId("amber")==DiaryColor.AMBER && DiaryColor.fromId("blue")==DiaryColor.BLUE &&
                DiaryColor.fromId("green")==DiaryColor.GREEN && DiaryColor.fromId("graphite")==DiaryColor.GRAPHITE,
                "old Android local color preference IDs still resolve");
        Set<String> ids=new HashSet<>();
        for(DiaryColor choice : DiaryColor.values()) {
            check(ids.add(choice.id) && DiaryColor.fromId(choice.id)==choice,"stable unique palette ID: "+choice.id);
            check(choice.primary==ios[choice.ordinal()]&&choice.title.equals(names[choice.ordinal()])&&DiaryColor.fromId(choice.title)==choice,"exact iPhone hex and matching import title: "+choice.id);
            check(contrast(0xFFFFFFFF,choice.primary)>=4.5 &&
                    contrast(choice.text(false),choice.surface(false))>=4.5 &&
                    contrast(choice.text(false),0xFFFAF5F7)>=4.5 &&
                    contrast(choice.accent(true),choice.surface(true))>=4.5 &&
                    contrast(choice.accent(true),0xFF161218)>=4.5 &&
                    contrast(0xFF2D2330,choice.surface(false))>=4.5 &&
                    contrast(0xFFFDF0F6,choice.surface(true))>=4.5 &&
                    contrast(choice.cardInk,choice.cardStart)>=4.5 && contrast(choice.cardInk,choice.cardEnd)>=4.5,"4.5:1 text contrast, light and dark: "+choice.id);
        }
    }
}
