package com.jellytip.phone;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure rules (no Android classes, unit tested) for what the player does when a stream link answers an HTTP error.
 * Mirrors the TV's IptvRules.linkFailure and the web's streamRecovery: 410 stale and 403 expired/stale mean "ask for a
 * fresh link for the same channel"; 503 busy_closing means "the previous stream is still closing: wait, retry the
 * same link". Anything else (409 / max_connections included) keeps the base behaviour: FAILOVER.
 */
final class IptvLinkRules {
    private IptvLinkRules() {}

    enum Action {
        /** Ask the web app for a fresh link for the SAME channel. */
        RENEW,
        /** Wait and retry the SAME link (bounded backoff); never a failover, never a channel failure. */
        RETRY_SAME,
        /** An ordinary failure: the existing path (the event's next channel, else close with the error). */
        FAILOVER
    }

    enum Wait {
        /** No stream data source is open: the next stream may start. */
        OPEN,
        /** Some are still open (a stalled read can hold its socket until the read timeout): check again shortly. */
        WAIT,
        /** Still open after the bound: do NOT open another stream. */
        GIVE_UP
    }

    /** Never open a stream while one is open; after the bound give up instead of opening anyway. */
    static Wait waitDecision(int openStreams, long remainingMs) {
        if (openStreams <= 0) return Wait.OPEN;
        return remainingMs <= 0 ? Wait.GIVE_UP : Wait.WAIT;
    }

    /** Waits before each same-link retry after busy_closing; its length is the retry bound. */
    static final long[] BUSY_BACKOFF_MS = {1_000, 2_000, 4_000};

    private static final Pattern CODE = Pattern.compile("\"code\"\\s*:\\s*\"([^\"]*)\"");

    /** [status] is the HTTP status (0 or less = no HTTP answer); [code] the X-Iptv-Error / JSON code, or null. */
    static Action classify(int status, String code) {
        if (status <= 0) return Action.FAILOVER;
        if (status == 503 && "busy_closing".equals(code)) return Action.RETRY_SAME;
        if (status == 410 || (status == 403 && ("expired".equals(code) || "stale".equals(code)))) return Action.RENEW;
        return Action.FAILOVER;
    }

    /** The server's code: the header when present, else the "code" of its JSON body. */
    static String codeOf(String headerValue, byte[] body) {
        if (headerValue != null && !headerValue.isEmpty()) return headerValue;
        if (body == null || body.length == 0) return null;
        Matcher m = CODE.matcher(new String(body, 0, Math.min(body.length, 2_048), StandardCharsets.UTF_8));
        return m.find() ? m.group(1) : null;
    }
}
