package app.betweenus.diary;

public final class PlaceActionsTest {
    public static void main(String[] args){
        check(PlaceActions.addressLabel(" First ", "Name").equals("First"));
        check(PlaceActions.addressLabel(null, "Other").equals("Other"));
        check(PlaceActions.addressLabel(null, null).isEmpty());
        check(PlaceActions.addressLabel("   ", "null").isEmpty());
        check(PlaceActions.addressLabel("   ", "Distinct").equals("Distinct"));
        check(PlaceActions.validPoint(31.28,120.68));
        check(PlaceActions.validPoint(0,0));
        check(!PlaceActions.validPoint(Double.NaN,0));
        check(!PlaceActions.validPoint(91,0));
        DiaryModel model=new DiaryModel();
        String id=DiaryModel.id();
        model.save("places",DiaryModel.object("id",id,"name","Park"));
        check(PlaceActions.unlinked(model,id));
        for(String group:new String[]{"dates","plans","wishes"}){
            String record=DiaryModel.id();
            model.save(group,DiaryModel.object("id",record,"place",id));
            check(!PlaceActions.unlinked(model,id));
            model.remove(group,record);
        }
        check(PlaceActions.unlinked(model,id));
        check(!PlaceActions.unlinked(model,"missing"));
        System.out.println("15 place checks passed");
    }
    private static void check(boolean value){if(!value)throw new AssertionError();}
}
