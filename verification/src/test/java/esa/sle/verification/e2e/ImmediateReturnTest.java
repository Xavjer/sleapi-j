package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;

/**
 * Finding F10: a return that arrives while the user's invoke call is still on its way back through
 * the API must be delivered, not discarded as unsolicited.
 * <p>
 * The provider answers GET-PARAMETER inside the API, within about a millisecond, so every round
 * trip here races the user's own bookkeeping. Before the fix, about one return in twenty was lost
 * on a fast machine; 300 round trips then fail with near certainty.
 */
@Timeout(120)
class ImmediateReturnTest
{
    private static final SLE_ApplicationIdentifier RAF = SLE_ApplicationIdentifier.sleAI_rtnAllFrames;

    private static final int ROUND_TRIPS = 300;

    @TempDir
    Path dir;

    @Test
    void everyGetParameterReturnReachesTheUser() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleNode userNode = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            SleNode.ServiceInstance provider = RafEndToEndTest.providerInstance(providerNode, 5);
            SleNode.ServiceInstance user = userNode.create(RAF, 5, userNode.siiFor(RAF, 5));
            user.configCompleted();

            Flows.bind(t, provider, user);
            for (int i = 0; i < ROUND_TRIPS; i++)
            {
                IRAF_GetParameter gp = user.op(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter);
                gp.setRequestedParameter(RAF_ParameterName.rafPN_bufferSize);
                user.invoke(gp);
                assertEquals(SLE_Result.sleRES_positive, user.events.expectReturn(SLE_OpType.sleOT_getParameter).getResult(),
                             "GET-PARAMETER " + i);
            }
            Flows.unbind(t, provider, user);
            userNode.destroy(user);
            providerNode.destroy(provider);
        }
    }
}
