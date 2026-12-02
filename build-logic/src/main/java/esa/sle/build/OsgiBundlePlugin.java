package esa.sle.build;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.bundling.Jar;

import aQute.bnd.gradle.BundleTaskExtension;

/**
 * {@code sle.osgi}: the jar is an OSGi bundle whose manifest bnd computes (P1.3) from the
 * {@code osgiBundle} extension, instead of the hand written {@code META-INF/MANIFEST.MF} of 5.1.8.
 */
public final class OsgiBundlePlugin implements Plugin<Project>
{
    /** Packages of this repository; bundles that require ours get them through Require-Bundle. */
    static final List<String> OWN_PACKAGES = List.of("esa.sle.*", "ccsds.sle.*", "isp1.*");

    @Override
    public void apply(Project project)
    {
        project.getPluginManager().apply(JavaLibraryConventionPlugin.class);
        project.getPluginManager().apply("biz.aQute.bnd.builder");

        OsgiBundleExtension bundle = project.getExtensions().create("osgiBundle", OsgiBundleExtension.class);
        bundle.getName().convention(project.getName());
        String version = project.getVersion().toString();

        Provider<String> instructions = project.provider(() -> {
            List<String> lines = new ArrayList<>();
            lines.add("Bundle-Name: " + bundle.getName().get());
            lines.add("Bundle-RequiredExecutionEnvironment: JavaSE-1.8,JavaSE-11");
            if (!bundle.getExports().get().isEmpty())
            {
                lines.add("-exportcontents: " + bundle.getExports()
                        .get()
                        .stream()
                        .map(p -> p + ";version=" + version)
                        .collect(Collectors.joining(",")));
            }
            List<String> notImported = new ArrayList<>(bundle.getNotImported().get());
            if (!bundle.getRequiredBundles().get().isEmpty())
            {
                lines.add("Require-Bundle: " + String.join(",", bundle.getRequiredBundles().get()));
                notImported.addAll(OWN_PACKAGES);
            }
            List<String> imports = new ArrayList<>();
            notImported.forEach(p -> imports.add("!" + p));
            imports.add("*");
            lines.add("Import-Package: " + String.join(",", imports));
            lines.addAll(bundle.getInstructions().get());
            // reproducible jars: no time stamps, no tool headers
            lines.add("-noextraheaders: true");
            lines.add("-reproducible: true");
            return String.join("\n", lines);
        });

        project.getTasks().named("jar", Jar.class, jar -> jar.getExtensions()
                .getByType(BundleTaskExtension.class)
                .bnd(instructions));
    }
}
