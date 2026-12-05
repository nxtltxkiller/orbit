package orbit.agent;

import java.util.HashMap;
import java.util.Map;

/**
 * The sword brain's numbers (Dsmp, Uhc, jump resets), so the overnight tuner (scripts/ai-tune.js) can try variants
 * against the HT1 practice bot and keep the best. Read once: -Dorbit.ai.tune=k=v,k=v (a tuner run) over
 * ai.properties tune=k=v,... (the best found so far) over these defaults. Percentages are 0-100.
 */
final class Tune {
    private Tune() {}

    private static final String DEFAULTS =
        "crit=95,jr=60,stap=35,wtap=50,spLo=2.75,spHi=3.05,stapClose=60,shield=85,web=55,hold=1,"
        + "rod=0,bow=1,lava=1,water=1,comboWater=2,clutch=1,drain=1,lead=3,aim=0.62,turn=26,kbd=0,box=1,headweb=0,wall=1,critBlock=90,shieldIdle=80,hop=0,late=0,sjump=35,strafeSmart=40,critGap=3,strafeLen=7,critJ0=4,critJ1=8,critLo=1.8,critHi=3.5,comboStrafe=0,boxTall=1,shieldCrit=1,hitShield=0,freeStrafe=0,hpSense=1,wallWeb=1,avoid=1,charge=0.85,flyout=1,lunge=1,deflect=1,waitLand=1,delayHit=35,firstHit=1,variety=50";
    private static Map<String, Double> v;

    static double get(String k) {
        if (v == null) load();
        Double d = v.get(k);
        return d == null ? 0 : d;
    }
    static int pct(String k) { return (int) Math.round(get(k)); }
    static boolean on(String k) { return get(k) != 0; }

    private static synchronized void load() {
        Map<String, Double> m = new HashMap<>();
        parse(m, DEFAULTS);
        try { parse(m, Ai.props().getProperty("tune", "")); } catch (Exception ignored) {}
        parse(m, System.getProperty("orbit.ai.tune", ""));
        v = m;
        System.out.println("[Orbit] AI tune " + m);
    }

    private static void parse(Map<String, Double> m, String s) {
        for (String kv : s.split(",")) {
            int i = kv.indexOf('=');
            if (i <= 0) continue;
            try { m.put(kv.substring(0, i).trim(), Double.parseDouble(kv.substring(i + 1).trim())); } catch (NumberFormatException ignored) {}
        }
    }
}
