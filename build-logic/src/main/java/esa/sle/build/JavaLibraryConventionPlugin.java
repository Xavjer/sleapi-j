package esa.sle.build;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.VersionCatalog;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.plugins.JavaLibraryPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;
import org.gradle.jvm.toolchain.JavaLanguageVersion;

/**
 * {@code sle.java-library}: a Java library of this repository.
 * <p>
 * Phase 1 keeps the bytecode level of 5.1.8: compiled by a JDK 21 toolchain with {@code --release 8}
 * (P1.1); Java 25 follows in P2.1. Archives are reproducible; tests run on the JUnit platform.
 */
public final class JavaLibraryConventionPlugin implements Plugin<Project>
{
    static final int TOOLCHAIN = 21;

    static final int RELEASE = 8;

    @Override
    public void apply(Project project)
    {
        project.getPluginManager().apply(JavaLibraryPlugin.class);

        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(TOOLCHAIN));

        project.getTasks().withType(JavaCompile.class).configureEach(compile -> {
            compile.getOptions().getRelease().set(RELEASE);
            compile.getOptions().setEncoding("UTF-8");
            // release 8 is "obsolete" for javac 21; that is the point of this phase
            compile.getOptions().getCompilerArgs().add("-Xlint:-options");
        });

        project.getTasks().withType(AbstractArchiveTask.class).configureEach(archive -> {
            archive.setPreserveFileTimestamps(false);
            archive.setReproducibleFileOrder(true);
        });

        VersionCatalog libs = project.getExtensions().getByType(VersionCatalogsExtension.class).named("libs");
        project.getDependencies().add("testImplementation",
                                      project.getDependencies().platform(libs.findLibrary("junit-bom").orElseThrow()));
        project.getDependencies().add("testRuntimeOnly", libs.findLibrary("junit-launcher").orElseThrow());
        project.getTasks().withType(Test.class).configureEach(Test::useJUnitPlatform);
    }
}
