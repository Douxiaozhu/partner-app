package app.betweenus.diary;

public final class PhotoSizingTest {
    private static int checks;
    private static void verify(boolean b){if(!b)throw new AssertionError("Photo sizing case "+(checks+1));checks++;}
    public static void main(String[] args){
        verify(PhotoSizing.sample(4000,3000)==1);
        verify(PhotoSizing.sample(3000,4000)==1);
        verify(PhotoSizing.sample(4399,3000)==1);
        verify(PhotoSizing.sample(4400,3000)==2);
        verify(PhotoSizing.sample(8800,7200)==4);
        verify(PhotoSizing.fit(4000,4000)==2200);
        verify(PhotoSizing.fit(3000,4000)==1650);
        verify(PhotoSizing.fit(1200,1200)==1200);
        verify(PhotoSizing.fit(1,24000)==1);
        verify(PhotoSizing.fit(1371,3001)==1005);
        System.out.println(checks+" photo geometry checks passed");
    }
}
