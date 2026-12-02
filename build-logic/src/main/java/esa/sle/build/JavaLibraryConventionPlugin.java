package esa.sle.build;

import java.util.List;

import org.cyclonedx.gradle.CyclonedxDirectTask;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.VersionCatalog;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.attributes.java.TargetJvmVersion;
import org.gradle.api.plugins.JavaLibraryPlugin;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;
import org.gradle.jvm.toolchain.JavaLanguageVersion;

/**
 * {@code sle.java-library}: a Java library of this repository.
 * <p>
 * Phase 1 keeps the bytecode level of 5.1.8: compiled by a JDK 21 toolchain with {@code --release 8}
 * (P1.1); Java 25 follows in P2.1. Archives are reproducible; tests run on the JUnit platform; a
 * CycloneDX SBOM lists the runtime dependencies.
 */
public final class JavaLibraryConventionPlugin implements Plugin<Project>
{
    static final int TOOLCHAIN = 21;

    static final int RELEASE = 8;

    @Override
    public void apply(Project project)
    {
        project.getPluginManager().apply(JavaLibraryPlugin.class);
        // SBOM (P1.4) of what a consumer gets: the runtime classpath; build/reports/cyclonedx-direct/
        project.getPluginManager().apply("org.cyclonedx.bom");
        project.getTasks().named("cyclonedxDirectBom", CyclonedxDirectTask.class, sbom -> sbom.getIncludeConfigs()
                .set(List.of(JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME)));

        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(TOOLCHAIN));

        project.getTasks().withType(JavaCompile.class).configureEach(compile -> {
            compile.getOptions().getRelease().set(RELEASE);
            compile.getOptions().setEncoding("UTF-8");
            // release 8 is "obsolete" for javac 21; that is the point of this phase
            compile.getOptions().getCompilerArgs().add("-Xlint:-options");
        });
        // Tests are not shipped: they compile for the toolchain, so JUnit 6 (Java 17 and up) can run them
        project.getTasks().named(JavaPlugin.COMPILE_TEST_JAVA_TASK_NAME, JavaCompile.class,
                                 compile -> compile.getOptions().getRelease().set(TOOLCHAIN));
        for (String name : new String[] { JavaPlugin.TEST_COMPILE_CLASSPATH_CONFIGURATION_NAME,
                                          JavaPlugin.TEST_RUNTIME_CLASSPATH_CONFIGURATION_NAME })
        {
            project.getConfigurations().named(name).configure(c -> c.getAttributes()
                    .attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, TOOLCHAIN));
        }

        project.getTasks().withType(AbstractArchiveTask.class).configureEach(archive -> {
            archive.setPreserveFileTimestamps(false);
            archive.setReproducibleFileOrder(true);
        });

        VersionCatalog libs = project.getExtensions().getByType(VersionCatalogsExtension.class).named("libs");
        project.getDependencies().add("testImplementation",
                                      project.getDependencies().platform(libs.findLibrary("junit-bom").orElseThrow()));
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
}
