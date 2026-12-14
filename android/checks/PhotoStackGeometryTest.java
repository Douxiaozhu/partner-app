package app.betweenus.diary;

public final class PhotoStackGeometryTest {
    private static int count;
    public static void main(String[] args){
        PhotoStackGeometry one=new PhotoStackGeometry(208,150,1,16,9);
        assertThat(one.cardWidth==208&&one.cardHeight==150&&one.left(0,false)==0,"single image fills its box");
        for(int n=2;n<=3;n++){
            for(int width:new int[]{58,76,116,200,455}){
                PhotoStackGeometry deck=new PhotoStackGeometry(width,151,n,16,9);
                assertThat(deck.cardWidth>width/2&&deck.cardHeight>deck.height/2,"front is the dominant photo");
                for(boolean rtl:new boolean[]{false,true}){
                    for(int card=0;card<n;card++) {
                        int x=deck.left(card,rtl),y=deck.top(card);
                        assertThat(x>=0&&x+deck.cardWidth<=width&&y>=0&&y+deck.cardHeight<=deck.height,"every photo fits");
                        if(card>0){
                            int prior=deck.left(card-1,rtl),dy=y-deck.top(card-1);
                            assertThat(dy>0&&dy<deck.cardHeight&&Math.abs(x-prior)>0&&Math.abs(x-prior)<deck.cardWidth,
                                "backing cards overlap but still reveal their edges");
                        }
                    }
                }
            }
        }
        PhotoStackGeometry tiny=new PhotoStackGeometry(1,1,8,12,4);
        assertThat(tiny.cardWidth==1&&tiny.cardHeight==1&&tiny.count==3,"even degenerate viewport stays in bounds");
        System.out.println("PASS "+count+" Android overlapping photo stack geometry/viewport assertions");
    }
    private static void assertThat(boolean valid,String label){count++;if(!valid)throw new AssertionError(label);}
}
