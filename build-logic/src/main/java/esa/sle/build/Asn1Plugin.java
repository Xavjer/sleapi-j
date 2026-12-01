package esa.sle.build;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

/**
 * {@code sle.asn1}: generates Java classes from ASN.1 modules with the jASN1 compiler (P1.2).
 * <p>
 * The compiler comes from its own configuration {@code asn1Compiler} and runs in a separate worker
 * process, so neither it nor ANTLR reaches the library's classpath. The generated sources go to
 * {@code build/generated/sources/asn1} and into the main source set.
 */
public final class Asn1Plugin implements Plugin<Project>
{
    @Override
    public void apply(Project project)
    {
        project.getPluginManager().apply(JavaPlugin.class);
        Asn1Extension extension = project.getExtensions().create("asn1", Asn1Extension.class);

        Configuration compiler = project.getConfigurations().create("asn1Compiler", c -> {
            c.setCanBeConsumed(false);
            c.setCanBeResolved(true);
            c.setDescription("The jASN1 compiler, used only to generate sources");
        });
        project.getDependencies().add(compiler.getName(),
                                      project.getExtensions()
                                              .getByType(VersionCatalogsExtension.class)
                                              .named("libs")
                                              .findLibrary("jasn1-compiler")
                                              .orElseThrow());

        TaskProvider<GenerateAsn1> generate = project.getTasks().register("generateAsn1", GenerateAsn1.class, task -> {
            task.setGroup("build");
            task.setDescription("Generates Java sources from the ASN.1 modules");
            task.getModules().from(extension.getModules());
            task.getCompilerClasspath().from(compiler);
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("generated/sources/asn1/java/main"));
        });

        project.getExtensions()
                .getByType(SourceSetContainer.class)
                .named("main")
                .configure(main -> main.getJava().srcDir(generate.flatMap(GenerateAsn1::getOutputDirectory)));
    }
}
