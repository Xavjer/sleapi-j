package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_PeerAbort;
import ccsds.sle.api.isle.ise.ISLE_SIAdmin;
import ccsds.sle.api.isle.ise.ISLE_SIFactory;
import ccsds.sle.api.isle.ise.ISLE_SIOpFactory;
import ccsds.sle.api.isle.ise.ISLE_ServiceInitiate;
import ccsds.sle.api.isle.it.SLE_AppRole;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_BindRole;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_PeerAbortDiagnostic;
import ccsds.sle.api.isle.it.SLE_SIState;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;
import esa.sle.impl.eapi.bld.ESLE_APIBuilder;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.RecordingReporter;
import esa.sle.verification.support.Sii;
import esa.sle.verification.support.TestTimeSource;
import esa.sle.impl.ifs.gen.EE_ConfigSource;
import java.io.IOException;
import java.nio.file.Files;

/**
 * One SLE API instance (user or provider) with its own instance key, as the multi-instance
 * test harness ({@code MTHApiexe}) uses them.
 */
final class SleNode implements AutoCloseable
{
    private static final AtomicInteger INSTANCES = new AtomicInteger();

    /** Nodes alive right now, so a timeout anywhere can show what every API instance reported. */
    private static final List<SleNode> ACTIVE = new java.util.concurrent.CopyOnWriteArrayList<>();

    final String name;

    final SLE_AppRole role;

    final RecordingReporter reporter;

    private final ESLE_APIBuilder builder;

    private final List<ServiceInstance> instances = new ArrayList<>();

    /** A created service instance with the interfaces tests need. */
    final class ServiceInstance
    {
        final ISLE_SIAdmin admin;

        final ISLE_ServiceInitiate initiate;

        final ISLE_SIOpFactory ops;

        final EventSink events;

        private long seq = 1;

        private ServiceInstance(ISLE_SIAdmin admin, EventSink events)
        {
            this.admin = admin;
            this.initiate = admin.queryInterface(ISLE_ServiceInitiate.class);
            this.ops = admin.queryInterface(ISLE_SIOpFactory.class);
            this.events = events;
        }

        <T extends ccsds.sle.api.isle.iop.ISLE_Operation> T op(Class<T> iid, SLE_OpType type) throws SleApiException
        {
            return this.ops.createOperation(iid, type);
        }

        void invoke(ccsds.sle.api.isle.iop.ISLE_Operation op) throws SleApiException
        {
            this.initiate.initiateOpInvoke(op, this.seq++);
        }

        void respond(ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation op) throws SleApiException
        {
            this.initiate.initiateOpReturn(op, this.seq++);
        }

        /** After UNBIND or an abort the API expects the next association to count from 1 again. */
        void restartCounting()
        {
            this.seq = 1;
        }

        SLE_SIState state()
        {
            return this.initiate.getSIState();
        }

        /** The service instance identifier in ASCII form, for peers outside this API. */
        String sii()
        {
            return this.admin.getServiceInstanceIdentifier().getAsciiForm();
        }

        /** configCompleted() with the API's own alarm messages in the failure. */
        void configCompleted()
        {
            try
            {
                this.admin.configCompleted();
            }
            catch (SleApiException e)
            {
                throw new AssertionError(SleNode.this.name + " configCompleted: " + e.getHResult() + " "
                                         + SleNode.this.reporter.records(), e);
            }
        }
    }

    private SleNode(String name, SLE_AppRole role, Path seConfig, Path proxyConfig)
    {
        this(name, role, EE_ConfigSource.file(seConfig.toString()), EE_ConfigSource.file(proxyConfig.toString()));
    }

    private SleNode(String name, SLE_AppRole role, EE_ConfigSource seConfig, EE_ConfigSource proxyConfig)
    {
        this.name = name;
        this.role = role;
        this.reporter = new RecordingReporter(name);
        this.builder = ESLE_APIBuilder.getESLEAPIBuilder(name);
        SLE_BindRole bindRole = role == SLE_AppRole.sleAR_provider ? SLE_BindRole.sleBR_responder : SLE_BindRole.sleBR_initiator;
        HRESULT rc = this.builder.initialise(seConfig, proxyConfig, this.reporter, bindRole, new TestTimeSource());
        assertEquals(HRESULT.S_OK, rc, () -> name + " initialise: " + this.reporter.records());
        rc = this.builder.start();
        assertEquals(HRESULT.S_OK, rc, () -> name + " start: " + this.reporter.records());
        ACTIVE.add(this);
    }

    /** Everything all live API instances have logged, newest last. */
    static String reports()
    {
        StringBuilder b = new StringBuilder();
        for (SleNode node : ACTIVE)
        {
            node.reporter.records().forEach(r -> b.append("\n    ").append(r));
        }
        return b.toString();
    }

    static SleNode provider(Path dir, int port)
    {
        String name = "e2e-provider-" + INSTANCES.incrementAndGet();
        return new SleNode(name, SLE_AppRole.sleAR_provider, ConfigFiles.serviceElement(dir, name, true),
                           ConfigFiles.providerProxy(dir, name, port));
    }

    /**
     * A provider configured from text (P4.2 step B): the configuration files are read and
     * deleted before the builder starts.
     */
    static SleNode providerFromText(Path dir, int port) throws IOException
    {
        String name = "e2e-provider-" + INSTANCES.incrementAndGet();
        Path se = ConfigFiles.serviceElement(dir, name, true);
        Path proxy = ConfigFiles.providerProxy(dir, name, port);
        String seText = Files.readString(se);
        String proxyText = Files.readString(proxy);
        Files.delete(se);
        Files.delete(proxy);
        return new SleNode(name, SLE_AppRole.sleAR_provider, EE_ConfigSource.text(name + " service element", seText),
                           EE_ConfigSource.text(name + " proxy", proxyText));
    }

    /** A provider whose proxy file offers versions 1 to 5 only, as before version 6 existed (P8.1). */
    static SleNode providerUpToVersionFive(Path dir, int port) throws IOException
    {
        String name = "e2e-provider-" + INSTANCES.incrementAndGet();
        Path se = ConfigFiles.serviceElement(dir, name, true);
        Path proxy = ConfigFiles.providerProxy(dir, name, port);
        Files.writeString(proxy, Files.readString(proxy).replace("    6\n", ""));
        return new SleNode(name, SLE_AppRole.sleAR_provider, se, proxy);
    }

    static SleNode user(Path dir, int port, String ownPassword)
    {
        String name = "e2e-user-" + INSTANCES.incrementAndGet();
        return new SleNode(name, SLE_AppRole.sleAR_user, ConfigFiles.serviceElement(dir, name, false),
                           ConfigFiles.userProxy(dir, name, port, ownPassword));
    }

    ISLE_UtilFactory util()
    {
        return this.builder.getUtilFactory();
    }

    ISLE_Time timeFromNow(long hours) throws SleApiException
    {
        ISLE_Time time = util().createTime(ISLE_Time.class);
        time.setCDS(CdsTime.of(LocalDateTime.now(ZoneOffset.UTC).plusHours(hours)));
        return time;
    }

    ISLE_SII sii(String ascii) throws SleApiException
    {
        ISLE_SII sii = util().createSII(ISLE_SII.class);
        sii.setAsciiForm(ascii);
        return sii;
    }

    /** The identifier the test harness uses for this service and version. */
    ISLE_SII siiFor(SLE_ApplicationIdentifier service, int version) throws SleApiException
    {
        return Sii.forService(util(), service, version);
    }

    /**
     * Creates a service instance with the common parameters set. Service specific parameters
     * are set by the caller before {@code configCompleted()}.
     */
    ServiceInstance create(SLE_ApplicationIdentifier service, int version, ISLE_SII sii) throws SleApiException
    {
        return create(service, version, sii, 30);
    }

    ServiceInstance create(SLE_ApplicationIdentifier service, int version, ISLE_SII sii, int returnTimeoutSeconds)
            throws SleApiException
    {
        ISLE_SIFactory factory = this.builder.getSIFactory();
        EventSink events = new EventSink(this.name);
        ISLE_SIAdmin admin = factory.createServiceInstance(ISLE_SIAdmin.class, service, version, this.role, events);
        admin.setServiceInstanceId(sii);
        admin.setPeerIdentifier(this.role == SLE_AppRole.sleAR_provider ? ConfigFiles.USER_ID : ConfigFiles.PROVIDER_ID);
        admin.setProvisionPeriod(timeFromNow(-1), timeFromNow(24));
        if (this.role == SLE_AppRole.sleAR_provider)
        {
            admin.setBindInitiative(SLE_AppRole.sleAR_user);
        }
        admin.setResponderPortIdentifier(ConfigFiles.PORT_NAME);
        admin.setReturnTimeout(returnTimeoutSeconds);
        ServiceInstance si = new ServiceInstance(admin, events);
        this.instances.add(si);
        return si;
    }

    void destroy(ServiceInstance si)
    {
        this.instances.remove(si);
        try
        {
            this.builder.getSIFactory().destroyServiceInstance(si.admin);
        }
        catch (SleApiException e)
        {
            // best effort; the test has already reported what matters
        }
    }

    @Override
    public void close()
    {
        for (ServiceInstance si : List.copyOf(this.instances))
        {
            if (si.state() != SLE_SIState.sleSIS_unbound)
            {
                try
                {
                    ISLE_PeerAbort abort = si.op(ISLE_PeerAbort.class, SLE_OpType.sleOT_peerAbort);
                    abort.setPeerAbortDiagnostic(SLE_PeerAbortDiagnostic.slePAD_operationalRequirement);
                    si.invoke(abort);
                }
                catch (SleApiException e)
                {
                    // best effort cleanup
                }
            }
            destroy(si);
        }
        ACTIVE.remove(this);
        this.builder.terminate();
        this.builder.shutdown();
    }
}
