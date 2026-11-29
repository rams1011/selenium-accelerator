package com.accelerator.data;

import org.testng.annotations.DataProvider;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * TestNG data providers for {@link TestData}. Use {@code "testData"} (rows run in parallel, up to
 * data-provider-thread-count / -Dthreads) or {@code "testDataInOrder"} (one row after another).
 */
public final class DataProviders {

    private DataProviders() {
    }

    @DataProvider(name = "testData", parallel = true)
    public static Object[][] testData(Method method) {
        return rowsFor(method);
    }

    @DataProvider(name = "testDataInOrder")
    public static Object[][] testDataInOrder(Method method) {
        return rowsFor(method);
    }

    /** The rows of the method's {@link TestData} file, converted to its parameter types. */
    public static Object[][] rowsFor(Method method) {
        TestData data = method.getAnnotation(TestData.class);
        if (data == null) {
            throw new IllegalStateException(method.getDeclaringClass().getSimpleName() + "." + method.getName()
                    + " uses the testData provider but has no @TestData(\"file\") annotation");
        }
        List<Map<String, Object>> rows = DataSource.rows(data.value(), data.where());
        if (rows.isEmpty()) {
            throw new IllegalStateException("No rows in " + data.value()
                    + (data.where().isBlank() ? "" : " matching " + data.where()));
        }
        Object[][] out = new Object[rows.size()][];
        for (int i = 0; i < rows.size(); i++) {
            try {
                out[i] = arguments(method, rows.get(i));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(data.value() + " row " + (i + 1) + ": " + e.getMessage(), e);
            }
        }
        return out;
    }

    private static Object[] arguments(Method method, Map<String, Object> row) {
        Parameter[] params = method.getParameters();
        if (params.length == 1 && Map.class.isAssignableFrom(params[0].getType())) {
            return new Object[]{row};
        }
        if (params.length == 1 && !isSimple(params[0].getType())) {
            return new Object[]{convert(row, params[0], "the row")};
        }
        boolean byName = params.length > 0 && params[0].isNamePresent()
                && java.util.Arrays.stream(params).allMatch(p -> row.containsKey(p.getName()));
        List<Object> values = new ArrayList<>(row.values());
        if (!byName && values.size() < params.length) {
            throw new IllegalArgumentException("has " + values.size() + " columns " + row.keySet() + " but "
                    + method.getName() + " takes " + params.length + " parameters");
        }
        Object[] args = new Object[params.length];
        for (int p = 0; p < params.length; p++) {
            Object value = byName ? row.get(params[p].getName()) : values.get(p);
            args[p] = convert(value, params[p], byName ? "column " + params[p].getName() : "column " + (p + 1));
        }
        return args;
    }

    private static Object convert(Object value, Parameter param, String what) {
        try {
            return DataSource.convert(value, param.getParameterizedType());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(what + " (" + value + ") can't be read as " + param.getType().getSimpleName()
                    + ": " + e.getMessage().lines().findFirst().orElse(""), e);
        }
    }

    private static boolean isSimple(Class<?> type) {
        return type.isPrimitive() || type.isEnum() || type == String.class || Number.class.isAssignableFrom(type)
                || type == Boolean.class || type == Character.class || Temporal.class.isAssignableFrom(type);
    }
}
