package app.betweenus.diary;

public final class AccountPasswordTest {
    private static final String SALT="00112233445566778899aabbccddeeff";
    static void equal(String actual,String wanted) {if(!actual.equals(wanted))throw new AssertionError("PBKDF2 mismatch");}
    interface Check {void run() throws Exception;}
    static void rejects(Check x)throws Exception{
        try{x.run();throw new AssertionError("invalid password input accepted");}
        catch(IllegalArgumentException wanted){}
    }
    public static void main(String[] args)throws Exception{
        // Synthetic interoperability vectors, not actual credentials.
        equal(AccountPassword.proof("PartnerTest!42".toCharArray(),SALT),"84b309085426b5d0ef77f4fd58168e66761c302d2ff7b957685fccb2eedf90a9");
        equal(AccountPassword.proof("Cafe\u0301--HumanOnly7".toCharArray(),SALT),"f53ee04341464a588f086db54eb2b943385d0713a3bbf56ef074d9952335937e");
        AccountPassword.confirm("Cafe\u0301--HumanOnly7".toCharArray(),"Café--HumanOnly7".toCharArray());
        rejects(()->AccountPassword.confirm("example password".toCharArray(),"EXAMPLE password".toCharArray()));
        rejects(()->AccountPassword.proof("12345".toCharArray(),SALT));
        equal(AccountPassword.proof("061428".toCharArray(),SALT),"660dfdc8ba89d8ca1d37aff350ebc2fe612aa1e2a9716c08e517f4f3a5261af7");
        AccountPassword.confirm("A1b2C3".toCharArray(),"A1b2C3".toCharArray());
        rejects(()->AccountPassword.validate("1234🌐".toCharArray()));
        rejects(()->AccountPassword.proof("A".repeat(257).toCharArray(),SALT));
        rejects(()->AccountPassword.proof("PartnerTest!42".toCharArray(),"0011"));
        rejects(()->AccountPassword.proof("PartnerTest!42".toCharArray(),SALT.toUpperCase(java.util.Locale.ROOT)));
        if(AccountPassword.proof("PartnerTest!42 ".toCharArray(),SALT).equals(AccountPassword.proof("PartnerTest!42".toCharArray(),SALT)))
            throw new AssertionError("trimmed spaces");
        if(AccountPassword.newSalt().equals(AccountPassword.newSalt()))throw new AssertionError("random salt reused");
        char[] memory="fixture chars".toCharArray();
        AccountPassword.clear(memory);for(char c:memory)if(c!='\0')throw new AssertionError("not wiped");
        System.out.println("AccountPasswordTest: 14 password checks passed");
    }
}
