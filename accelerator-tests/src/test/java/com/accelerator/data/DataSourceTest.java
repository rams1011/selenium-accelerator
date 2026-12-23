package com.accelerator.data;

import com.accelerator.secrets.SecretMasker;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public class DataSourceTest {

    public record Login(String username, String password, String expectedError) {
    }

    @Test
    public void csvHandlesQuotesCommentsBlankLinesAndBom() {
        List<Map<String, Object>> rows = DataSource.csv("﻿key,text,n\n# comment\n\na,\"x, y\",1\nb,\"say \"\"hi\"\"\",2\n");
        Assert.assertEquals(rows.size(), 2);
        Assert.assertEquals(rows.get(0).get("key"), "a");
        Assert.assertEquals(rows.get(0).get("text"), "x, y");
        Assert.assertEquals(rows.get(1).get("text"), "say \"hi\"");
    }

    @Test
    public void whereKeepsMatchingRows() {
        List<Map<String, Object>> rows = DataSource.rows("testdata/logins.csv", "run=yes");
        Assert.assertFalse(rows.isEmpty());
        Assert.assertTrue(rows.stream().allMatch(r -> "yes".equals(r.get("run"))));
        Assert.assertTrue(DataSource.rows("testdata/logins.csv", "").size() >= rows.size());
    }

    @Test
    public void rowsConvertToRecordsByColumnName() {
        Login login = DataSource.row("testdata/logins.csv", "wrong-user", Login.class);
        Assert.assertEquals(login.username(), "wronguser");
        Assert.assertTrue(login.expectedError().contains("invalid"));
    }

    @Test
    public void passwordColumnsAreMaskedInReports() {
        Login login = DataSource.row("testdata/logins.csv", "wrong-user", Login.class);
        Assert.assertEquals(SecretMasker.mask("typed " + login.password()), "typed " + SecretMasker.MASK);
    }

    @Test
    public void placeholdersAreResolvedInNestedYaml() throws Exception {
        Path file = Files.createTempFile("rows", ".yaml");
        Files.writeString(file, """
                - key: nested
                  trip:
                    when: ${today+2}
                    legs: ["${today}", plain]
                """);
        Map<String, Object> row = DataSource.row(file.toString(), "nested");
        @SuppressWarnings("unchecked")
        Map<String, Object> trip = (Map<String, Object>) row.get("trip");
        Assert.assertEquals(trip.get("when"), LocalDate.now().plusDays(2).toString());
        Assert.assertEquals(trip.get("legs"), List.of(LocalDate.now().toString(), "plain"));
    }

    @Test
    public void valuesConvertToTypes() {
        Assert.assertEquals(DataSource.convert("42", Integer.class), 42);
        Assert.assertEquals(DataSource.convert("2026-12-14", LocalDate.class), LocalDate.of(2026, 12, 14));
        Assert.assertNull(DataSource.convert("", Integer.class), "empty cell is null for numbers");
    }
}
