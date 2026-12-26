package com.fountainhome.streaming;

import android.content.Context;

import com.fountainhome.streaming.service.AppPreferences;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.dnsoverhttps.DnsOverHttps;

/**
 * Looks names up through AdGuard's DNS (over HTTPS), which answers "nowhere" for advertising and tracking hosts.
 * Used by the app's own network requests. If AdGuard cannot be reached the phone's normal DNS is used, so
 * nothing stops working; a host AdGuard blocks fails as unknown. Can be switched off in Settings.
 */
public final class SafeDns implements Dns {
    public static final SafeDns INSTANCE = new SafeDns();
    private static final String ENDPOINT = "https://dns.adguard-dns.com/dns-query";
    private static volatile Context app;
    private static volatile DnsOverHttps doh;

    /** Thrown for a host AdGuard blocks. */
    public static final class Blocked extends UnknownHostException {
        Blocked(String host) { super("Blocked by AdGuard DNS: " + host); }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Object[]> MEMO = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long pausedUntil;    // after AdGuard fails or is slow it is left alone for a while, so no request waits for it again

    private SafeDns() {}

    public static void init(Context c) { app = c.getApplicationContext(); }

    private static boolean enabled() {
        Context c = app;
        return c != null && AppPreferences.getAdGuardDns(c);
    }

    private static DnsOverHttps client() throws UnknownHostException {
        DnsOverHttps d = doh;
        if (d == null) {
            synchronized (SafeDns.class) {
                if (doh == null) {
                    OkHttpClient plain = new OkHttpClient.Builder()
                        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build();
                    doh = new DnsOverHttps.Builder().client(plain).url(HttpUrl.get(ENDPOINT))
                        .bootstrapDnsHosts(InetAddress.getByName("94.140.14.14"), InetAddress.getByName("94.140.15.15"))
                        .includeIPv6(true).build();
                }
                d = doh;
            }
        }
        return d;
    }

    private static boolean literal(String h) {
        return h.indexOf(':') >= 0 || h.matches("[0-9.]+") || "localhost".equals(h) || h.endsWith(".local");
    }

    /** AnimePahe, its Kwik player and Cloudflare's check scripts need their own addresses: an ad-blocking answer breaks the page. */
    private static boolean exempt(String host) {
        String h = host.toLowerCase(java.util.Locale.ROOT);
        return h.contains("animepahe") || h.startsWith("kwik.") || h.contains(".kwik.") || h.endsWith("cloudflare.com") || h.endsWith("cloudflare.net");
    }

    @Override @SuppressWarnings("unchecked")
    public List<InetAddress> lookup(String host) throws UnknownHostException {
        if (!enabled() || literal(host) || exempt(host)) return Dns.SYSTEM.lookup(host);
        long now = System.currentTimeMillis();
        Object[] m = MEMO.get(host);
        if (m != null && now < (Long) m[0]) {
            if (m[1] == null) throw new Blocked(host);
            return (List<InetAddress>) m[1];
        }
        if (now < pausedUntil) return Dns.SYSTEM.lookup(host);
        List<InetAddress> a;
        try {
            a = client().lookup(host);
        } catch (Throwable t) {
            pausedUntil = System.currentTimeMillis() + 120_000L;    // AdGuard unreachable or slow here: normal DNS for the next two minutes
            return Dns.SYSTEM.lookup(host);
        }
        boolean allNull = !a.isEmpty();
        for (InetAddress x : a) if (!x.isAnyLocalAddress() && !x.isLoopbackAddress()) { allNull = false; break; }
        if (MEMO.size() > 500) MEMO.clear();
        if (allNull) { MEMO.put(host, new Object[]{now + 300_000L, null}); throw new Blocked(host); }
        MEMO.put(host, new Object[]{now + 300_000L, a});
        return a;
    }
}
