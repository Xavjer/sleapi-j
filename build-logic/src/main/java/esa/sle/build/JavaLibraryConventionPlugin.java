package esa.sle.build;

import java.util.List;

import org.cyclonedx.gradle.CyclonedxDirectTask;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.VersionCatalog;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.plugins.ExtensionAware;
import org.gradle.api.plugins.JavaLibraryPlugin;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;
import org.gradle.jvm.toolchain.JavaLanguageVersion;

import net.ltgt.gradle.errorprone.ErrorProneOptions;

/**
 * {@code sle.java-library}: a Java library of this repository.
 * <p>
 * Java 25 (P2.1): toolchain and bytecode level. Archives are reproducible; tests run on the JUnit
 * platform; a CycloneDX SBOM lists the runtime dependencies.
 */
public final class JavaLibraryConventionPlugin implements Plugin<Project>
{
    static final int JAVA = 25;

    @Override
    public void apply(Project project)
    {
        project.getPluginManager().apply(JavaLibraryPlugin.class);
        // SBOM (P1.4) of what a consumer gets: the runtime classpath; build/reports/cyclonedx-direct/
        project.getPluginManager().apply("org.cyclonedx.bom");
        project.getTasks().named("cyclonedxDirectBom", CyclonedxDirectTask.class, sbom -> sbom.getIncludeConfigs()
                .set(List.of(JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME)));

        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(JAVA));

        project.getTasks().withType(JavaCompile.class).configureEach(compile -> {
            compile.getOptions().getRelease().set(JAVA);
            compile.getOptions().setEncoding("UTF-8");
            // P2.2: every lint warning is an error. 'this-escape' (constructors that hand out 'this'
            // before a subclass is initialised) waits for the thread and state work in P3.2 and P3.4.
            compile.getOptions().getCompilerArgs().addAll(List.of("-Xlint:all,-this-escape", "-Werror"));
        });

        // P3.6: Error Prone. The code taken over from 5.1.8 gets the checks of error level only;
        // new modules apply sle.strict-checks for all of them and NullAway. Generated ASN.1 code is
        // left out.
        project.getPluginManager().apply("net.ltgt.errorprone");
        VersionCatalog catalog = project.getExtensions().getByType(VersionCatalogsExtension.class).named("libs");
        project.getDependencies().add("errorprone", catalog.findLibrary("errorprone-core").orElseThrow());
        project.getTasks().withType(JavaCompile.class).configureEach(compile -> {
            ErrorProneOptions errorProne = errorProne(compile);
            errorProne.getDisableWarningsInGeneratedCode().set(true);
            errorProne.getExcludedPaths().set(".*/build/generated/.*");
            errorProne.getDisableAllWarnings().convention(true);
        });

        project.getTasks().withType(AbstractArchiveTask.class).configureEach(archive -> {
            archive.setPreserveFileTimestamps(false);
            archive.setReproducibleFileOrder(true);
        });

        VersionCatalog libs = catalog;
        project.getDependencies().add("testImplementation",
                                      project.getDependencies().platform(libs.findLibrary("junit-bom").orElseThrow()));
        project.getDependencies().add("testImplementation", libs.findLibrary("junit-jupiter").orElseThrow());
        project.getDependencies().add("testRuntimeOnly", libs.findLibrary("junit-launcher").orElseThrow());
        project.getTasks().withType(Test.class).configureEach(Test::useJUnitPlatform);

        // CI resolves everything once (job 'dependencies'); the other jobs run with --offline.
        // Only external modules: project dependencies are built, not downloaded.
        var resolvable = project.getConfigurations().matching(Configuration::isCanBeResolved);
        project.getTasks().register("resolveDependencies", task -> {
            task.setDescription("Downloads every external dependency of this project into the Gradle cache");
            task.notCompatibleWithConfigurationCache("resolves every configuration of the project on purpose");
            task.doLast(t -> resolvable.forEach(c -> c.getIncoming()
                    .artifactView(view -> view.componentFilter(id -> id instanceof ModuleComponentIdentifier))
                    .getFiles()
                    .getFiles()));
        });
    }

    static ErrorProneOptions errorProne(JavaCompile compile)
    {
        return ((ExtensionAware) compile.getOptions()).getExtensions().getByType(ErrorProneOptions.class);
    }
}
