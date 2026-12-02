package esa.sle.build;

import java.util.ArrayList;
import java.util.List;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.TaskProvider;

/**
 * {@code sle.asn1}: generates Java classes from ASN.1 modules with the ASN1bean compiler (P1.2, P2.3).
 * <p>
 * The compiler comes from its own configuration {@code asn1Compiler} and runs in a separate worker
 * process, so neither it nor ANTLR reaches the library's classpath. The generated sources go to
 * {@code build/generated/sources/asn1}, are compiled as source set {@code asn1} and become part of the
 * main classes.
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
            c.setDescription("The ASN1bean compiler, used only to generate sources");
        });
        project.getDependencies().add(compiler.getName(),
                                      project.getExtensions()
                                              .getByType(VersionCatalogsExtension.class)
                                              .named("libs")
                                              .findLibrary("asn1bean-compiler")
                                              .orElseThrow());

        TaskProvider<GenerateAsn1> generate = project.getTasks().register("generateAsn1", GenerateAsn1.class, task -> {
            task.setGroup("build");
            task.setDescription("Generates Java sources from the ASN.1 modules");
            task.getModules().from(extension.getModules());
            task.getCompilerClasspath().from(compiler);
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("generated/sources/asn1/java/main"));
        });

        // The generated classes compile on their own (source set 'asn1', P2.2) with the main compile
        // classpath (the ASN.1 runtime) and without lint: javac's warnings are about the generator's
        // output, which this build does not maintain. They are part of the main classes, so the jar,
        // the tests and other projects see them as before.
        SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
        SourceSet main = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        SourceSet asn1 = sourceSets.create("asn1", set -> {
            set.getJava().srcDir(generate.flatMap(GenerateAsn1::getOutputDirectory));
            set.setCompileClasspath(project.getConfigurations().getByName(main.getCompileClasspathConfigurationName()));
        });
        project.getTasks().named(asn1.getCompileJavaTaskName(), JavaCompile.class, compile -> compile.getOptions()
                .setCompilerArgs(new ArrayList<>(List.of("-Xlint:none"))));
        main.setCompileClasspath(main.getCompileClasspath().plus(asn1.getOutput().getClassesDirs()));
        // the same mechanism Gradle's Groovy and Scala plugins use to add their classes
        ((ConfigurableFileCollection) main.getOutput().getClassesDirs()).from(asn1.getOutput().getClassesDirs());
    }
}
