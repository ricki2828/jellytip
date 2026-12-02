package com.jellytip.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class IptvLinkRulesTest {
    @Test
    public void busyClosingRetriesTheSameLink() {
        assertEquals(IptvLinkRules.Action.RETRY_SAME, IptvLinkRules.classify(503, "busy_closing"));
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(503, null));
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(503, "provider_unreachable"));
    }

    @Test
    public void staleOrExpiredRenews() {
        assertEquals(IptvLinkRules.Action.RENEW, IptvLinkRules.classify(410, null));
        assertEquals(IptvLinkRules.Action.RENEW, IptvLinkRules.classify(410, "stale"));
        assertEquals(IptvLinkRules.Action.RENEW, IptvLinkRules.classify(403, "expired"));
        assertEquals(IptvLinkRules.Action.RENEW, IptvLinkRules.classify(403, "stale"));
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(403, null));
    }

    @Test
    public void fullAndOthersFailOver() {
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(409, null));
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(503, "max_connections"));
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(404, null));
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(500, null));
        assertEquals(IptvLinkRules.Action.FAILOVER, IptvLinkRules.classify(0, null));
    }

    @Test
    public void neverOpensWhileAStreamIsOpen() {
        assertEquals(IptvLinkRules.Wait.OPEN, IptvLinkRules.waitDecision(0, 5_000));
        assertEquals(IptvLinkRules.Wait.OPEN, IptvLinkRules.waitDecision(0, 0));
        assertEquals(IptvLinkRules.Wait.WAIT, IptvLinkRules.waitDecision(1, 5_000));
        assertEquals(IptvLinkRules.Wait.WAIT, IptvLinkRules.waitDecision(2, 1));
        assertEquals(IptvLinkRules.Wait.GIVE_UP, IptvLinkRules.waitDecision(1, 0));
        assertEquals(IptvLinkRules.Wait.GIVE_UP, IptvLinkRules.waitDecision(3, -10));
    }

    @Test
    public void codeComesFromHeaderThenBody() {
        byte[] body = "{\"code\":\"busy_closing\"}".getBytes(StandardCharsets.UTF_8);
        assertEquals("expired", IptvLinkRules.codeOf("expired", body));
        assertEquals("busy_closing", IptvLinkRules.codeOf(null, body));
        assertEquals("busy_closing", IptvLinkRules.codeOf("", body));
        assertNull(IptvLinkRules.codeOf(null, null));
        assertNull(IptvLinkRules.codeOf(null, "not json".getBytes(StandardCharsets.UTF_8)));
    }
}
