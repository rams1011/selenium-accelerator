package com.accelerator.data;

import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

public class FormDataTest {

    private static final PageModel PAGE = PageFileReader.read("Sign Up", """
            schemaVersion: 2
            elements:
              Email: {kind: field, locators: [id=email], rules: {required: true}, data: contact_email}
              Username: {kind: field, locators: [id=username], rules: {required: true, minLength: 3, maxLength: 12}}
              Zip: {kind: field, locators: [id=zip], rules: {pattern: "[0-9]{6}"}}
              Age: {kind: field, locators: [id=age], rules: {min: "18", max: "99"}}
              Start: {kind: field, locators: [id=start], rules: {min: "2026-01-01", max: "2026-12-31"}}
              Country: {kind: dropdown, locators: [id=country], rules: {required: true, options: [India, Japan]}}
              Code: {locators: [id=code], rules: {pattern: "[A-Z]{2}-[0-9]+"}}
              Terms: {kind: checkbox, locators: [id=terms], rules: {required: true}}
              Newsletter: {kind: checkbox, locators: [id=news]}
              Locked: {kind: field, locators: [id=locked], rules: {readonly: true}}
              Photo: {kind: file, locators: [id=photo]}
              Save: {kind: button, locators: [id=save]}
              Plain: id=plain
            """, "test");

    @Test
    public void fieldsAreTheElementsThatTakeAValue() {
        List<String> columns = FormData.fields(PAGE).stream().map(FormData.Field::column).toList();
        Assert.assertEquals(columns, List.of("contact_email", "Username", "Zip", "Age", "Start", "Country", "Code",
                "Terms", "Newsletter"), "no read-only field, file input, button or plain element; data: names the column");
    }

    @Test
    public void theValidRowKeepsEveryRule() {
        FormData.Result r = FormData.rows(PAGE);
        Map<String, String> v = r.valid().values();
        Assert.assertTrue(v.get("contact_email").endsWith("@example.com"), v.toString());
        Assert.assertTrue(v.get("Username").length() >= 3 && v.get("Username").length() <= 12, v.toString());
        Assert.assertTrue(v.get("Zip").matches("[0-9]{6}"), v.toString());
        Assert.assertEquals(v.get("Age"), "58");
        Assert.assertEquals(v.get("Start"), "2026-07-02");
        Assert.assertEquals(v.get("Country"), "India");
        Assert.assertTrue(v.get("Code").matches("[A-Z]{2}-[0-9]+") && v.get("Code").length() <= 11, "short: " + v);
        Assert.assertEquals(v.get("Terms"), "true");
        Assert.assertEquals(v.get("Newsletter"), "", "an optional checkbox is left alone");
        Assert.assertTrue(r.notes().isEmpty(), r.notes().toString());
    }

    @Test
    public void eachOtherRowBreaksOneRule() {
        FormData.Result r = FormData.rows(PAGE);
        Map<String, FormData.Row> byKey = new java.util.LinkedHashMap<>();
        r.rows().forEach(row -> byKey.put(row.key(), row));
        Assert.assertEquals(List.copyOf(byKey.keySet()), List.of("valid", "contact_email empty", "Username empty",
                "Username too short", "Username too long", "Zip wrong format", "Age below min", "Age above max",
                "Start before min", "Start after max", "Country empty", "Code wrong format", "Terms not ticked"));
        Assert.assertEquals(byKey.get("Username too short").values().get("Username").length(), 2);
        Assert.assertEquals(byKey.get("Username too long").values().get("Username").length(), 13);
        Assert.assertEquals(byKey.get("Zip wrong format").values().get("Zip"), "x");
        Assert.assertEquals(byKey.get("Age below min").values().get("Age"), "17");
        Assert.assertEquals(byKey.get("Start after max").values().get("Start"), "2027-01-01");
        Assert.assertEquals(byKey.get("Terms not ticked").values().get("Terms"), "false");
        FormData.Row zip = byKey.get("Zip wrong format");
        Assert.assertFalse(zip.valid());
        Assert.assertEquals(zip.rule(), "Zip: pattern [0-9]{6}");
        Assert.assertEquals(zip.element(), "Zip");
        Assert.assertEquals(zip.values().get("Username"), r.valid().values().get("Username"), "other fields stay valid");
    }

    @Test
    public void csvHasInfoColumnsThenFields() {
        String csv = FormData.rows(PAGE).csv("Made by a test");
        List<String> lines = csv.lines().toList();
        Assert.assertEquals(lines.get(0), "# Made by a test");
        Assert.assertEquals(lines.get(1), "key,expect,rule,contact_email,Username,Zip,Age,Start,Country,Code,Terms,Newsletter");
        Assert.assertTrue(lines.get(2).startsWith("valid,valid,,"), lines.get(2));
        Assert.assertEquals(lines.size(), 2 + 13);
        Assert.assertEquals(FormData.csvLine(List.of("a,b", "say \"hi\"", "#1", "x")), "\"a,b\",\"say \"\"hi\"\"\",\"#1\",x\n");
    }

    @Test
    public void unboundedRepeatsAreCappedForGenerating() {
        Assert.assertEquals(FormData.bounded("[a-z]+"), "[a-z]{1,8}");
        Assert.assertEquals(FormData.bounded("a*b+"), "a{0,8}b{1,8}");
        Assert.assertEquals(FormData.bounded("[+*]\\+"), "[+*]\\+", "inside a class or escaped: unchanged");
    }
}
