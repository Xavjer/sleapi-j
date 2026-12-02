package esa.sle.verification.osgi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkEvent;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;
import org.osgi.framework.namespace.PackageNamespace;
import org.osgi.framework.wiring.BundleWire;
import org.osgi.framework.wiring.BundleWiring;

/**
 * The shipped jars as OSGi bundles (P1.3): installed into Equinox together with the DS API bundle and
 * Felix SCR, every bundle resolves and starts, the core finds its nested ASN.1 runtime, and the DS
 * API comes from the framework side.
 */
class OsgiBundlesTest
{
    private static final Set<String> SHIPPED = Set.of("esa.sle.java.api.core",
                                                      "esa.sle.java.api.core.test.harness",
                                                      "esa.sle.sicf.si.descriptors",
                                                      "esa.sle.sicf.si.parser.file",
                                                      "esa.sle.osgi",
                                                      "esa.sle.service.loader",
                                                      "esa.sle.si.repository");

    @Test
    void bundlesResolveAndStart(@TempDir Path storage) throws Exception
    {
        List<Path> runtime = paths("osgi.runtime");
        List<Path> shipped = paths("osgi.bundles");
        assertEquals(SHIPPED.size(), shipped.size(), "shipped jars: " + shipped);

        Map<String, String> config = new HashMap<>();
        config.put(Constants.FRAMEWORK_STORAGE, storage.toString());
        config.put(Constants.FRAMEWORK_STORAGE_CLEAN, Constants.FRAMEWORK_STORAGE_CLEAN_ONFIRSTINIT);
        FrameworkFactory factory = ServiceLoader.load(FrameworkFactory.class).findFirst().orElseThrow();
        Framework framework = factory.newFramework(config);
        framework.init();
        List<String> problems = new CopyOnWriteArrayList<>();
        BundleContext context = framework.getBundleContext();
        context.addFrameworkListener(event -> {
            if (event.getType() == FrameworkEvent.ERROR || event.getType() == FrameworkEvent.WARNING)
            {
                problems.add(event.getBundle().getSymbolicName() + ": " + event.getThrowable());
            }
        });
        framework.start();
        try
        {
            List<Bundle> installed = new ArrayList<>();
            for (Path jar : runtime)
            {
                installed.add(context.installBundle(jar.toUri().toString()));
            }
            Map<String, Bundle> ours = new HashMap<>();
            for (Path jar : shipped)
            {
                Bundle bundle = context.installBundle(jar.toUri().toString());
                installed.add(bundle);
                ours.put(bundle.getSymbolicName(), bundle);
            }
            assertEquals(SHIPPED, ours.keySet());

            // start() resolves first and reports the missing requirement if a bundle cannot resolve
            for (Bundle bundle : installed)
            {
                bundle.start();
            }
            for (Bundle bundle : installed)
            {
                assertEquals(Bundle.ACTIVE, bundle.getState(), bundle.getSymbolicName() + " not active");
            }
            for (Bundle bundle : ours.values())
            {
                assertEquals("5.1.8", bundle.getVersion().toString(), bundle.getSymbolicName());
            }

            // generated ASN.1 types extend classes from the nested lib/jasn1.jar (Bundle-ClassPath)
            Bundle core = ours.get("esa.sle.java.api.core");
            Class<?> type = core.loadClass("ccsds.sle.transfer.service.common.types.IntPosShort");
            assertEquals("com.beanit.jasn1.ber.types.BerInteger", type.getSuperclass().getName());
            assertEquals(type.getClassLoader(), type.getSuperclass().getClassLoader(),
                         "the ASN.1 runtime is private to the core bundle");

            // the core imports nothing: everything it needs is inside the bundle
            assertTrue(importedPackages(core).isEmpty(), "core imports " + importedPackages(core));

            // the DS bundles import the component API from the OSGi API bundle, not from a bundle of ours
            for (String name : List.of("esa.sle.osgi", "esa.sle.service.loader", "esa.sle.si.repository"))
            {
                Map<String, String> imports = importedPackages(ours.get(name));
                assertEquals("org.osgi.service.component",
                             imports.get("org.osgi.service.component"),
                             name + " imports " + imports);
                assertFalse(imports.keySet().stream().anyMatch(p -> p.startsWith("esa.") || p.startsWith("ccsds.")),
                            name + " imports its own packages instead of requiring the bundles: " + imports);
            }
        }
        finally
        {
            framework.stop();
            framework.waitForStop(30_000);
        }
        assertTrue(problems.isEmpty(), "framework reported: " + problems);
    }

    /** Package name to the symbolic name of the bundle it is wired to. */
    private static Map<String, String> importedPackages(Bundle bundle)
    {
        List<BundleWire> wires = bundle.adapt(BundleWiring.class).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE);
        return wires.stream()
                .collect(Collectors.toMap(w -> (String) w.getCapability()
                                                  .getAttributes()
                                                  .get(PackageNamespace.PACKAGE_NAMESPACE),
                                          w -> w.getProvider().getSymbolicName(),
                                          (a, b) -> a,
                                          TreeMap::new));
    }

    private static List<Path> paths(String property)
    {
        String value = System.getProperty(property, "");
        List<Path> paths = Arrays.stream(value.split(File.pathSeparator))
                .filter(s -> !s.isBlank())
                .map(Path::of)
                .collect(Collectors.toList());
        for (Path path : paths)
        {
            assertTrue(Files.isRegularFile(path), property + ": missing " + path);
        }
        assertFalse(paths.isEmpty(), "system property " + property + " not set");
        return paths;
    }
}
