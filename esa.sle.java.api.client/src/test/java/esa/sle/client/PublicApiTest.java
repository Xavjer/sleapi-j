package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * The public API of {@code esa.sle.client} speaks in its own types and the JDK's: no type of the
 * implementation ({@code esa.sle.impl}) and none of the CCSDS API ({@code ccsds.sle}), except
 * where {@code unwrap} opens the way to the latter on purpose (roadmap P3.6 and P4.7).
 */
class PublicApiTest
{
    private static List<Class<?>> publicTypes() throws IOException, URISyntaxException, ClassNotFoundException
    {
        Path root = Path.of(SleUser.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<Class<?>> types = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root.resolve("esa/sle/client")))
        {
            for (Path f : files.filter(p -> p.toString().endsWith(".class")).toList())
            {
                String name = root.relativize(f).toString().replace('/', '.').replace('\\', '.');
                Class<?> c = Class.forName(name.substring(0, name.length() - ".class".length()));
                if (isVisible(c))
                {
                    types.add(c);
                }
            }
        }
        return types;
    }

    private static boolean isVisible(Class<?> c)
    {
        for (Class<?> k = c; k != null; k = k.getEnclosingClass())
        {
            if (!Modifier.isPublic(k.getModifiers()))
            {
                return false;
            }
        }
        return true;
    }

    private static void collect(Type t, String where, List<String> found)
    {
        switch (t)
        {
        case Class<?> c -> {
            Class<?> e = c;
            while (e.isArray())
            {
                e = e.getComponentType();
            }
            String n = e.getName();
            if (n.startsWith("esa.sle.impl.") || n.startsWith("ccsds."))
            {
                found.add(where + " uses " + n);
            }
        }
        case ParameterizedType p -> {
            collect(p.getRawType(), where, found);
            for (Type a : p.getActualTypeArguments())
            {
                collect(a, where, found);
            }
        }
        case GenericArrayType g -> collect(g.getGenericComponentType(), where, found);
        case WildcardType w -> {
            for (Type b : w.getUpperBounds())
            {
                collect(b, where, found);
            }
            for (Type b : w.getLowerBounds())
            {
                collect(b, where, found);
            }
        }
        case TypeVariable<?> v -> {
            for (Type b : v.getBounds())
            {
                collect(b, where, found);
            }
        }
        default -> throw new IllegalStateException(t.toString());
        }
    }

    @Test
    void noImplementationOrCcsdsTypesOutsideUnwrap() throws Exception
    {
        List<Class<?>> types = publicTypes();
        assertTrue(types.size() > 30, "found " + types);
        List<String> found = new ArrayList<>();
        for (Class<?> c : types)
        {
            collect(c.getGenericSuperclass() == null ? Object.class : c.getGenericSuperclass(), c.getName(), found);
            for (Type i : c.getGenericInterfaces())
            {
                collect(i, c.getName(), found);
            }
            List<Executable> members = new ArrayList<>();
            members.addAll(List.of(c.getDeclaredConstructors()));
            members.addAll(List.of(c.getDeclaredMethods()));
            for (Executable m : members)
            {
                if (!(Modifier.isPublic(m.getModifiers()) || Modifier.isProtected(m.getModifiers())) || m.isSynthetic())
                {
                    continue;
                }
                String where = c.getName() + "." + m.getName();
                if (m instanceof Method method)
                {
                    collect(method.getGenericReturnType(), where, found);
                }
                for (Type p : m.getGenericParameterTypes())
                {
                    collect(p, where, found);
                }
                for (Type e : m.getGenericExceptionTypes())
                {
                    collect(e, where, found);
                }
                for (TypeVariable<?> v : m.getTypeParameters())
                {
                    collect(v, where, found);
                }
            }
            for (Field f : c.getDeclaredFields())
            {
                if (Modifier.isPublic(f.getModifiers()) || Modifier.isProtected(f.getModifiers()))
                {
                    collect(f.getGenericType(), c.getName() + "." + f.getName(), found);
                }
            }
        }
        List<String> unexpected = found.stream().filter(s -> !s.contains(".unwrap uses ccsds.")).toList();
        assertEquals(List.of(), unexpected);
        assertEquals(new TreeSet<>(List.of("esa.sle.client.ProviderInstance.unwrap uses ccsds.sle.api.isle.iscm.IUnknown",
                                           "esa.sle.client.SleServiceInstance.unwrap uses ccsds.sle.api.isle.iscm.IUnknown")),
                     new TreeSet<>(found));
        // constructors of the services are not public: SleUser and SleProvider create them
        for (Class<?> c : types)
        {
            if (SleServiceInstance.class.isAssignableFrom(c) || ProviderInstance.class.isAssignableFrom(c))
            {
                for (Constructor<?> k : c.getDeclaredConstructors())
                {
                    assertTrue(!Modifier.isPublic(k.getModifiers()), k.toString());
                }
            }
        }
    }
}
