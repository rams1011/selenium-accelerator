package com.accelerator.data;

import com.accelerator.bdd.context.ValueResolver;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Fake data, filled records and the Database helper (on an in-memory H2 database). */
public class TestDataGenerationTest {

    public enum Tier { BRONZE, SILVER, GOLD }

    public record Address(String street, String city, String postcode, String country) {
    }

    public record Customer(String firstName, String lastName, String email, String phone, String company,
                           Address address, LocalDate birthDate, Tier tier, int quantity, BigDecimal creditLimit,
                           boolean active, String notes) {
    }

    @Test
    public void valuesHaveTheRightShape() {
        Assert.assertTrue(Fake.value("email").matches("[a-z.]+\\.[\\w-]+\\.\\d+@example\\.com"), Fake.value("email"));
        Assert.assertNotEquals(Fake.email(), Fake.email(), "emails are unique");
        Assert.assertTrue(Fake.value("number:5").matches("\\d{5}"));
        Assert.assertTrue(Fake.value("iban:NL").startsWith("NL"));
        Assert.assertFalse(Fake.value("fullName").isBlank());
        Assert.assertFalse(Fake.value("Address.streetName").isBlank(), "Datafaker expressions");
        Assert.assertTrue(LocalDate.parse(Fake.value("birthday")).isBefore(LocalDate.now().minusYears(19)));
        Assert.assertTrue(ValueResolver.resolve("${fake:city}, ${fake:country}").matches(".+, .+"));
    }

    @Test
    public void recordsAreFilledFromFieldNames() {
        Customer c = Fake.fill(Customer.class, Map.of("company", "Acme", "quantity", "3"));
        Assert.assertEquals(c.company(), "Acme", "given values win");
        Assert.assertEquals(c.quantity(), 3, "given values are converted");
        Assert.assertTrue(c.email().endsWith("@example.com"));
        Assert.assertNotNull(c.address().city(), "nested records are filled");
        Assert.assertNotNull(c.tier());
        Assert.assertTrue(c.birthDate().isBefore(LocalDate.now().minusYears(19)), "birth dates are in the past");
        Assert.assertTrue(c.creditLimit().signum() > 0);
        Assert.assertTrue(c.notes().length() > 20, "notes get a paragraph");
    }

    // ------------------------------------------------------------------ database

    @BeforeClass
    public void database() {
        System.setProperty("db.unit.url", "jdbc:h2:mem:unit;DB_CLOSE_DELAY=-1");
        System.setProperty("db.unit.user", "sa");
        Database.of("unit").update("create table customers (id int auto_increment primary key, name varchar(80), city varchar(40))");
    }

    @AfterClass(alwaysRun = true)
    public void dropDatabase() {
        Database.of("unit").update("drop table customers");
        System.clearProperty("db.unit.url");
        System.clearProperty("db.unit.user");
    }

    @Test
    public void rowsAreInsertedQueriedAndCleanedUp() {
        Database db = Database.of("unit");
        Map<String, Object> keys = db.insertAndCleanUp("customers", Map.of("name", Fake.value("fullName"), "city", "Pune"), "id");
        db.insertAndCleanUp("customers", Map.of("id", 9001, "name", "Ada", "city", "Pune"), "id");
        Assert.assertNotNull(keys.get("id"), "generated key");
        Assert.assertEquals(((Number) db.value("select count(*) from customers where city = ?", "Pune")).intValue(), 2);
        List<Map<String, Object>> rows = db.query("select name from customers where id = ?", 9001);
        Assert.assertEquals(rows.get(0).get("name"), "Ada");
        Assert.assertEquals(Cleanup.pending(), 2);

        Cleanup.runAll();
        Assert.assertEquals(((Number) db.value("select count(*) from customers")).intValue(), 0, "both rows deleted");
    }

    @Test
    public void namesAreChecked() {
        Assert.expectThrows(IllegalArgumentException.class,
                () -> Database.of("unit").insert("customers; drop table x", Map.of("name", "x")));
        Assert.expectThrows(IllegalStateException.class, () -> Database.of("missing"));
    }
}
