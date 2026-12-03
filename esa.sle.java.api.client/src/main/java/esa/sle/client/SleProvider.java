package esa.sle.client;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iapl.ISLE_ServiceInform;
import ccsds.sle.api.isle.ise.ISLE_SIAdmin;
import ccsds.sle.api.isle.it.SLE_AppRole;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_BindRole;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;

/**
 * The provider side of the SLE API, started from a {@link SleConfig}: its responder ports are the
 * ports this application listens on (host {@code *} for every interface), its peers the users
 * that may bind. Closing it aborts what is bound, releases the service instances and stops the
 * API.
 *
 * <pre>{@code
 * try (SleProvider sle = SleProvider.start(config);
 *      RafProvider raf = sle.raf(InstanceConfig.of(sii), ReturnProviderSettings.timelyOnline()))
 * {
 *     raf.onStart(start -> Optional.empty());     // accept
 *     ... raf.transferData(frame) while the user is started ...
 * }
 * }</pre>
 */
public final class SleProvider implements AutoCloseable
{
    private final SleConfig config;

    private final ApiInstance api;

    private final List<ProviderInstance> instances = new CopyOnWriteArrayList<>();

    private volatile boolean closed;

    private SleProvider(SleConfig config, ApiInstance api)
    {
        this.config = config;
        this.api = api;
    }

    public static SleProvider start(SleConfig config)
    {
        Objects.requireNonNull(config, "config");
        return new SleProvider(config, ApiInstance.start(config, ApiConfigText::provider, SLE_BindRole.sleBR_responder));
    }

    public SleConfig config()
    {
        return this.config;
    }

    /** A RAF service instance that permits all frame qualities, ready for the user's BIND. */
    public RafProvider raf(InstanceConfig instance, ReturnProviderSettings settings)
    {
        return raf(instance, settings, EnumSet.allOf(RafStart.RequestedQuality.class));
    }

    /** A RAF service instance, ready for the user's BIND. */
    public RafProvider raf(InstanceConfig instance, ReturnProviderSettings settings,
                           Set<RafStart.RequestedQuality> permittedQualities)
    {
        return add(new RafProvider(this, resolve(instance), Objects.requireNonNull(settings, "settings"),
                                   permittedQualities));
    }

    /** An RCF service instance for the given channels, ready for the user's BIND. */
    public RcfProvider rcf(InstanceConfig instance, ReturnProviderSettings settings, Set<Gvcid> permittedChannels)
    {
        if (permittedChannels.isEmpty())
        {
            throw new IllegalArgumentException("no channel permitted");
        }
        return add(new RcfProvider(this, resolve(instance), Objects.requireNonNull(settings, "settings"),
                                   Set.copyOf(permittedChannels)));
    }

    /** A ROCF service instance, ready for the user's BIND. */
    public RocfProvider rocf(InstanceConfig instance, ReturnProviderSettings settings, RocfPermissions permissions)
    {
        return add(new RocfProvider(this, resolve(instance), Objects.requireNonNull(settings, "settings"),
                                    Objects.requireNonNull(permissions, "permissions")));
    }

    /** A CLTU service instance, ready for the user's BIND. */
    public CltuProvider cltu(InstanceConfig instance, CltuProviderSettings settings)
    {
        return add(new CltuProvider(this, resolve(instance), Objects.requireNonNull(settings, "settings")));
    }

    /** An FSP service instance, ready for the user's BIND. */
    public FspProvider fsp(InstanceConfig instance, FspProviderSettings settings)
    {
        return add(new FspProvider(this, resolve(instance), Objects.requireNonNull(settings, "settings")));
    }

    /** A RAF service instance as a service instance file describes it. */
    public RafProvider raf(ServiceInstanceFile.Raf instance)
    {
        return raf(instance.forProvider(), instance.settings(), instance.permittedQualities());
    }

    /** An RCF service instance as a service instance file describes it. */
    public RcfProvider rcf(ServiceInstanceFile.Rcf instance)
    {
        return rcf(instance.forProvider(), instance.settings(), instance.permittedChannels());
    }

    /** A ROCF service instance as a service instance file describes it. */
    public RocfProvider rocf(ServiceInstanceFile.Rocf instance)
    {
        return rocf(instance.forProvider(), instance.settings(), instance.permissions());
    }

    /** A CLTU service instance as a service instance file describes it. */
    public CltuProvider cltu(ServiceInstanceFile.Cltu instance)
    {
        return cltu(instance.forProvider(), instance.settings());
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
        for (ProviderInstance instance : this.instances)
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
                    .createServiceInstance(ISLE_SIAdmin.class, service, version, SLE_AppRole.sleAR_provider, inform);
        }
        catch (SleApiException e)
        {
            throw new SleException("create " + service + " version " + version, e.getHResult().toString(), e);
        }
    }

    void release(ProviderInstance instance, ISLE_SIAdmin admin)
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

    private InstanceConfig resolve(InstanceConfig instance)
    {
        if (this.closed)
        {
            throw new IllegalStateException("closed");
        }
        return instance.resolvedIn(this.config);
    }

    private <T extends ProviderInstance> T add(T instance)
    {
        this.instances.add(instance);
        return instance;
    }
}
