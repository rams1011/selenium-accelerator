package com.accelerator.data;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import com.accelerator.secrets.Secrets;
import io.qameta.allure.Allure;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Test data straight in the database, for applications without an API for everything: insert what a test needs,
 * check what the application wrote, and remove it afterwards.
 * <pre>
 *   db.main.url=jdbc:postgresql://qa-db:5432/app       config
 *   db.main.user=qa_tests                                config
 *   db.main.password                                     secret (UI_DB_MAIN_PASSWORD, secrets.dir or Vault)
 *
 *   Database db = Database.of("main");
 *   db.insertAndCleanUp("customers", Map.of("id", 9001, "name", Fake.value("fullName")), "id");
 *   int open = db.value("select count(*) from orders where customer_id = ?", 9001);
 * </pre>
 * Statements always use parameters ({@code ?}); table and column names are checked to be plain identifiers.
 * The project adds its database's JDBC driver as a test dependency.
 */
public final class Database {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)?");

    private final String name;
    private final String url;
    private final String user;
    private final String password;

    private Database(String name, String url, String user, String password) {
        this.name = name;
        this.url = url;
        this.user = user;
        this.password = password;
    }

    /** The database configured as {@code db.<name>.url}, {@code .user} and the secret {@code .password}. */
    public static Database of(String name) {
        String prefix = "db." + name + ".";
        String url = ConfigManager.get(prefix + "url");
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("No database '" + name + "': set " + prefix + "url (and " + prefix
                    + "user, and the secret " + prefix + "password)");
        }
        return new Database(name, url, ConfigManager.get(prefix + "user", ""),
                Secrets.find(prefix + "password").orElse(""));
    }

    /** Rows as column -> value (column names in lower case). */
    public List<Map<String, Object>> query(String sql, Object... params) {
        return step("Query " + name + ": " + sql, params, c -> {
            try (PreparedStatement s = prepare(c, sql, params); ResultSet rs = s.executeQuery()) {
                return rows(rs);
            }
        });
    }

    /** The first column of the first row, or null. */
    @SuppressWarnings("unchecked")
    public <T> T value(String sql, Object... params) {
        List<Map<String, Object>> rows = query(sql, params);
        return rows.isEmpty() ? null : (T) rows.get(0).values().iterator().next();
    }

    /** INSERT, UPDATE or DELETE; returns the number of rows changed. */
    public int update(String sql, Object... params) {
        return step("Update " + name + ": " + sql, params, c -> {
            try (PreparedStatement s = prepare(c, sql, params)) {
                return s.executeUpdate();
            }
        });
    }

    /** Inserts a row; returns the keys the database generated (empty if none). */
    public Map<String, Object> insert(String table, Map<String, ?> row) {
        checkIdentifier(table);
        row.keySet().forEach(Database::checkIdentifier);
        String sql = "insert into " + table + " (" + String.join(", ", row.keySet()) + ") values ("
                + String.join(", ", row.keySet().stream().map(k -> "?").toList()) + ")";
        Object[] params = row.values().toArray();
        return step("Insert into " + name + "." + table + ": " + row.keySet(), params, c -> {
            try (PreparedStatement s = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                bind(s, params);
                s.executeUpdate();
                try (ResultSet keys = s.getGeneratedKeys()) {
                    List<Map<String, Object>> generated = rows(keys);
                    return generated.isEmpty() ? Map.of() : generated.get(0);
                }
            }
        });
    }

    /**
     * Inserts a row and deletes it again after the test ({@link Cleanup}), by {@code keyColumn}: its value from the
     * row, or the one the database generated.
     */
    public Map<String, Object> insertAndCleanUp(String table, Map<String, ?> row, String keyColumn) {
        checkIdentifier(keyColumn);
        Map<String, Object> generated = insert(table, row);
        Object key = row.containsKey(keyColumn) ? row.get(keyColumn)
                : generated.getOrDefault(keyColumn.toLowerCase(), generated.values().stream().findFirst().orElse(null));
        if (key == null) {
            throw new IllegalStateException("No value for " + keyColumn + " after inserting into " + table + ": can't clean it up");
        }
        deleteAfterTest(table, keyColumn + " = ?", key);
        Map<String, Object> out = new LinkedHashMap<>(generated);
        out.putIfAbsent(keyColumn.toLowerCase(), key);
        return out;
    }

    /** Deletes the matching rows after the test, e.g. rows the application created during it. */
    public void deleteAfterTest(String table, String where, Object... params) {
        checkIdentifier(table);
        Cleanup.register("Delete from " + name + "." + table + " where " + where + " " + Arrays.toString(params),
                () -> update("delete from " + table + " where " + where, params));
    }

    // ------------------------------------------------------------------ internals

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    private <T> T step(String description, Object[] params, Work<T> work) {
        Object[] result = new Object[1];
        Allure.step(SecretMasker.mask(description + (params.length == 0 ? "" : " " + Arrays.toString(params))), () -> {
            try (Connection c = java.sql.DriverManager.getConnection(url, user, password)) {
                result[0] = work.run(c);
            } catch (SQLException e) {
                throw new IllegalStateException("Database " + name + ": " + e.getMessage(), e);
            }
        });
        @SuppressWarnings("unchecked")
        T t = (T) result[0];
        return t;
    }

    private static PreparedStatement prepare(Connection c, String sql, Object[] params) throws SQLException {
        PreparedStatement s = c.prepareStatement(sql);
        bind(s, params);
        return s;
    }

    private static void bind(PreparedStatement s, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            s.setObject(i + 1, params[i]);
        }
    }

    private static List<Map<String, Object>> rows(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        List<Map<String, Object>> out = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                row.put(meta.getColumnLabel(i).toLowerCase(), rs.getObject(i));
            }
            out.add(row);
        }
        return out;
    }

    private static void checkIdentifier(String name) {
        if (!IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("Not a plain table or column name: " + name);
        }
    }
}
