import io.github.burimbasic.roadsigns.SignMatcher;
import java.util.Arrays;
import java.util.Collections;

public final class SignMatcherTest {
    private static int count;
    private static SignMatcher.Sign s(double north,double east,double heading,int limit) {
        return new SignMatcher.Sign(north/111195.,east/111195.,heading,limit);
    }
    private static SignMatcher.Fix fix(double heading,double speed,double accuracy,long age) {
        return new SignMatcher.Fix(0,0,heading,speed,accuracy,age);
    }
    private static void check(String label, boolean ok) {
        if(!ok) throw new AssertionError(label);
        System.out.println("PASS "+label); count++;
    }
    public static void main(String[] args) {
        SignMatcher.Sign near=s(40,0,0,50), far=s(70,0,0,60);
        SignMatcher.Fix f=fix(0,10,5,1000);
        check("ahead",SignMatcher.match(f,Arrays.asList(near))==near);
        check("closest",SignMatcher.match(f,Arrays.asList(far,near))==near);
        check("opposite approach",SignMatcher.match(f,Arrays.asList(s(40,0,180,50)))==null);
        check("behind",SignMatcher.match(f,Arrays.asList(s(-40,0,0,50)))==null);
        check("parallel offset",SignMatcher.match(f,Arrays.asList(s(40,15,0,50)))==null);
        check("outside range",SignMatcher.match(f,Arrays.asList(s(100,0,0,50)))==null);
        check("ambiguous limit",SignMatcher.match(f,Arrays.asList(near,s(45,0,0,80)))==null);
        check("ambiguous reversed",SignMatcher.match(f,Arrays.asList(s(45,0,0,80),near))==null);
        check("stale GPS",SignMatcher.match(fix(0,10,5,4000),Arrays.asList(near))==null);
        check("stationary",SignMatcher.match(fix(0,0,5,0),Arrays.asList(near))==null);
        check("imprecise",SignMatcher.match(fix(0,10,20,0),Arrays.asList(near))==null);
        check("empty",SignMatcher.match(f,Collections.emptyList())==null);
        check("heading wrap",SignMatcher.match(fix(359,10,5,0),Arrays.asList(near))==near);
        check("invalid heading",SignMatcher.match(fix(Double.NaN,10,5,0),Arrays.asList(near))==null);
        try { s(0,0,0,999); throw new AssertionError("invalid limit accepted"); }
        catch(IllegalArgumentException expected) { check("invalid limit rejected",true); }
        System.out.println(count+" tests passed");
    }
}
