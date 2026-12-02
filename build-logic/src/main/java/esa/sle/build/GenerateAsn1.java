package esa.sle.build;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.inject.Inject;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.workers.WorkerExecutor;

/** Runs {@code com.beanit.asn1bean.compiler.Compiler -o <dir> -f <modules>} in a worker process. */
@CacheableTask
public abstract class GenerateAsn1 extends DefaultTask
{
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getModules();

    @Classpath
    public abstract ConfigurableFileCollection getCompilerClasspath();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract WorkerExecutor getWorkerExecutor();

    @Inject
    protected abstract FileSystemOperations getFileSystemOperations();

    @TaskAction
    public void generate()
    {
        File out = getOutputDirectory().get().getAsFile();
        getFileSystemOperations().delete(spec -> spec.delete(out));
        List<String> arguments = new ArrayList<>(List.of("-o", out.getAbsolutePath(), "-f"));
        getModules().forEach(module -> arguments.add(module.getAbsolutePath()));
        getWorkerExecutor().processIsolation(spec -> spec.getClasspath().from(getCompilerClasspath()))
                .submit(Asn1CompilerAction.class, parameters -> parameters.getArguments().set(arguments));
    }
}
