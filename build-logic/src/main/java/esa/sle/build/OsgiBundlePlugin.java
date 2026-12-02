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
    /** Packages of this repository; bundles get them through Require-Bundle or contain them. */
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
            // no Bundle-RequiredExecutionEnvironment (deprecated): bnd derives the osgi.ee requirement
            // (JavaSE 25) from the class files
            if (!bundle.getExports().get().isEmpty())
            {
                lines.add("-exportcontents: " + bundle.getExports()
                        .get()
                        .stream()
                        .map(p -> p.startsWith("!") ? p : p + ";version=" + version)
                        .collect(Collectors.joining(",")));
            }
            // as in 5.1.8: own packages are wired through Require-Bundle, never imported (not even the
            // bundle's own exports, which bnd would otherwise make substitutable)
            List<String> notImported = new ArrayList<>(bundle.getNotImported().get());
            notImported.addAll(OWN_PACKAGES);
            if (!bundle.getRequiredBundles().get().isEmpty())
            {
                lines.add("Require-Bundle: " + String.join(",", bundle.getRequiredBundles().get()));
            }
            List<String> imports = new ArrayList<>(bundle.getImports().get());
            notImported.forEach(p -> imports.add("!" + p));
            imports.add("*");
            lines.add("Import-Package: " + String.join(",", imports));
            lines.addAll(bundle.getInstructions().get());
            // reproducible jars: no time stamps, no tool headers
            lines.add("-noextraheaders: true");
            lines.add("-reproducible: true");
            lines.add("-removeheaders: Private-Package");
            // java.* comes from the boot class path; importing it is allowed since OSGi R7 but adds nothing
            lines.add("-noimportjava: true");
            return String.join("\n", lines);
        });

        project.getTasks().named("jar", Jar.class, jar -> jar.getExtensions()
                .getByType(BundleTaskExtension.class)
                .bnd(instructions));
    }
}
