package esa.sle.client;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicInteger;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.it.SLE_BindRole;
import esa.sle.impl.eapi.bld.ESLE_APIBuilder;

/**
 * One running instance of the API, as {@link SleUser} and {@link SleProvider} need it: the
 * rendered configuration files and a started builder under a key of its own.
 */
final class ApiInstance implements AutoCloseable
{
    private static final AtomicInteger INSTANCES = new AtomicInteger();

    final ConfigFiles files;

    final ESLE_APIBuilder builder;

    private ApiInstance(ConfigFiles files, ESLE_APIBuilder builder)
    {
        this.files = files;
        this.builder = builder;
    }

    interface Render
    {
        ConfigFiles render(SleConfig config) throws IOException;
    }

    static ApiInstance start(SleConfig config, Render render, SLE_BindRole role)
    {
        ConfigFiles files;
        try
        {
            files = render.render(config);
        }
        catch (IOException e)
        {
            throw new UncheckedIOException("cannot write the API configuration", e);
        }
        String key = (role == SLE_BindRole.sleBR_initiator ? "sle-client-user-" : "sle-client-provider-")
                     + INSTANCES.incrementAndGet();
        ESLE_APIBuilder builder = ESLE_APIBuilder.getESLEAPIBuilder(key);
        // no reporter: ESLE_LoggingReporter; no time source: the system clock
        HRESULT rc = builder.initialise(files.serviceElement.toString(), files.proxy.toString(), null, role, null);
        if (rc != HRESULT.S_OK)
        {
            files.close();
            throw new SleException("initialise", rc.toString() + " (details in the log of esa.sle.api)");
        }
        rc = builder.start();
        if (rc != HRESULT.S_OK)
        {
            builder.shutdown();
            files.close();
            throw new SleException("start", rc.toString() + " (details in the log of esa.sle.api)");
        }
        return new ApiInstance(files, builder);
    }

    @Override
    public void close()
    {
        this.builder.terminate();
        this.builder.shutdown();
        this.files.close();
    }
}
