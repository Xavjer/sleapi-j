package esa.sle.verification.e2e;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_UnbindReason;

/**
 * F22: a user that binds again as soon as it has the UNBIND return. The service instance used
 * to clean up after telling the application, so a BIND sent from the application in between
 * went out with the old sequence count and was dropped by the proxy, or its return was later
 * discarded as unsolicited; within a few rounds an association hung in 'bind pending'.
 */
@Timeout(120)
class RebindTest
{
    private static final int ROUNDS = 30;

    @TempDir
    Path dir;

    @Test
    void bindAgainRightAfterUnbind() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleNode userNode = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            SleNode.ServiceInstance provider = RafEndToEndTest.providerInstance(providerNode, 5);
            SleNode.ServiceInstance user = userNode.create(SLE_ApplicationIdentifier.sleAI_rtnAllFrames, 5,
                                                           userNode.sii(provider.sii()));
            user.configCompleted();
            for (int round = 0; round < ROUNDS; round++)
            {
                user.invoke(user.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
                ISLE_Bind bind = bindAtProvider(provider, user, round);
                bind.setPositiveResult();
                provider.respond(bind);
                user.events.expectReturn(SLE_OpType.sleOT_bind);

                ISLE_Unbind unbind = user.op(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
                unbind.setUnbindReason(SLE_UnbindReason.sleUBR_suspend);
                user.invoke(unbind);
                ISLE_Unbind received = provider.events.expectInvoke(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
                received.setPositiveResult();
                provider.respond(received);
                user.events.expectReturn(SLE_OpType.sleOT_unbind);
                // both applications count from 1 in the next association
                provider.restartCounting();
                user.restartCounting();
            }
        }
    }

    /**
     * The BIND at the provider. F43: once in CI (virtual threads) it never arrived, with nothing in
     * the log; a failure now says what the user side saw meanwhile.
     */
    private static ISLE_Bind bindAtProvider(SleNode.ServiceInstance provider, SleNode.ServiceInstance user, int round)
    {
        try
        {
            return provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
        }
        catch (AssertionError e)
        {
            String seen = user.events.poll(Duration.ZERO).map(EventSink::details).orElse("nothing");
            return Assertions.fail(e.getMessage() + "\nround " + round + ", user state " + user.state()
                                   + ", user side saw: " + seen, e);
        }
    }
}
