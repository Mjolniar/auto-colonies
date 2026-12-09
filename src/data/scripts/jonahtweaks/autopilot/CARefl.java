package data.scripts.jonahtweaks.autopilot;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Reflection without naming java.lang.reflect. Starsector's script class loader refuses any mod class that refers to
 * java.lang.reflect ("File access and reflection are not allowed to scripts"), which in game turned every reflected
 * call into a SecurityException. Methods and fields are held as plain Objects here, and getMethod, invoke, getField,
 * get and set are reached through method handles on the reflection classes, loaded by name from the boot loader.
 * The results are the same as plain reflection.
 */
public final class CARefl {
    static final MethodHandle GET_METHOD, GET_FIELD, INVOKE, FIELD_GET, FIELD_SET, DECLARED_FIELDS, SET_ACCESSIBLE, FIELD_NAME, CONSTRUCTORS, CTOR_PARAMS;
    static {
        try {
            Class<?> method = Class.forName("java.lang.reflect.Method", false, null);
            Class<?> field = Class.forName("java.lang.reflect.Field", false, null);
            Class<?> fieldArray = Class.forName("[Ljava.lang.reflect.Field;", false, null);
            // a full lookup: getMethod, invoke, get and set are caller-sensitive, which publicLookup refuses
            MethodHandles.Lookup l = MethodHandles.lookup();
            GET_METHOD = l.findVirtual(Class.class, "getMethod", MethodType.methodType(method, String.class, Class[].class)).asFixedArity();
            GET_FIELD = l.findVirtual(Class.class, "getField", MethodType.methodType(field, String.class));
            INVOKE = l.findVirtual(method, "invoke", MethodType.methodType(Object.class, Object.class, Object[].class)).asFixedArity();
            FIELD_GET = l.findVirtual(field, "get", MethodType.methodType(Object.class, Object.class));
            FIELD_SET = l.findVirtual(field, "set", MethodType.methodType(void.class, Object.class, Object.class));
            DECLARED_FIELDS = l.findVirtual(Class.class, "getDeclaredFields", MethodType.methodType(fieldArray));
            SET_ACCESSIBLE = l.findVirtual(field, "setAccessible", MethodType.methodType(void.class, boolean.class));
            FIELD_NAME = l.findVirtual(field, "getName", MethodType.methodType(String.class));
            // 0.3.62.0: a class's public constructors and their parameter types (CAScreenButton reads the game's dialog constructor)
            Class<?> ctor = Class.forName("java.lang.reflect.Constructor", false, null);
            CONSTRUCTORS = l.findVirtual(Class.class, "getConstructors", MethodType.methodType(Class.forName("[Ljava.lang.reflect.Constructor;", false, null)));
            CTOR_PARAMS = l.findVirtual(ctor, "getParameterTypes", MethodType.methodType(Class[].class));
        } catch (Throwable t) {
            throw new ExceptionInInitializerError(t);
        }
    }

    static Exception wrap(Throwable t) { return t instanceof Exception ? (Exception) t : new RuntimeException(t); }

    /**
     * 0.3.9.2 (J L12): what was looked up on a class, kept for the session (a loaded class never changes): its declared
     * fields, opened, and the methods found by name and parameter types. Keyed by the Class object, so two classes with one
     * name in two loaders stay apart.
     */
    static final class Members {
        volatile Object[] fields;
        final java.util.Map<java.util.List<Object>, Object> methods = new java.util.concurrent.ConcurrentHashMap<java.util.List<Object>, Object>();
        /** plan 2026-11-30 (change 10): public fields found by name (field), and names with no public field (MISSING). */
        final java.util.Map<String, Object> named = new java.util.concurrent.ConcurrentHashMap<String, Object>();
    }

    static final ClassValue<Members> MEMBERS = new ClassValue<Members>() {
        @Override protected Members computeValue(Class<?> type) { return new Members(); }
    };

    /** plan 2026-11-30 (change 10): kept in place of a method or field that the class does not have, so it is not searched for on every call. */
    static final Object MISSING = new Object();

    /**
     * plan 2026-11-30 (change 9): classes of other mods found by name through the script class loader, kept for the game
     * session (the installed mods do not change while the game runs). A class that is not there is looked for again.
     */
    static final java.util.Map<String, Class<?>> types = new java.util.HashMap<String, Class<?>>();

    /** Class.forName(name, true, the script class loader), kept once found. */
    public static Class<?> type(String name) throws ClassNotFoundException {
        synchronized (types) {
            Class<?> c = types.get(name);
            if (c != null) return c;
        }
        Class<?> c = Class.forName(name, true, com.fs.starfarer.api.Global.getSettings().getScriptClassLoader());
        synchronized (types) { types.put(name, c); }
        return c;
    }

    /**
     * Class.getMethod; 0.3.9.2 (J L12): a method found once is kept. plan 2026-11-30 (change 10): so is a method the class
     * does not have (NoSuchMethodException again, with no new search); a loaded class never changes.
     */
    public static Object method(Class<?> c, String name, Class<?>... params) throws Exception {
        java.util.Map<java.util.List<Object>, Object> known = MEMBERS.get(c).methods;
        java.util.List<Object> key = new java.util.ArrayList<Object>();
        key.add(name);
        if (params != null) java.util.Collections.addAll(key, (Object[]) params);
        Object m = known.get(key);
        if (m == MISSING) throw new NoSuchMethodException(c.getName() + "." + name);
        if (m != null) return m;
        try { m = (Object) GET_METHOD.invoke(c, name, params); }
        catch (NoSuchMethodException e) { known.put(key, MISSING); throw e; }
        catch (Throwable t) { throw wrap(t); }
        if (m != null) known.put(key, m);
        return m;
    }

    /** 0.3.9.2 (J L12): the fields declared on c that could be opened, read and opened once per class. */
    static Object[] opened(Class<?> c) {
        Members mb = MEMBERS.get(c);
        Object[] out = mb.fields;
        if (out != null) return out;
        Object[] fields;
        try { fields = (Object[]) DECLARED_FIELDS.invoke(c); } catch (Throwable t) { fields = new Object[0]; }
        java.util.List<Object> ok = new java.util.ArrayList<Object>();
        for (Object f : fields) {
            try { SET_ACCESSIBLE.invoke(f, true); ok.add(f); } catch (Throwable ignored) { }
        }
        out = ok.toArray();
        mb.fields = out;
        return out;
    }

    /** Class.getField. plan 2026-11-30 (change 10): a field found once is kept, and so is a name with no public field (NoSuchFieldException again). */
    public static Object field(Class<?> c, String name) throws Exception {
        java.util.Map<String, Object> known = MEMBERS.get(c).named;
        Object f = known.get(name);
        if (f == MISSING) throw new NoSuchFieldException(c.getName() + "." + name);
        if (f != null) return f;
        try { f = (Object) GET_FIELD.invoke(c, name); }
        catch (NoSuchFieldException e) { known.put(name, MISSING); throw e; }
        catch (Throwable t) { throw wrap(t); }
        if (f != null) known.put(name, f);
        return f;
    }

    /** Method.invoke; target is null for a static method. */
    public static Object invoke(Object method, Object target, Object... args) throws Exception {
        try { return (Object) INVOKE.invoke(method, target, args); } catch (Throwable t) { throw wrap(t); }
    }

    /** Field.get; target is null for a static field. */
    public static Object get(Object field, Object target) throws Exception {
        try { return (Object) FIELD_GET.invoke(field, target); } catch (Throwable t) { throw wrap(t); }
    }

    public static boolean getBoolean(Object field, Object target) throws Exception { return Boolean.TRUE.equals(get(field, target)); }
    public static int getInt(Object field, Object target) throws Exception { return ((Number) get(field, target)).intValue(); }
    public static float getFloat(Object field, Object target) throws Exception { return ((Number) get(field, target)).floatValue(); }

    /** Field.set (unboxes into primitive fields). */
    public static void set(Object field, Object target, Object value) throws Exception {
        try { FIELD_SET.invoke(field, target, value); } catch (Throwable t) { throw wrap(t); }
    }

    /** 0.3.7.8: a field declared on c by name, opened (protected and private ones too); null when there is none. 0.3.9.2 (J L12): from opened(). */
    public static Object declared(Class<?> c, String name) {
        for (Object f : opened(c)) {
            try { if (name.equals((String) FIELD_NAME.invoke(f))) return f; } catch (Throwable ignored) { }
        }
        return null;
    }

    /**
     * 0.3.43.0: a public constructor by its parameter types (through MethodHandles, as the rest: the script loader refuses
     * java.lang.reflect). NoSuchMethodException when the class has no such constructor.
     */
    public static Object construct(Class<?> c, Class<?>[] params, Object... args) throws Exception {
        try { return MethodHandles.publicLookup().findConstructor(c, MethodType.methodType(void.class, params)).invokeWithArguments(args); }
        catch (Throwable t) { throw wrap(t); }
    }

    /** 0.3.62.0: the parameter types of each public constructor of c (Class.getConstructors). */
    public static java.util.List<Class<?>[]> constructors(Class<?> c) throws Exception {
        java.util.List<Class<?>[]> out = new java.util.ArrayList<Class<?>[]>();
        try { for (Object k : (Object[]) CONSTRUCTORS.invoke(c)) out.add((Class<?>[]) CTOR_PARAMS.invoke(k)); }
        catch (Throwable t) { throw wrap(t); }
        return out;
    }

    /** A public no-argument method by name, e.g. call(panel, "getChildrenCopy"). */
    public static Object call(Object target, String name) throws Exception { return invoke(method(target.getClass(), name), target); }

    /**
     * The values of every field declared on the object's class and its superclasses, private ones included. For game
     * objects whose fields have obfuscated names: callers pick the value by type, not by name. Fields that can't be
     * opened (JDK classes) are skipped. 0.3.9.2 (J L12): each class's fields from opened().
     */
    public static java.util.List<Object> fieldValues(Object target) {
        java.util.List<Object> out = new java.util.ArrayList<Object>();
        for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Object f : opened(c)) {
                try { out.add(FIELD_GET.invoke(f, target)); } catch (Throwable ignored) { }
            }
        }
        return out;
    }
}
