package app.omnipaws.browser;

public final class ReturnCardChecks {
    private static int count;
    private static boolean bit(int n, int i) { return (n & (1 << i)) != 0; }
    private static void check(boolean x) { count++; if(!x) throw new AssertionError("card control "+count); }
    public static void main(String[] args) {
        for(int b=0;b<128;b++) {
            check(ReturnCardPolicy.mayOpen(bit(b,0),bit(b,1),bit(b,2),bit(b,3),
                    bit(b,4),bit(b,5),bit(b,6))==(b==15));
        }
        for(int b=0;b<64;b++) {
            check(ReturnCardPolicy.mayEnter(bit(b,0),bit(b,1),bit(b,2),bit(b,3),bit(b,4),bit(b,5))==(b==31));
        }
        for(int b=0;b<16;b++) {
            check(ReturnCardPolicy.mayStay(bit(b,0),bit(b,1),bit(b,2),bit(b,3))==(b==15));
        }
        System.out.println("RETURN_CARD_POLICY_PASS checks="+count+" android=NOT_TESTED");
    }
}
