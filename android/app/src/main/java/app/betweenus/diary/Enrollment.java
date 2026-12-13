package app.betweenus.diary;

/** Never retains user input. Keep step validation on the same rules as the wire format. */
final class Enrollment {
    enum Step { IDENTITY, PASSWORD, LOGIN, RECOVERY }
    enum Field { NAME, NUMBER, SECRET, CONFIRM }
    static final class Issue {
        final Field field;
        final String message;
        Issue(Field f,String s){field=f;message=s;}
    }
    static Issue check(Step step,String name,String number,char[] password,char[] confirmation){
        Field field=Field.NAME;
        try{
            if(step==Step.IDENTITY||step==Step.PASSWORD)AccountDetails.name(name);
            field=Field.NUMBER;
            if(step==Step.RECOVERY)AccountDetails.identifier(number);
            else AccountDetails.number(number);
            if(step==Step.IDENTITY)return null;
            field=Field.SECRET;
            if(step==Step.RECOVERY)SharedCipher.key(new String(password));
            else{
                AccountPassword.validate(password);
                if(step==Step.PASSWORD){
                    field=Field.CONFIRM;
                    AccountPassword.confirm(password,confirmation);
                }
            }
            return null;
        }catch(IllegalArgumentException e){return new Issue(field,e.getMessage());}
    }
    private Enrollment(){}
}
