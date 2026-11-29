package com.accelerator.utils;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/**
 * Reads JSON test data from the classpath (src/test/resources/testdata/...).
 * Use {@link #asDataProvider(String)} straight from a TestNG @DataProvider.
 *
 * <p>Kept for existing tests. New tests should use {@link com.accelerator.data.TestData} with
 * {@link com.accelerator.data.DataProviders} (CSV, Excel, JSON, YAML; rows mapped to typed parameters).
 */
public final class TestDataReader {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private TestDataReader() {
    }

    /** JSON array of objects -> list of maps. */
    public static List<Map<String, Object>> readList(String resource) {
        try (InputStream in = open(resource)) {
            return MAPPER.readValue(in, new TypeReference<>() {
            });
        } catch (IOException e) {
            throw new IllegalStateException("Could not read test data " + resource, e);
        }
    }

    /** JSON array -> typed POJOs. */
    public static <T> List<T> readList(String resource, Class<T> type) {
        try (InputStream in = open(resource)) {
            return MAPPER.readValue(in, MAPPER.getTypeFactory().constructCollectionType(List.class, type));
        } catch (IOException e) {
            throw new IllegalStateException("Could not read test data " + resource, e);
        }
    }

    /** Each JSON object becomes one row with a single Map argument. */
    public static Object[][] asDataProvider(String resource) {
        List<Map<String, Object>> rows = readList(resource);
        Object[][] data = new Object[rows.size()][1];
        for (int i = 0; i < rows.size(); i++) {
            data[i][0] = rows.get(i);
        }
        return data;
    }

    private static InputStream open(String resource) {
        InputStream in = TestDataReader.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            throw new IllegalArgumentException("Test data not found on classpath: " + resource);
        }
        return in;
    }
}
