package com.jellytip.phone;

import android.content.Intent;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * IPTV playback on the phone (~/ai/plans/jellytip-live-sport.md, "IPTV playback on phones", part A): Media3 ExoPlayer
 * in a full-screen activity, because mpegts.js in the WebView can't pass AC-3 through MSE and dies on long live
 * streams. The web app asks /play first (409 pop-up, renewals stay in JS), then calls {@link #open} with the link;
 * the call resolves when the player closes ({reason: back|ended|error, positionMs, durationMs, error…}). While it
 * plays, "progress" (films, episodes, recordings) and "playerError" events go to the web app.
 *
 * <p>The player runs in its own task (plan live-sport "Phone: portrait match layout plus a mini player"), so the mini
 * player can float while the app behind it stays usable: open() is answered from {@link #closed}, not an activity
 * result. A second open() while one plays replaces it (the first resolves with reason "replaced").
 */
@CapacitorPlugin(name = "JellytipPlayer")
public class PlayerPlugin extends Plugin {

    private static final int MAX_SEARCH_RESULTS = 50;
    private static final int MAX_SEARCH_LANGUAGES = 30;
    private static final int MAX_LANG_CODE_CHARS = 16;
    private static final int MAX_LANG_LABEL_CHARS = 64;
    private static final int MAX_RESULT_ID_CHARS = 128;
    private static final int MAX_RESULT_NAME_CHARS = 200;
    private static final int MAX_RESULT_META_CHARS = 200;
    private static final int MAX_ERROR_CHARS = 300;

    /** The plugin the open player reports to (one player at a time). */
    static volatile PlayerPlugin current;

    private static final Object lock = new Object();
    private static int sessionSeq;
    private static int openSession;
    private static PluginCall openCall;

    @Override
    public void load() {
        current = this;
    }

    /** {url, title, mime?, live, growing?, catchUp?, resumeMs?, note?, channelId?, alternates?, programmeStart?, programmeStop?}: open the player; resolves when it closes. */
    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url");
        if (url == null || url.isEmpty()) {
            call.reject("No stream link");
            return;
        }
        current = this;
        // One player at a time: a new open() replaces the playing one (the mini player too)
        PluginCall replaced;
        int session;
        synchronized (lock) {
            replaced = openCall;
            openCall = call;
            session = ++sessionSeq;
            openSession = session;
        }
        if (replaced != null) {
            JSObject r = new JSObject();
            r.put("reason", "replaced");
            r.put("positionMs", 0);
            r.put("durationMs", 0);
            replaced.resolve(r);
        }
        PlayerActivity old = PlayerActivity.instance.get();
        if (old != null && !old.isFinishing()) old.runOnUiThread(() -> old.closeReplaced());
        Intent i = new Intent(getContext(), PlayerActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(PlayerActivity.EXTRA_SESSION, session);
        i.putExtra(PlayerActivity.EXTRA_OPEN_ID, call.getString("openId", ""));
        i.putExtra(PlayerActivity.EXTRA_URL, url);
        i.putExtra(PlayerActivity.EXTRA_TITLE, call.getString("title", ""));
        i.putExtra(PlayerActivity.EXTRA_MIME, call.getString("mime", ""));
        i.putExtra(PlayerActivity.EXTRA_LIVE, Boolean.TRUE.equals(call.getBoolean("live", false)));
        i.putExtra(PlayerActivity.EXTRA_RESUME_MS, num(call, "resumeMs"));
        i.putExtra(PlayerActivity.EXTRA_NOTE, call.getString("note", ""));
        i.putExtra(PlayerActivity.EXTRA_GROWING, Boolean.TRUE.equals(call.getBoolean("growing", false)));
        i.putExtra(PlayerActivity.EXTRA_CATCH_UP, Boolean.TRUE.equals(call.getBoolean("catchUp", false)));
        // Live extras (plan "8h Block 3"): the channel, its event's alternates (failover) and the programme on now
        // (From kick-off); links for them come later through "needUrl" -> provideUrl
        i.putExtra(PlayerActivity.EXTRA_CHANNEL_ID, call.getString("channelId"));
        JSArray alts = call.getArray("alternates", new JSArray());
        java.util.List<String> ids = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int k = 0; k < alts.length(); k++) {
            org.json.JSONObject a = alts.optJSONObject(k);
            if (a == null || a.optString("id").isEmpty()) continue;
            ids.add(a.optString("id"));
            names.add(a.optString("name", a.optString("id")));
        }
        i.putExtra(PlayerActivity.EXTRA_ALT_IDS, ids.toArray(new String[0]));
        i.putExtra(PlayerActivity.EXTRA_ALT_NAMES, names.toArray(new String[0]));
        i.putExtra(PlayerActivity.EXTRA_PROG_START, num(call, "programmeStart"));
        i.putExtra(PlayerActivity.EXTRA_PROG_STOP, num(call, "programmeStop"));
        // Pre-game (plan live-sport "Pinned 31-Oct (native phone player)"): phase, startsAt (ISO UTC), altChannels
        i.putExtra(PlayerActivity.EXTRA_PHASE, call.getString("phase"));
        i.putExtra(PlayerActivity.EXTRA_STARTS_AT, isoMs(call.getString("startsAt")));
        // Match info / live stats (plan "In-event panel"): the fixture id, and the API base + Jellyfin token for the
        // native live drawer's own polling
        i.putExtra(PlayerActivity.EXTRA_MATCH_ID, call.getString("matchId"));
        i.putExtra(PlayerActivity.EXTRA_API_BASE, call.getString("apiBase"));
        i.putExtra(PlayerActivity.EXTRA_TOKEN, call.getString("token"));
        // Portrait panel for anything that isn't a match: the programme's description and what's on next
        i.putExtra(PlayerActivity.EXTRA_DESCRIPTION, call.getString("description"));
        JSArray next = call.getArray("upNext", new JSArray());
        java.util.List<String> nTitles = new java.util.ArrayList<>();
        java.util.List<Long> nStarts = new java.util.ArrayList<>();
        for (int k = 0; k < next.length(); k++) {
            org.json.JSONObject n = next.optJSONObject(k);
            if (n == null || n.optString("title").isEmpty()) continue;
            nTitles.add(n.optString("title"));
            nStarts.add(n.optLong("start", 0L));
        }
        long[] starts = new long[nStarts.size()];
        for (int k = 0; k < starts.length; k++) starts[k] = nStarts.get(k);
        i.putExtra(PlayerActivity.EXTRA_UP_NEXT_TITLES, nTitles.toArray(new String[0]));
        i.putExtra(PlayerActivity.EXTRA_UP_NEXT_STARTS, starts);
        // Alerts (the user's sport.fantasyAlerts / sport.flipAlerts; on unless false)
        i.putExtra(PlayerActivity.EXTRA_FANTASY_ALERTS, !Boolean.FALSE.equals(call.getBoolean("fantasyAlerts", true)));
        i.putExtra(PlayerActivity.EXTRA_FLIP_ALERTS, !Boolean.FALSE.equals(call.getBoolean("flipAlerts", true)));
        // Live drawer style (sport.panelStyle: docked | floating; default docked)
        i.putExtra(PlayerActivity.EXTRA_PANEL_STYLE, call.getString("panelStyle", "docked"));
        // Spoiler delay (sport.delaySec or the channel's own): every live answer is held this long before anything shows it
        Integer delay = call.getInt("delaySec", 0);
        i.putExtra(PlayerActivity.EXTRA_DELAY_SEC, delay == null ? 0 : Math.max(0, Math.min(300, delay)));
        // Language rules (the web's pickIptvTracks): preferred audio languages, subtitle languages, always subtitles
        i.putExtra(PlayerActivity.EXTRA_AUDIO_LANGS, strings(call.getArray("audioLangs", new JSArray())));
        i.putExtra(PlayerActivity.EXTRA_SUB_LANGS, strings(call.getArray("subtitleLangs", new JSArray())));
        i.putExtra(PlayerActivity.EXTRA_ALWAYS_SUBS, Boolean.TRUE.equals(call.getBoolean("alwaysSubs", false)));
        // IPTV external subtitles (films & episodes only; old web omits subtitlesSupported/autoMatchSupported -> stays false)
        i.putExtra(PlayerActivity.EXTRA_SUBTITLES_SUPPORTED, Boolean.TRUE.equals(call.getBoolean("subtitlesSupported", false)));
        i.putExtra(PlayerActivity.EXTRA_AUTO_MATCH_SUPPORTED, Boolean.TRUE.equals(call.getBoolean("autoMatchSupported", false)));
        i.putExtra(PlayerActivity.EXTRA_EXT_SUB_RESTORING, Boolean.TRUE.equals(call.getBoolean("extSubRestoring", false)));
        i.putExtra(PlayerActivity.EXTRA_START_OFFSET_MS, num(call, "startOffsetMs"));
        if (call.getData().has("altChannels")) {
            JSArray pre = call.getArray("altChannels", new JSArray());
            java.util.List<String> pIds = new java.util.ArrayList<>();
            java.util.List<String> pNames = new java.util.ArrayList<>();
            for (int k = 0; k < pre.length(); k++) {
                org.json.JSONObject a = pre.optJSONObject(k);
                if (a == null || a.optString("id").isEmpty()) continue;
                pIds.add(a.optString("id"));
                pNames.add(a.optString("name", a.optString("id")));
            }
            i.putExtra(PlayerActivity.EXTRA_PRE_ALT_IDS, pIds.toArray(new String[0]));
            i.putExtra(PlayerActivity.EXTRA_PRE_ALT_NAMES, pNames.toArray(new String[0]));
        }
        getContext().startActivity(i);
    }

    /** From the player as it closes: answers the open() of [session] (a replaced one was answered already). */
    static void closed(int session, Intent data) {
        PluginCall call;
        synchronized (lock) {
            if (session != openSession || openCall == null) return;
            call = openCall;
            openCall = null;
        }
        JSObject ret = new JSObject();
        ret.put("reason", stringOr(data.getStringExtra(PlayerActivity.RESULT_REASON), "back"));
        String ch = data.getStringExtra(PlayerActivity.RESULT_CHANNEL_ID);
        if (ch != null) ret.put("channelId", ch);
        ret.put("positionMs", data.getLongExtra(PlayerActivity.RESULT_POSITION_MS, 0));
        ret.put("durationMs", data.getLongExtra(PlayerActivity.RESULT_DURATION_MS, 0));
        String error = data.getStringExtra(PlayerActivity.RESULT_ERROR);
        if (error != null) {
            ret.put("error", error);
            ret.put("errorCode", stringOr(data.getStringExtra(PlayerActivity.RESULT_ERROR_CODE), ""));
            ret.put("httpStatus", data.getIntExtra(PlayerActivity.RESULT_HTTP_STATUS, 0));
            String iptvError = data.getStringExtra(PlayerActivity.RESULT_IPTV_ERROR);
            if (iptvError != null) ret.put("iptvError", iptvError);
        }
        call.resolve(ret);
    }

    /**
     * The web app's answer to a "needUrl" event: {requestId, url?, mime?, error?}. A missing url (with error) tells the
     * player that link can't be had (failover tries the next alternate).
     */
    @PluginMethod
    public void provideUrl(PluginCall call) {
        Integer id = call.getInt("requestId");
        String url = call.getString("url");
        String mime = call.getString("mime");
        String error = call.getString("error");
        PlayerActivity a = PlayerActivity.instance.get();
        if (id == null || a == null) {
            call.resolve();
            return;
        }
        a.runOnUiThread(() -> a.onProvidedUrl(id, url, mime, error));
        call.resolve();
    }

    /**
     * {text, spoiler?}: a note over the open player (spoiler: dropped while it plays from kick-off or a recording) (a toast; a notification in the mini player), for web cards the native
     * activity would hide (kick-off, full time). Resolves {shown: false} when no player is open.
     */
    @PluginMethod
    public void notice(PluginCall call) {
        String text = call.getString("text");
        PlayerActivity a = PlayerActivity.instance.get();
        JSObject r = new JSObject();
        if (text == null || text.isEmpty() || a == null || a.isFinishing()) {
            r.put("shown", false);
            call.resolve(r);
            return;
        }
        boolean spoiler = Boolean.TRUE.equals(call.getBoolean("spoiler", false));
        a.runOnUiThread(() -> a.notice(text, spoiler));
        r.put("shown", true);
        call.resolve(r);
    }

    /**
     * {marksMs: number[], skip: [{kind, s, e}] (seconds), hasNext?}: the film's / episode's chapters once the server has read
     * them (TV parity §5): marks on the seek bar and a Skip intro / recap / credits button. Resolves {shown: false} when no
     * player is open.
     */
    @PluginMethod
    public void chapters(PluginCall call) {
        PlayerActivity a = PlayerActivity.instance.get();
        JSObject r = new JSObject();
        String want = call.getString("openId", "");
        // Another open's chapters (the mini player's title while a new one opens, or an old open after a reopen): refused, the web asks again
        if (a == null || a.isFinishing() || (want != null && !want.isEmpty() && !want.equals(a.openId))) {
            r.put("shown", false);
            call.resolve(r);
            return;
        }
        JSArray m = call.getArray("marksMs");
        long[] marks = new long[m == null ? 0 : m.length()];
        int n = 0;
        for (int k = 0; m != null && k < m.length(); k++) {
            long v = m.optLong(k, -1L);
            if (v > 0) marks[n++] = v;
        }
        final long[] marksOut = java.util.Arrays.copyOf(marks, n);
        final java.util.List<PlayerActivity.SkipSeg> segs = new java.util.ArrayList<>();
        JSArray sk = call.getArray("skip");
        for (int k = 0; sk != null && k < sk.length(); k++) {
            org.json.JSONObject o = sk.optJSONObject(k);
            if (o == null) continue;
            String kind = o.optString("kind", "");
            double s = o.optDouble("s", Double.NaN);
            double e = o.optDouble("e", Double.NaN);
            if (!("intro".equals(kind) || "recap".equals(kind) || "credits".equals(kind)) || Double.isNaN(s) || Double.isNaN(e) || e <= s) continue;
            segs.add(new PlayerActivity.SkipSeg(kind, Math.round(s * 1000), Math.round(e * 1000)));
        }
        final boolean hasNext = Boolean.TRUE.equals(call.getBoolean("hasNext", false));
        a.runOnUiThread(() -> a.setChapters(marksOut, segs, hasNext));
        r.put("shown", true);
        call.resolve(r);
    }

    /**
     * {openId, subId?, label?, active?, restoring?, shiftMs?, busy?, unavailable?, cues?: [{startMs, endMs, text}]}:
     * updates the open player's external subtitle state and cues. Refuses mismatched or empty openId ({shown: false}).
     */
    @PluginMethod
    public void setSubtitles(PluginCall call) {
        PlayerActivity a = PlayerActivity.instance.get();
        JSObject r = new JSObject();
        String want = call.getString("openId", "");
        if (a == null || a.isFinishing() || want == null || want.isEmpty() || !want.equals(a.openId)) {
            r.put("shown", false);
            call.resolve(r);
            return;
        }
        final String subId = call.getString("subId");
        final String label = call.getString("label");
        final boolean active = Boolean.TRUE.equals(call.getBoolean("active", false));
        final boolean restoring = Boolean.TRUE.equals(call.getBoolean("restoring", false));
        final boolean hasShift = call.getData().has("shiftMs") && !call.getData().isNull("shiftMs");
        final long shiftMs = hasShift ? num(call, "shiftMs") : 0L;
        final boolean busy = Boolean.TRUE.equals(call.getBoolean("busy", false));
        final boolean unavailable = Boolean.TRUE.equals(call.getBoolean("unavailable", false));
        final boolean autoMatchUnavailable = Boolean.TRUE.equals(call.getBoolean("autoMatchUnavailable", false));
        final java.util.List<IptvSubCues.TimedCue> cues;
        if (call.getData().has("cues") && !call.getData().isNull("cues")) {
            JSArray arr = call.getArray("cues");
            if (arr != null && arr.length() > IptvSubCues.MAX_CUES) {
                a.runOnUiThread(() -> a.refuseExternalSubtitles(IptvSubCues.TOO_LARGE_MESSAGE));
                r.put("shown", true);
                call.resolve(r);
                return;
            }
            int count = arr == null ? 0 : arr.length();
            java.util.List<IptvSubCues.TimedCue> parsed = new java.util.ArrayList<>(count);
            int totalChars = 0;
            for (int k = 0; k < count; k++) {
                org.json.JSONObject o = arr.optJSONObject(k);
                if (o == null) continue;
                long s = o.optLong("startMs", -1L);
                long e = o.optLong("endMs", -1L);
                String text = o.optString("text", "");
                IptvSubCues.TimedCue cue = IptvSubCues.TimedCue.fromRaw(s, e, text);
                if (cue == null) continue;
                totalChars += cue.text.length();
                if (parsed.size() >= IptvSubCues.MAX_CUES || totalChars > IptvSubCues.MAX_TOTAL_TEXT_CHARS) {
                    a.runOnUiThread(() -> a.refuseExternalSubtitles(IptvSubCues.TOO_LARGE_MESSAGE));
                    r.put("shown", true);
                    call.resolve(r);
                    return;
                }
                parsed.add(cue);
            }
            cues = parsed;
        } else {
            cues = null;
        }
        a.runOnUiThread(() -> a.setExternalSubtitles(subId, label, active, restoring, hasShift, shiftMs, busy, unavailable, autoMatchUnavailable, cues));
        r.put("shown", true);
        call.resolve(r);
    }

    // Updates the native calm auto-match panel or commands a safe reopen after canReopen + reopenAfterMs.
    // Bound to openId; empty openId acts as a no-op support probe ({shown: false}).
    @PluginMethod
    public void setAutoMatch(PluginCall call) {
        PlayerActivity a = PlayerActivity.instance.get();
        JSObject r = new JSObject();
        String want = call.getString("openId", "");
        if (a == null || a.isFinishing() || want == null || want.isEmpty() || !want.equals(a.openId)) {
            r.put("shown", false);
            call.resolve(r);
            return;
        }
        final String phase = clip(call.getString("phase", "idle"), 32);
        final double progress = call.getData().optDouble("progress", 0.0);
        final String etaText = clip(call.getString("etaText"), 120);
        final boolean canCancel = Boolean.TRUE.equals(call.getBoolean("canCancel", false));
        final boolean cancelling = Boolean.TRUE.equals(call.getBoolean("cancelling", false));
        final String url = call.getString("url");
        final String mime = clip(call.getString("mime"), 120);
        final long startOffsetMs = num(call, "startOffsetMs");
        final String error = clip(call.getString("error"), MAX_ERROR_CHARS);
        a.runOnUiThread(() -> a.setSubAutoMatch(phase, progress, etaText, canCancel, cancelling, url, mime, startOffsetMs, error));
        r.put("shown", true);
        call.resolve(r);
    }

    /**
     * {openId, seq, language, languages: [{code, label}], status, results?: [{id, name, meta}], error?, unavailable?}:
     * feeds the native "Find subtitles" dialog from the web side. Bound to openId.
     */
    @PluginMethod
    public void subtitleSearchResults(PluginCall call) {
        PlayerActivity a = PlayerActivity.instance.get();
        JSObject r = new JSObject();
        String want = call.getString("openId", "");
        if (a == null || a.isFinishing() || want == null || want.isEmpty() || !want.equals(a.openId)) {
            r.put("shown", false);
            call.resolve(r);
            return;
        }
        Integer seqObj = call.getInt("seq", 0);
        final int seq = seqObj == null ? 0 : seqObj.intValue();
        final String language = clip(call.getString("language", "eng"), MAX_LANG_CODE_CHARS);
        final String status = clip(call.getString("status", "error"), 32);
        final String error = clip(call.getString("error"), MAX_ERROR_CHARS);
        final boolean unavailable = Boolean.TRUE.equals(call.getBoolean("unavailable", false));

        final java.util.List<IptvSubController.LangChoice> languages = new java.util.ArrayList<>();
        JSArray langArr = call.getArray("languages");
        for (int k = 0; langArr != null && k < langArr.length() && languages.size() < MAX_SEARCH_LANGUAGES; k++) {
            org.json.JSONObject o = langArr.optJSONObject(k);
            if (o == null) continue;
            String code = clip(o.optString("code", ""), MAX_LANG_CODE_CHARS);
            String label = clip(o.optString("label", code), MAX_LANG_LABEL_CHARS);
            if (!code.isEmpty()) languages.add(new IptvSubController.LangChoice(code, label));
        }

        final java.util.List<IptvSubController.SearchItem> items = new java.util.ArrayList<>();
        JSArray resArr = call.getArray("results");
        for (int k = 0; resArr != null && k < resArr.length() && items.size() < MAX_SEARCH_RESULTS; k++) {
            org.json.JSONObject o = resArr.optJSONObject(k);
            if (o == null) continue;
            String id = clip(o.optString("id", ""), MAX_RESULT_ID_CHARS);
            String name = clip(o.optString("name", ""), MAX_RESULT_NAME_CHARS);
            String meta = clip(o.optString("meta", ""), MAX_RESULT_META_CHARS);
            if (!id.isEmpty() && !name.isEmpty()) items.add(new IptvSubController.SearchItem(id, name, meta));
        }

        a.runOnUiThread(() -> a.setSubtitleSearchResults(seq, language, languages, status, items, error, unavailable));
        r.put("shown", true);
        call.resolve(r);
    }

    /**
     * A whole number from the call, whatever JSON number type arrived. PluginCall.getLong only accepts a java.lang.Long, but
     * org.json hands back an Integer for any whole number that fits 32 bits (and a Double for a fraction), so getLong silently
     * returned the default for every realistic resume position and programme time. JSONObject.optLong coerces Integer, Long,
     * Double and numeric strings; a missing or null value gives 0.
     */
    private static long num(PluginCall call, String name) {
        return call.getData().optLong(name, 0L);
    }

    private static String[] strings(JSArray a) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int k = 0; k < a.length(); k++) {
            String s = a.optString(k, "");
            if (!s.isEmpty()) out.add(s);
        }
        return out.toArray(new String[0]);
    }

    /** From the player activity: a JS event ("progress", "playerError", "needUrl", "failover"). */
    void emit(String event, JSObject data) {
        notifyListeners(event, data);
    }

    /** ISO-8601 ("2026-10-31T18:00:00Z", offsets allowed) or epoch seconds -> epoch ms; 0 when absent or unreadable. */
    static long isoMs(String v) {
        if (v == null || v.isEmpty()) return 0L;
        try {
            return Long.parseLong(v) * 1000L;
        } catch (NumberFormatException ignored) {
            // ISO below
        }
        // minSdk 24: no java.time; "2026-10-31T18:00:00Z" / "...+01:00", fractional seconds dropped
        String t = v.replaceAll("\\.\\d+", "").replaceAll("Z$", "+00:00");
        try {
            java.util.Date d = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US).parse(t);
            return d == null ? 0L : d.getTime();
        } catch (java.text.ParseException e) {
            return 0L;
        }
    }

    private static String clip(String s, int max) {
        if (s == null) return null;
        String trimmed = s.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private static String stringOr(String s, String fallback) {
        return s == null ? fallback : s;
    }
}
