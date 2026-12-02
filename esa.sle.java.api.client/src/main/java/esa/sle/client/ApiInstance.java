package esa.sle.client;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.it.SLE_BindRole;
import esa.sle.impl.eapi.bld.ESLE_APIBuilder;

/**
 * One running instance of the API, as {@link SleUser} and {@link SleProvider} need it: a started
 * builder under a key of its own, configured from memory (P4.2 step B, no files).
 */
final class ApiInstance implements AutoCloseable
{
    private static final AtomicInteger INSTANCES = new AtomicInteger();

    final ESLE_APIBuilder builder;

    private ApiInstance(ESLE_APIBuilder builder)
    {
        this.builder = builder;
    }

    static ApiInstance start(SleConfig config, Function<SleConfig, ApiConfigText> render, SLE_BindRole role)
    {
        ApiConfigText text = render.apply(config);
        String key = (role == SLE_BindRole.sleBR_initiator ? "sle-client-user-" : "sle-client-provider-")
                     + INSTANCES.incrementAndGet();
        ESLE_APIBuilder builder = ESLE_APIBuilder.getESLEAPIBuilder(key);
        // no reporter: ESLE_LoggingReporter; no time source: the system clock
        HRESULT rc = builder.initialise(text.serviceElementSource(key), text.proxySource(key), null, role, null);
        if (rc != HRESULT.S_OK)
        {
            throw new SleException("initialise", rc.toString() + " (details in the log of esa.sle.api)");
        }
        rc = builder.start();
        if (rc != HRESULT.S_OK)
        {
            builder.shutdown();
            throw new SleException("start", rc.toString() + " (details in the log of esa.sle.api)");
        }
        return new ApiInstance(builder);
    }

    @Override
    public void close()
    {
        this.builder.terminate();
        this.builder.shutdown();
    }
}
