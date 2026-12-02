package esa.sle.build;

import java.util.List;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.VersionCatalog;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.tasks.compile.JavaCompile;

import net.ltgt.gradle.errorprone.CheckSeverity;
import net.ltgt.gradle.errorprone.ErrorProneOptions;

/**
 * {@code sle.strict-checks} (P3.6) for code written in this fork: every Error Prone check at its
 * own severity (warnings fail the build like any other), and NullAway on the main sources of the
 * packages given in {@code nullSafePackages}, which are {@code @NullMarked} with JSpecify.
 */
public final class StrictChecksPlugin implements Plugin<Project>
{
    @Override
    public void apply(Project project)
    {
        project.getPluginManager().apply(JavaLibraryConventionPlugin.class);
        StrictChecksExtension strict = project.getExtensions().create("strictChecks", StrictChecksExtension.class);

        VersionCatalog libs = project.getExtensions().getByType(VersionCatalogsExtension.class).named("libs");
        project.getDependencies().add("errorprone", libs.findLibrary("nullaway").orElseThrow());
        // consumers see the nullness of the API when they compile; nothing needs it at run time
        project.getDependencies().add("compileOnlyApi", libs.findLibrary("jspecify").orElseThrow());
        project.getDependencies().add("testCompileOnly", libs.findLibrary("jspecify").orElseThrow());

        project.getTasks().withType(JavaCompile.class).configureEach(compile -> {
            ErrorProneOptions errorProne = JavaLibraryConventionPlugin.errorProne(compile);
            errorProne.getDisableAllWarnings().set(false);
            boolean main = compile.getName().equals("compileJava");
            errorProne.check("NullAway", main ? CheckSeverity.ERROR : CheckSeverity.OFF);
            errorProne.getCheckOptions().put("NullAway:AnnotatedPackages",
                                             strict.getNullSafePackages().map(p -> String.join(",", p)));
            // all findings in one build
            compile.getOptions().getCompilerArgs().addAll(List.of("-Xmaxerrs", "1000", "-Xmaxwarns", "1000"));
        });
    }
}
