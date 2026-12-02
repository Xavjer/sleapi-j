package esa.sle.impl.eapi.bld;

import esa.sle.impl.api.apiop.sleop.EE_SLE_OpFactory;
import esa.sle.impl.api.apipx.pxcs.EE_APIPX_Binder;
import esa.sle.impl.api.apipx.pxcs.EE_APIPX_ReportTrace;
import esa.sle.impl.api.apipx.pxspl.EE_APIPX_Proxy;
import esa.sle.impl.api.apipx.pxtml.EE_APIPX_Listener;
import esa.sle.impl.api.apise.slese.EE_APISE_Database;
import esa.sle.impl.api.apise.slese.EE_APISE_ServiceElement;
import esa.sle.impl.api.apiut.EE_SLE_UtilityFactory;
import esa.sle.impl.eapi.dcw.EE_DCW_DownCallWrapper;
import esa.sle.impl.eapi.dfl.EE_DFL_DefaultLogger;

/**
 * The static registries of the implementation hold one object of each kind per API instance,
 * under the instance key. A builder that shut down releases its key from all of them (roadmap
 * P3.4): before, every closed instance stayed reachable, and an instance started again under the
 * same key got the factories of the old one, with their reporter and time source.
 */
final class ESLE_InstanceRegistries
{
    private ESLE_InstanceRegistries()
    {
    }

    static void release(String instanceKey)
    {
        EE_APIPX_Proxy.release(instanceKey);
        EE_APIPX_Binder.release(instanceKey);
        EE_APIPX_Listener.release(instanceKey);
        EE_APIPX_ReportTrace.release(instanceKey);
        EE_APISE_ServiceElement.release(instanceKey);
        EE_APISE_Database.resetDb(instanceKey);
        EE_DCW_DownCallWrapper.release(instanceKey);
        EE_DFL_DefaultLogger.releaseInstance(instanceKey);
        EE_SLE_OpFactory.release(instanceKey);
        EE_SLE_UtilityFactory.release(instanceKey);
    }
}
