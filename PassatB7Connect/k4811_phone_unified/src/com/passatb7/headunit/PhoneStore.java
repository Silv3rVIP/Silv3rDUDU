package com.passatb7.headunit;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.text.TextUtils;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Manages Bluetooth PBAP contacts, speed-dial favorites, recent call logs,
 * and Bosnia (+387) / international phone number normalization.
 */
public class PhoneStore {
    private static final String PREFS = "passatb7_btphone_store";
    private static final String KEY_FAVORITES = "favorites_json";
    private static final String KEY_RECENTS = "recents_json";
    private static final String KEY_SUPPRESS_STOCK = "suppress_stock_popup";
    private static final String KEY_LAST_DIALED = "last_dialed_number";
    private static final String KEY_OVERLAY_X = "overlay_x";
    private static final String KEY_OVERLAY_Y = "overlay_y";
    private static final int MAX_RECENTS = 60;
    private static final Uri NWD_PB_URI = Uri.parse("content://com.nwd.bt.provider/phonebook");

    public static final int TYPE_INCOMING = 1;
    public static final int TYPE_OUTGOING = 2;
    public static final int TYPE_MISSED = 3;

    public static class ContactItem {
        public final String name;
        public final String number;
        public final String initials;
        public final int badgeColor;
        public final String t9Digits;

        public ContactItem(String name, String number) {
            this.name = TextUtils.isEmpty(name) ? (number == null ? "" : number) : name.trim();
            this.number = number == null ? "" : number.trim();
            this.initials = computeInitials(this.name);
            this.badgeColor = pickBadgeColor(this.name + this.number);
            this.t9Digits = toT9Digits(this.name);
        }
    }

    public static class RecentItem {
        public final String name;
        public final String number;
        public final String appSource;
        public final int callType;
        public final long timestampMs;

        public RecentItem(String name, String number, String appSource, int callType, long timestampMs) {
            this.name = TextUtils.isEmpty(name) ? (TextUtils.isEmpty(number) ? "Unknown" : number) : name;
            this.number = number == null ? "" : number;
            this.appSource = TextUtils.isEmpty(appSource) ? "Phone" : appSource;
            this.callType = callType;
            this.timestampMs = timestampMs;
        }
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final List<ContactItem> contacts = new ArrayList<>();
    private final Set<String> contactKeys = new HashSet<>();
    private final List<ContactItem> favorites = new ArrayList<>();
    private final List<RecentItem> recents = new ArrayList<>();
    private final Map<String, String> lookupMap = new HashMap<>();

    public PhoneStore(Context context) {
        this.ctx = context.getApplicationContext();
        this.prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadFavorites();
        loadRecents();
    }

    public boolean isSuppressStockPopup() {
        return prefs.getBoolean(KEY_SUPPRESS_STOCK, true);
    }

    public void setSuppressStockPopup(boolean suppress) {
        prefs.edit().putBoolean(KEY_SUPPRESS_STOCK, suppress).apply();
    }

    public String getLastDialed() {
        return prefs.getString(KEY_LAST_DIALED, "");
    }

    public void setLastDialed(String number) {
        if (!TextUtils.isEmpty(number)) {
            prefs.edit().putString(KEY_LAST_DIALED, number.trim()).apply();
        }
    }

    public int getOverlayX(int defVal) { return prefs.getInt(KEY_OVERLAY_X, defVal); }
    public int getOverlayY(int defVal) { return prefs.getInt(KEY_OVERLAY_Y, defVal); }

    public void saveOverlayPos(int x, int y) {
        prefs.edit().putInt(KEY_OVERLAY_X, x).putInt(KEY_OVERLAY_Y, y).apply();
    }

    public synchronized void clearContacts() {
        contacts.clear();
        contactKeys.clear();
        lookupMap.clear();
    }

    public synchronized void addOrUpdateContact(String name, String number) {
        appendNormalizedContact(name, number, contacts, lookupMap, contactKeys);
    }

    /** Inserts a contact in O(1) amortized time and indexes all normalized lookup keys. */
    private static void appendNormalizedContact(String name, String number,
                                                List<ContactItem> dstContacts,
                                                Map<String, String> dstLookup,
                                                Set<String> dstKeys) {
        if (TextUtils.isEmpty(number)) return;
        String cleanNum = number.trim();
        String cleanName = TextUtils.isEmpty(name) ? cleanNum : name.trim();
        List<String> keys = normalizeKeys(cleanNum);
        for (String key : keys) {
            String existing = dstLookup.get(key);
            if (existing == null || cleanName.length() > existing.length()) {
                dstLookup.put(key, cleanName);
            }
        }
        String canon = keys.isEmpty() ? cleanNum : keys.get(keys.size() - 1);
        String dedupKey = canon + "|" + cleanName.toLowerCase(Locale.ROOT);
        if (dstKeys.add(dedupKey)) {
            dstContacts.add(new ContactItem(cleanName, cleanNum));
        }
    }

    public synchronized void sortContacts() {
        sortContactList(contacts);
    }

    private static void sortContactList(List<ContactItem> list) {
        final Collator collator = Collator.getInstance(Locale.getDefault());
        collator.setStrength(Collator.PRIMARY);
        Collections.sort(list, new Comparator<ContactItem>() {
            @Override
            public int compare(ContactItem a, ContactItem b) {
                return collator.compare(a.name, b.name);
            }
        });
    }

    /** Loads cached PBAP entries from NWD BTService and local Android Contacts without blocking readers. */
    public int reloadFromProviders() {
        List<ContactItem> newContacts = new ArrayList<>();
        Map<String, String> newLookup = new HashMap<>();
        Set<String> newKeys = new HashSet<>();
        try {
            Cursor c = ctx.getContentResolver().query(
                    NWD_PB_URI,
                    new String[]{"phonebook_name", "phonebook_number"},
                    null, null, null);
            if (c != null) {
                try {
                    int idxName = c.getColumnIndex("phonebook_name");
                    int idxNum = c.getColumnIndex("phonebook_number");
                    while (c.moveToNext()) {
                        String n = idxName >= 0 ? c.getString(idxName) : "";
                        String num = idxNum >= 0 ? c.getString(idxNum) : "";
                        appendNormalizedContact(n, num, newContacts, newLookup, newKeys);
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignored) {}

        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            try {
                Cursor c2 = ctx.getContentResolver().query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        new String[]{
                                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                ContactsContract.CommonDataKinds.Phone.NUMBER
                        },
                        null, null, null);
                if (c2 != null) {
                    try {
                        while (c2.moveToNext()) {
                            appendNormalizedContact(c2.getString(0), c2.getString(1),
                                    newContacts, newLookup, newKeys);
                        }
                    } finally {
                        c2.close();
                    }
                }
            } catch (Throwable ignored) {}
        }

        if (!newContacts.isEmpty()) {
            sortContactList(newContacts);
            synchronized (this) {
                contacts.clear();
                contacts.addAll(newContacts);
                contactKeys.clear();
                contactKeys.addAll(newKeys);
                lookupMap.clear();
                lookupMap.putAll(newLookup);
            }
        }
        synchronized (this) {
            return contacts.size();
        }
    }

    public synchronized List<ContactItem> getContacts() {
        return new ArrayList<>(contacts);
    }

    public synchronized List<ContactItem> searchContacts(String query) {
        if (TextUtils.isEmpty(query)) return getContacts();
        String q = query.trim().toLowerCase(Locale.ROOT);
        String digits = stripNonDialChars(q);
        boolean pureDigits = !digits.isEmpty() && digits.equals(q);
        if (pureDigits && digits.length() >= 2) {
            return searchContactsT9(digits);
        }
        List<ContactItem> out = new ArrayList<>();
        for (ContactItem item : contacts) {
            if (foldLatin(item.name).contains(foldLatin(q))
                    || (!TextUtils.isEmpty(digits) && stripNonDialChars(item.number).contains(digits))
                    || item.number.toLowerCase(Locale.ROOT).contains(q)) {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * Predictive T9 contact search by keypad digits (e.g. "7458452" -> "Silvija")
     * combined with phone number digit substring matching, ranked by relevance.
     */
    public synchronized List<ContactItem> searchContactsT9(String rawDigits) {
        String q = stripNonDialChars(rawDigits);
        if (TextUtils.isEmpty(q)) return getContacts();
        List<ContactItem> tierWordPrefix = new ArrayList<>();
        List<ContactItem> tierNameContains = new ArrayList<>();
        List<ContactItem> tierNumberMatch = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        List<ContactItem> pool = new ArrayList<>(favorites.size() + contacts.size());
        pool.addAll(favorites);
        pool.addAll(contacts);

        for (ContactItem item : pool) {
            String key = primaryKey(item.number) + "|" + item.name.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) continue;

            String t9 = item.t9Digits;
            int rank = 0;
            if (!TextUtils.isEmpty(t9)) {
                if (t9.startsWith(q) || t9.contains(" " + q)) {
                    rank = 1;
                } else {
                    String compact = t9.replace(" ", "");
                    if (compact.startsWith(q)) rank = 1;
                    else if (compact.contains(q)) rank = 2;
                }
            }
            if (rank == 0 && stripNonDialChars(item.number).contains(q)) {
                rank = 3;
            }
            if (rank == 1) tierWordPrefix.add(item);
            else if (rank == 2) tierNameContains.add(item);
            else if (rank == 3) tierNumberMatch.add(item);
        }

        List<ContactItem> out = new ArrayList<>(tierWordPrefix.size() + tierNameContains.size() + tierNumberMatch.size());
        out.addAll(tierWordPrefix);
        out.addAll(tierNameContains);
        out.addAll(tierNumberMatch);
        return out;
    }

    /** Resolves a caller number against PBAP contacts, Favorites, and normalized +387 Bosnia keys. */
    public synchronized String resolveName(String rawNumber) {
        if (TextUtils.isEmpty(rawNumber)) return null;
        String clean = rawNumber.trim();
        if ("10000000".equals(clean)) return null;
        for (String key : normalizeKeys(clean)) {
            String found = lookupMap.get(key);
            if (!TextUtils.isEmpty(found)) return found;
        }
        for (ContactItem fav : favorites) {
            for (String fk : normalizeKeys(fav.number)) {
                for (String rk : normalizeKeys(clean)) {
                    if (fk.equals(rk)) return fav.name;
                }
            }
        }
        // Avoid synchronous ContentResolver IPC on the main Looper; rely on async contact reload.
        return null;
    }

    public synchronized List<ContactItem> getFavorites() {
        return new ArrayList<>(favorites);
    }

    public synchronized boolean isFavorite(String number) {
        if (TextUtils.isEmpty(number)) return false;
        String k = primaryKey(number);
        for (ContactItem f : favorites) {
            if (primaryKey(f.number).equals(k)) return true;
        }
        return false;
    }

    public synchronized boolean toggleFavorite(ContactItem item) {
        if (item == null || TextUtils.isEmpty(item.number)) return false;
        String k = primaryKey(item.number);
        for (int i = 0; i < favorites.size(); i++) {
            if (primaryKey(favorites.get(i).number).equals(k)) {
                favorites.remove(i);
                saveFavorites();
                return false;
            }
        }
        favorites.add(new ContactItem(item.name, item.number));
        saveFavorites();
        return true;
    }

    public synchronized void removeFavorite(int idx) {
        if (idx >= 0 && idx < favorites.size()) {
            favorites.remove(idx);
            saveFavorites();
        }
    }

    private void loadFavorites() {
        favorites.clear();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_FAVORITES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                favorites.add(new ContactItem(o.optString("name"), o.optString("number")));
            }
        } catch (Throwable ignored) {}
    }

    private void saveFavorites() {
        try {
            JSONArray arr = new JSONArray();
            for (ContactItem f : favorites) {
                JSONObject o = new JSONObject();
                o.put("name", f.name);
                o.put("number", f.number);
                arr.put(o);
            }
            prefs.edit().putString(KEY_FAVORITES, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public synchronized void addRecent(String name, String number, String appSource, int callType) {
        upsertRecentInternal(name, number, appSource, callType, System.currentTimeMillis(), true);
        saveRecents();
    }

    public synchronized void upsertSyncedRecent(String name, String number, String appSource, int callType, long timestampMs) {
        long ts = timestampMs > 0L ? timestampMs : System.currentTimeMillis();
        upsertRecentInternal(name, number, appSource, callType, ts, false);
        saveRecents();
    }

    public synchronized int mergeSyncedRecents(JSONArray arr) {
        if (arr == null || arr.length() == 0) return 0;
        int merged = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String num = o.optString("number", "").trim();
            String nm = o.optString("name", "").trim();
            String app = o.optString("app", "Phone");
            int type = o.optInt("type", TYPE_INCOMING);
            long ts = o.optLong("ts", 0L);
            if (TextUtils.isEmpty(num) && TextUtils.isEmpty(nm)) continue;
            if (TextUtils.isEmpty(nm) || nm.equals(num)) {
                String res = resolveName(num);
                if (!TextUtils.isEmpty(res)) nm = res;
            }
            upsertRecentInternal(nm, num, app, type, ts > 0L ? ts : System.currentTimeMillis(), false);
            merged++;
        }
        sortAndTrimRecents();
        saveRecents();
        return merged;
    }

    private void upsertRecentInternal(String name, String number, String appSource, int callType, long ts, boolean preferNewerInsert) {
        String cleanNum = number == null ? "" : number.trim();
        String cleanName = name == null ? "" : name.trim();
        if (TextUtils.isEmpty(cleanName) && !TextUtils.isEmpty(cleanNum)) {
            String resolved = resolveName(cleanNum);
            cleanName = !TextUtils.isEmpty(resolved) ? resolved : cleanNum;
        }
        String key = primaryKey(cleanNum);
        for (int i = 0; i < recents.size(); i++) {
            RecentItem cur = recents.get(i);
            String curKey = primaryKey(cur.number);
            boolean sameNum = (!TextUtils.isEmpty(key) && key.equals(curKey))
                    || (TextUtils.isEmpty(key) && TextUtils.equals(cleanName, cur.name));
            if (sameNum && cur.callType == callType && Math.abs(cur.timestampMs - ts) < 120_000L) {
                String bestName = (!TextUtils.isEmpty(cleanName) && !cleanName.equals(cleanNum)) ? cleanName : cur.name;
                String bestNum = !TextUtils.isEmpty(cleanNum) ? cleanNum : cur.number;
                long bestTs = Math.max(cur.timestampMs, ts);
                String bestApp = !"Bluetooth Call".equalsIgnoreCase(cur.appSource) ? cur.appSource : appSource;
                recents.set(i, new RecentItem(bestName, bestNum, bestApp, callType, bestTs));
                sortAndTrimRecents();
                return;
            }
        }
        RecentItem item = new RecentItem(cleanName, cleanNum, appSource, callType, ts);
        if (preferNewerInsert) recents.add(0, item);
        else recents.add(item);
        sortAndTrimRecents();
    }

    private void sortAndTrimRecents() {
        Collections.sort(recents, new Comparator<RecentItem>() {
            @Override public int compare(RecentItem a, RecentItem b) {
                return Long.compare(b.timestampMs, a.timestampMs);
            }
        });
        while (recents.size() > MAX_RECENTS) {
            recents.remove(recents.size() - 1);
        }
    }

    public static long parseCallLogDateMs(String raw) {
        if (TextUtils.isEmpty(raw)) return System.currentTimeMillis();
        String s = raw.trim();
        if (s.matches("^\\d{10,13}$")) {
            try {
                long v = Long.parseLong(s);
                return s.length() <= 10 ? v * 1000L : v;
            } catch (Throwable ignored) {}
        }
        String[] fmts = {
                "yyyyMMdd'T'HHmmss",
                "yyyy-MM-dd HH:mm:ss",
                "yyyy/MM/dd HH:mm:ss",
                "dd.MM.yyyy HH:mm:ss",
                "dd.MM.yyyy HH:mm",
                "yyyyMMddHHmmss"
        };
        for (String f : fmts) {
            try {
                java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(f, Locale.US);
                java.util.Date d = sdf.parse(s);
                if (d != null) return d.getTime();
            } catch (Throwable ignored) {}
        }
        return System.currentTimeMillis();
    }

    public synchronized List<RecentItem> getRecents() {
        return new ArrayList<>(recents);
    }

    public synchronized void clearRecents() {
        recents.clear();
        saveRecents();
    }

    private void loadRecents() {
        recents.clear();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_RECENTS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                recents.add(new RecentItem(
                        o.optString("name"),
                        o.optString("number"),
                        o.optString("app"),
                        o.optInt("type", TYPE_INCOMING),
                        o.optLong("ts", 0L)));
            }
        } catch (Throwable ignored) {}
    }

    private void saveRecents() {
        try {
            JSONArray arr = new JSONArray();
            for (RecentItem r : recents) {
                JSONObject o = new JSONObject();
                o.put("name", r.name);
                o.put("number", r.number);
                o.put("app", r.appSource);
                o.put("type", r.callType);
                o.put("ts", r.timestampMs);
                arr.put(o);
            }
            prefs.edit().putString(KEY_RECENTS, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** Generates Bosnia (+387 / 06x) and local suffix lookup keys for robust caller matching. */
    public static List<String> normalizeKeys(String raw) {
        List<String> keys = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) return keys;
        String d = stripNonDialChars(raw);
        if (TextUtils.isEmpty(d)) return keys;
        addUnique(keys, d);
        String noPlus = d.startsWith("+") ? d.substring(1) : d;
        if (noPlus.startsWith("00") && noPlus.length() > 4) {
            noPlus = noPlus.substring(2);
        }
        addUnique(keys, noPlus);
        if (noPlus.startsWith("387") && noPlus.length() >= 9) {
            String nat = "0" + noPlus.substring(3);
            addUnique(keys, nat);
            addUnique(keys, noPlus.substring(3));
        } else if (noPlus.startsWith("0") && noPlus.length() >= 8) {
            addUnique(keys, "387" + noPlus.substring(1));
            addUnique(keys, noPlus.substring(1));
        }
        if (noPlus.length() >= 8) {
            addUnique(keys, noPlus.substring(noPlus.length() - 8));
        }
        if (noPlus.length() >= 7) {
            addUnique(keys, noPlus.substring(noPlus.length() - 7));
        }
        return keys;
    }

    public static String primaryKey(String raw) {
        List<String> keys = normalizeKeys(raw);
        if (keys.isEmpty()) return raw == null ? "" : raw;
        return keys.get(keys.size() - 1);
    }

    public static String stripNonDialChars(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= '0' && c <= '9') || (c == '+' && sb.length() == 0) || c == '*' || c == '#') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static void addUnique(List<String> list, String v) {
        if (!TextUtils.isEmpty(v) && !list.contains(v)) list.add(v);
    }

    public static String computeInitials(String name) {
        if (TextUtils.isEmpty(name)) return "?";
        String trimmed = name.trim();
        if (trimmed.matches("^[+0-9*#\\s-]+$")) return "#";
        String[] parts = trimmed.split("\\s+");
        if (parts.length >= 2 && parts[0].length() > 0 && parts[1].length() > 0) {
            return ("" + parts[0].charAt(0) + parts[1].charAt(0)).toUpperCase(Locale.ROOT);
        }
        return trimmed.substring(0, Math.min(2, trimmed.length())).toUpperCase(Locale.ROOT);
    }

    private static String foldLatin(String s) {
        if (s == null) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            switch (c) {
                case 'č': case 'ć': case 'ç': sb.append('c'); break;
                case 'đ': sb.append('d'); break;
                case 'š': sb.append('s'); break;
                case 'ž': sb.append('z'); break;
                case 'á': case 'à': case 'ä': case 'â': sb.append('a'); break;
                case 'é': case 'è': case 'ë': case 'ê': sb.append('e'); break;
                case 'í': case 'ì': case 'ï': case 'î': sb.append('i'); break;
                case 'ó': case 'ò': case 'ö': case 'ô': sb.append('o'); break;
                case 'ú': case 'ù': case 'ü': case 'û': sb.append('u'); break;
                case 'ñ': sb.append('n'); break;
                default: sb.append(c); break;
            }
        }
        return sb.toString();
    }

    public static String toT9Digits(String text) {
        if (TextUtils.isEmpty(text)) return "";
        String folded = foldLatin(text);
        StringBuilder sb = new StringBuilder(folded.length());
        boolean lastSpace = true;
        for (int i = 0; i < folded.length(); i++) {
            char c = folded.charAt(i);
            char d = 0;
            if (c >= '0' && c <= '9') d = c;
            else if (c >= 'a' && c <= 'c') d = '2';
            else if (c >= 'd' && c <= 'f') d = '3';
            else if (c >= 'g' && c <= 'i') d = '4';
            else if (c >= 'j' && c <= 'l') d = '5';
            else if (c >= 'm' && c <= 'o') d = '6';
            else if (c >= 'p' && c <= 's') d = '7';
            else if (c >= 't' && c <= 'v') d = '8';
            else if (c >= 'w' && c <= 'z') d = '9';
            if (d != 0) {
                sb.append(d);
                lastSpace = false;
            } else if (Character.isWhitespace(c) && !lastSpace) {
                sb.append(' ');
                lastSpace = true;
            }
        }
        return sb.toString().trim();
    }

    private static int pickBadgeColor(String seed) {
        int[] palette = {
                0xFF2563EB, 0xFF0EA5E9, 0xFF0891B2, 0xFF059669,
                0xFF7C3AED, 0xFFD97706, 0xFFE11D48, 0xFF4F46E5
        };
        int h = seed == null ? 0 : Math.abs(seed.hashCode());
        return palette[h % palette.length];
    }
}
