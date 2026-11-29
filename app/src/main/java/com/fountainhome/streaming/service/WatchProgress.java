package com.fountainhome.streaming.service;
import android.content.Context;
import android.content.SharedPreferences;
public class WatchProgress {
    private static final String PREFS="fh_progress";
    private static SharedPreferences p(Context c){return c.getSharedPreferences(PREFS,0);}
    public static void save(Context c,int id,String t,int s,int e,long ms){p(c).edit().putLong(key(id,t,s,e),ms).apply();}
    public static long get(Context c,int id,String t,int s,int e){return p(c).getLong(key(id,t,s,e),0L);}
    public static void clear(Context c,int id,String t,int s,int e){p(c).edit().remove(key(id,t,s,e)).apply();}
    /** Episodes (as "season:episode") of a title that were started (more than 5 s in) but not marked watched. */
    public static java.util.Set<String> inProgress(Context c, int id, String t) {
        java.util.Set<String> out = new java.util.HashSet<>();
        String pre = t + "_" + id + "_s";
        for (java.util.Map.Entry<String, ?> e : p(c).getAll().entrySet()) {
            if (!e.getKey().startsWith(pre) || !(e.getValue() instanceof Long) || (Long) e.getValue() <= 5000L) continue;
            String rest = e.getKey().substring(pre.length());      // "<s>_e<e>"
            int u = rest.indexOf("_e");
            if (u > 0) out.add(rest.substring(0, u) + ":" + rest.substring(u + 2));
        }
        return out;
    }
    private static String key(int id,String t,int s,int e){return t+"_"+id+"_s"+s+"_e"+e;}
}
