package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import esa.sle.client.Authentication;
import esa.sle.client.CltuParameter;
import esa.sle.client.CltuUser;
import esa.sle.client.DeliveryMode;
import esa.sle.client.RafParameter;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.ResponderPort;
import esa.sle.client.Secret;
import esa.sle.client.ServiceInstanceFile;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;

/**
 * P4.2: a provider offers its service instances as a service instance file describes them, and a
 * user binds them with what the same file says; GET-PARAMETER shows the file's values on the
 * user's side.
 */
@Timeout(120)
class ClientServiceInstanceFileTest
{
    private static final String CLTU = "sagr=7.spack=PASS42.fsl-fg=1.cltu=cltu1";

    private static final String RAF = "sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1";

    private static final String SICF = """
            BEGIN_OBJECT = SLE-SI-CONFIGURATION;
                 VERSION = 1;
                 BEGIN_GROUP = F-CLTU-TS-P$1;
                      service-instance-id = "%s";
                      service-instance-start-time = VOID;
                      service-instance-stop-time = VOID;
                      initiator-id = "%s";
                      responder-id = "%s";
                      responder-port-id = "%s";
                      return-timeout-period = 120;
                      maximum-cltu-length = 306;
                      minimum-cltu-delay = 20000;
                      bit-lock-required = FALSE;
                      rf-available-required = FALSE;
                      modulation-frequency = 80000;
                      modulation-index = 900;
                      plop-in-effect = 1;
                      subcarrier-to-bit-rate-ratio = 4;
                      notification-mode = immediate;
                 END_GROUP = F-CLTU-TS-P$1;
                 BEGIN_GROUP = R-AF-TS-P$1;
                      service-instance-id = "%s";
                      service-instance-start-time = VOID;
                      service-instance-stop-time = VOID;
                      initiator-id = "%s";
                      responder-id = "%s";
                      responder-port-id = "%s";
                      return-timeout-period = 90;
                      service-version-number = 4;
                      delivery-mode = TIMELY_ONLINE;
                      initiator = USER;
                      permitted-frame-quality = "allFrames.goodFramesOnly";
                      latency-limit = 2;
                      transfer-buffer-size = 240;
                 END_GROUP = R-AF-TS-P;
            END_OBJECT = SLE-SI-CONFIGURATION;
            """.formatted(CLTU, ConfigFiles.USER_ID, ConfigFiles.PROVIDER_ID, ConfigFiles.PORT_NAME, RAF,
                          ConfigFiles.USER_ID, ConfigFiles.PROVIDER_ID, ConfigFiles.PORT_NAME);

    private static <T> T done(CompletableFuture<T> future) throws Exception
    {
        return future.get(10, TimeUnit.SECONDS);
    }

    @Test
    void bothSidesTakeTheirInstancesFromTheFile() throws Exception
    {
        int port = ConfigFiles.freePort();
        SleConfig providerConfig = SleConfig.builder()
                .local(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD))
                .peer(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD), Authentication.ALL)
                .responderPort(new ResponderPort(ConfigFiles.PORT_NAME, "*", port))
                .build();
        SleConfig userConfig = SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
        ServiceInstanceFile sicf = ServiceInstanceFile.parse("SICF", SICF);
        try (SleProvider providerSide = SleProvider.start(providerConfig);
             SleUser userSide = SleUser.start(userConfig))
        {
            providerSide.cltu(sicf.instance(CLTU, ServiceInstanceFile.Cltu.class));
            providerSide.raf(sicf.instance(RAF, ServiceInstanceFile.Raf.class));

            CltuUser cltu = userSide.cltu(sicf.instance(CLTU).forUser());
            done(cltu.bind());
            assertEquals(306L, done(cltu.getParameter(CltuParameter.MAXIMUM_CLTU_LENGTH)));
            assertEquals(Duration.ofMillis(20), done(cltu.getParameter(CltuParameter.MINIMUM_DELAY_TIME)));
            assertEquals(80000L, done(cltu.getParameter(CltuParameter.MODULATION_FREQUENCY)));
            assertEquals(900, done(cltu.getParameter(CltuParameter.MODULATION_INDEX)));
            assertEquals(CltuParameter.Plop.PLOP_2, done(cltu.getParameter(CltuParameter.PLOP_IN_EFFECT)));
            assertEquals(Duration.ofSeconds(120), done(cltu.getParameter(CltuParameter.RETURN_TIMEOUT)));
            done(cltu.unbind());

            RafUser raf = userSide.raf(sicf.instance(RAF).forUser());
            assertEquals(4, raf.config().version());
            done(raf.bind());
            assertEquals(240L, done(raf.getParameter(RafParameter.BUFFER_SIZE)));
            assertEquals(DeliveryMode.TIMELY_ONLINE, done(raf.getParameter(RafParameter.DELIVERY_MODE)));
            assertEquals(Duration.ofSeconds(2), done(raf.getParameter(RafParameter.LATENCY_LIMIT)));
            assertEquals(Duration.ofSeconds(90), done(raf.getParameter(RafParameter.RETURN_TIMEOUT)));
            // the file says version 4: minimum reporting cycle is a version 5 parameter
            ExecutionException unknown = assertThrows(ExecutionException.class,
                    () -> done(raf.getParameter(RafParameter.MINIMUM_REPORTING_CYCLE)));
            assertInstanceOf(SleException.class, unknown.getCause());
            done(raf.start(RafStart.goodFramesOnly()));
            done(raf.stop());
            done(raf.unbind());
        }
    }
}
