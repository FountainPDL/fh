package com.fountainhome.streaming.service;

import com.google.gson.Gson;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers the parsed form of a stored JSON list. Reading a list used to parse the same text again on every
 * screen; now the text is compared with the last one and only parsed when it changed. Callers get their own
 * list copy, so adding or removing items never disturbs the cache.
 */
final class JsonCache {
    private JsonCache() {}

    private static final ConcurrentHashMap<String, Object[]> MEM = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    static <T> List<T> list(String key, String json, Type type, Gson gson) {
        if (json == null) json = "[]";
        Object[] e = MEM.get(key);
        if (e != null && json.equals(e[0])) return new ArrayList<T>((List<T>) e[1]);
        List<T> l = gson.fromJson(json, type);
        if (l == null) l = new ArrayList<>();
        MEM.put(key, new Object[]{json, l});
        return new ArrayList<T>(l);
    }
}
