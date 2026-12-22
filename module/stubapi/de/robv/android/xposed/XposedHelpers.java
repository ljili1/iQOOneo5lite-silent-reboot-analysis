package de.robv.android.xposed;

import java.lang.reflect.Member;

/** 编译期桩。 */
public final class XposedHelpers {

    private XposedHelpers() {
    }

    public static Class<?> findClass(String className, ClassLoader classLoader) {
        return null;
    }

    public static Object callStaticMethod(Class<?> clazz, String methodName, Object... args) {
        return null;
    }

    public static Object callMethod(Object obj, String methodName, Object... args) {
        return null;
    }

    public static Object getObjectField(Object obj, String fieldName) {
        return null;
    }

    public static Member findMethodExact(Class<?> clazz, String methodName, Object... parameterTypes) {
        return null;
    }
}
