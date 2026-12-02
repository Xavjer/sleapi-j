package esa.sle.build;

import java.lang.reflect.InvocationTargetException;

import org.gradle.api.GradleException;
import org.gradle.api.provider.ListProperty;
import org.gradle.workers.WorkAction;
import org.gradle.workers.WorkParameters;

/** Calls the jASN1 compiler's {@code main} inside the worker process, where it is on the classpath. */
public abstract class Asn1CompilerAction implements WorkAction<Asn1CompilerAction.Parameters>
{
    public interface Parameters extends WorkParameters
    {
        ListProperty<String> getArguments();
    }

    static final String COMPILER = "com.beanit.jasn1.compiler.Compiler";

    @Override
    public void execute()
    {
        String[] arguments = getParameters().getArguments().get().toArray(String[]::new);
        try
        {
            Class.forName(COMPILER).getMethod("main", String[].class).invoke(null, (Object) arguments);
        }
        catch (InvocationTargetException e)
        {
            throw new GradleException("jASN1 failed: " + e.getCause(), e.getCause());
        }
        catch (ReflectiveOperationException e)
        {
            throw new GradleException("jASN1 compiler not found on the asn1Compiler classpath", e);
        }
    }
}
