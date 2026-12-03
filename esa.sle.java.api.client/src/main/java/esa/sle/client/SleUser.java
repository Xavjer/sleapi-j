package esa.sle.client;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iapl.ISLE_ServiceInform;
import ccsds.sle.api.isle.ise.ISLE_SIAdmin;
import ccsds.sle.api.isle.it.SLE_AppRole;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_BindRole;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;

/**
 * The user side of the SLE API, started from a {@link SleConfig}: no configuration files, reporter
 * or time source to provide (the API's messages go to {@code System.Logger}, see
 * {@code ESLE_LoggingReporter}). Closing it releases its service instances and stops the API.
 *
 * <pre>{@code
 * try (SleUser sle = SleUser.start(config);
 *      RafUser raf = sle.raf("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1"))
 * {
 *     raf.onData(frame -> ...);
 *     raf.bind().join();
 *     raf.start(RafStart.allFrames()).join();
 *     ...
 * }
 * }</pre>
 */
public final class SleUser implements AutoCloseable
{
    private final SleConfig config;

    private final ApiInstance api;

    private final List<SleServiceInstance> instances = new CopyOnWriteArrayList<>();

    private volatile boolean closed;

    private SleUser(SleConfig config, ApiInstance api)
    {
        this.config = config;
        this.api = api;
    }

    public static SleUser start(SleConfig config)
    {
        Objects.requireNonNull(config, "config");
        return new SleUser(config, ApiInstance.start(config, ApiConfigText::user, SLE_BindRole.sleBR_initiator));
    }

    /** A RAF service instance with the defaults of {@link InstanceConfig#of(String)}; not yet bound. */
    public RafUser raf(String sii)
    {
        return raf(InstanceConfig.of(sii));
    }

    /** A RAF service instance; configured, not yet bound. */
    public RafUser raf(InstanceConfig config)
    {
        return add(new RafUser(this, resolve(config)));
    }

    /** An RCF service instance with the defaults of {@link InstanceConfig#of(String)}; not yet bound. */
    public RcfUser rcf(String sii)
    {
        return rcf(InstanceConfig.of(sii));
    }

    /** An RCF service instance; configured, not yet bound. */
    public RcfUser rcf(InstanceConfig config)
    {
        return add(new RcfUser(this, resolve(config)));
    }

    /** A ROCF service instance with the defaults of {@link InstanceConfig#of(String)}; not yet bound. */
    public RocfUser rocf(String sii)
    {
        return rocf(InstanceConfig.of(sii));
    }

    /** A ROCF service instance; configured, not yet bound. Versions 1, 2, 4 and 5 exist. */
    public RocfUser rocf(InstanceConfig config)
    {
        return add(new RocfUser(this, resolve(config)));
    }

    /** A CLTU service instance with the defaults of {@link InstanceConfig#of(String)}; not yet bound. */
    public CltuUser cltu(String sii)
    {
        return cltu(InstanceConfig.of(sii));
    }

    /** A CLTU service instance; configured, not yet bound. */
    public CltuUser cltu(InstanceConfig config)
    {
        return add(new CltuUser(this, resolve(config)));
    }

    /** An FSP service instance with the defaults of {@link InstanceConfig#of(String)}; not yet bound. */
    public FspUser fsp(String sii)
    {
        return fsp(InstanceConfig.of(sii));
    }

    /** An FSP service instance; configured, not yet bound. Versions 1, 2, 4 and 5 exist. */
    public FspUser fsp(InstanceConfig config)
    {
        return add(new FspUser(this, resolve(config)));
    }

    private InstanceConfig resolve(InstanceConfig config)
    {
        checkOpen();
        return config.resolvedIn(this.config);
    }

    private <T extends SleServiceInstance> T add(T instance)
    {
        this.instances.add(instance);
        return instance;
    }

    public SleConfig config()
    {
        return this.config;
    }

    /** Releases every service instance (aborting its association if any) and stops the API. */
    @Override
    public void close()
    {
        if (this.closed)
        {
            return;
        }
        this.closed = true;
        for (SleServiceInstance instance : this.instances)
        {
            instance.close();
        }
        this.api.close();
    }

    // ---------------------------------------------------------------- for the service instances

    ISLE_UtilFactory util()
    {
        return this.api.builder.getUtilFactory();
    }

    ISLE_SIAdmin createServiceInstance(SLE_ApplicationIdentifier service, int version, ISLE_ServiceInform inform)
    {
        InstanceConfig.checkVersion(service, version);
        try
        {
            return this.api.builder.getSIFactory()
                    .createServiceInstance(ISLE_SIAdmin.class, service, version, SLE_AppRole.sleAR_user, inform);
        }
        catch (SleApiException e)
        {
            throw new SleException("create " + service + " version " + version, e.getHResult().toString(), e);
        }
    }

    void release(SleServiceInstance instance, ISLE_SIAdmin admin)
    {
        this.instances.remove(instance);
        try
        {
            this.api.builder.getSIFactory().destroyServiceInstance(admin);
        }
        catch (SleApiException e)
        {
            // already released, or still bound after a failed abort: the API cleans up on shutdown
        }
    }

    private void checkOpen()
    {
        if (this.closed)
        {
            throw new IllegalStateException("closed");
        }
    }
}
