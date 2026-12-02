package esa.sle.impl.eapi.dcw;

import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * F37: the down call wrapper kept its service instances in a TreeMap ordered by their hash code,
 * which changed with their flushing state. An instance whose state changed was no longer found,
 * and its events reached the application without their service instance (harness procedure
 * control-v2/SPR-1254 showed it once the hash codes fell that way).
 */
class EE_DCW_DownCallWrapperTest
{
    @Test
    void anInstanceIsFoundAfterItsStateChanged() throws ReflectiveOperationException
    {
        EE_DCW_DownCallWrapper dcw = EE_DCW_DownCallWrapper.getDCW("dcw-test");
        try
        {
            EE_DCW_EventDispatcher dispatcher = new EE_DCW_EventDispatcher();
            List<EE_DCW_ServiceInstance> instances = new ArrayList<>();
            for (int i = 0; i < 50; i++)
            {
                EE_DCW_ServiceInstance si = new EE_DCW_ServiceInstance(5, dispatcher, null, 10);
                instances.add(si);
                dcw.manages.put(si, si);
            }
            Field flushing = EE_DCW_ServiceInstance.class.getDeclaredField("flushingState");
            flushing.setAccessible(true);
            for (int i = 0; i < instances.size(); i += 2)
            {
                flushing.setBoolean(instances.get(i), true);
            }
            for (EE_DCW_ServiceInstance si : instances)
            {
                assertSame(si, dcw.manages.get(si));
            }
        }
        finally
        {
            EE_DCW_DownCallWrapper.release("dcw-test");
        }
    }
}
