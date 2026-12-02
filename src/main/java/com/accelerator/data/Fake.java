package com.accelerator.data;

import com.accelerator.config.ConfigManager;
import net.datafaker.Faker;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Realistic test data, so tests don't all use "Test User" and "123 Main St".
 * <pre>
 *   Fake.value("city")                        // a city name
 *   Fake.email()                              // unique for the run: ada.lovelace.2612011432-k7qd.3@example.com
 *   Fake.faker().finance().iban("DE")         // anything Datafaker offers
 *   Customer c = Fake.fill(Customer.class, Map.of("country", "India"));    // a record filled by field names
 *   When I enter "${fake:fullName}" into "Name"                            # in a feature
 * </pre>
 * {@code fake.locale} (default {@code en}, e.g. {@code en-IN}, {@code de}) sets the language and formats;
 * {@code fake.seed} makes the values repeatable. Email addresses use example.com, which never delivers mail.
 */
public final class Fake {

    private static final AtomicLong COUNTER = new AtomicLong();
    private static final ThreadLocal<Faker> FAKER = ThreadLocal.withInitial(Fake::newFaker);

    private Fake() {
    }

    /** Datafaker for this thread, in {@code fake.locale}. */
    public static Faker faker() {
        return FAKER.get();
    }

    /**
     * A value by name: fullName, firstName, lastName, email, phone, username, password, company, jobTitle, street,
     * city, state, zip, country, iban, creditCard (test number), uuid, word, sentence, paragraph, number:6,
     * date (within the next year), pastDate, birthday, url. Anything else is read as a Datafaker expression,
     * e.g. "Address.city" or "#{Name.first_name}".
     */
    public static String value(String what) {
        Faker f = faker();
        String w = what.trim();
        int colon = w.indexOf(':');
        String arg = colon < 0 ? null : w.substring(colon + 1).trim();
        String key = (colon < 0 ? w : w.substring(0, colon)).toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return switch (key) {
            case "name", "fullname" -> f.name().fullName();
            case "firstname" -> f.name().firstName();
            case "lastname", "surname" -> f.name().lastName();
            case "email" -> email();
            case "phone", "mobile", "phonenumber" -> f.phoneNumber().cellPhone();
            case "username", "login" -> f.credentials().username() + COUNTER.incrementAndGet();
            case "password" -> f.credentials().password(12, 20, true, true, true);
            case "company", "organisation", "organization" -> f.company().name();
            case "jobtitle", "job" -> f.job().title();
            case "street", "address", "streetaddress" -> f.address().streetAddress();
            case "city" -> f.address().city();
            case "state", "region" -> f.address().state();
            case "zip", "zipcode", "postcode", "postalcode" -> f.address().zipCode();
            case "country" -> f.address().country();
            case "iban" -> f.finance().iban(arg == null ? "DE" : arg);
            case "creditcard", "card" -> testCard();
            case "uuid" -> java.util.UUID.randomUUID().toString();
            case "word" -> f.lorem().word();
            case "sentence" -> f.lorem().sentence();
            case "paragraph" -> f.lorem().paragraph();
            case "number" -> f.number().digits(arg == null ? 6 : Integer.parseInt(arg));
            case "date", "futuredate" -> LocalDate.now().plusDays(1 + f.random().nextInt(365)).toString();
            case "pastdate" -> LocalDate.now().minusDays(1 + f.random().nextInt(365)).toString();
            case "birthday", "dateofbirth", "dob" -> LocalDate.now().minusYears(20 + f.random().nextInt(40))
                    .minusDays(f.random().nextInt(365)).toString();
            case "url", "website" -> f.internet().url();
            default -> f.expression(w.startsWith("#{") ? w : "#{" + w + "}");
        };
    }

    /** A unique address at example.com (reserved: mail to it is never delivered). */
    public static String email() {
        Faker f = faker();
        String local = (f.name().firstName() + "." + f.name().lastName()).toLowerCase(Locale.ROOT).replaceAll("[^a-z.]", "");
        return local + "." + RunContext.id() + "." + COUNTER.incrementAndGet() + "@example.com";
    }

    /** A card number from the payment providers' published test ranges (Visa 4111..., passes the Luhn check). */
    public static String testCard() {
        return "4111111111111111";
    }

    /** A record or a class with a no-argument constructor, with every field filled from its name and type. */
    public static <T> T fill(Class<T> type) {
        return fill(type, Map.of());
    }

    /** As {@link #fill(Class)}, with some fields given: {@code fill(Customer.class, Map.of("city", "Pune"))}. */
    public static <T> T fill(Class<T> type, Map<String, ?> given) {
        try {
            if (type.isRecord()) {
                RecordComponent[] parts = type.getRecordComponents();
                Object[] args = new Object[parts.length];
                Class<?>[] types = new Class<?>[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    types[i] = parts[i].getType();
                    args[i] = given.containsKey(parts[i].getName())
                            ? DataSource.convert(given.get(parts[i].getName()), parts[i].getGenericType())
                            : guess(parts[i].getName(), parts[i].getType(), parts[i].getGenericType());
                }
                Constructor<T> c = type.getDeclaredConstructor(types);
                c.setAccessible(true);
                return c.newInstance(args);
            }
            Constructor<T> c = type.getDeclaredConstructor();
            c.setAccessible(true);
            T obj = c.newInstance();
            for (Class<?> k = type; k != null && k != Object.class; k = k.getSuperclass()) {
                for (Field f : k.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || Modifier.isFinal(f.getModifiers())) {
                        continue;
                    }
                    f.setAccessible(true);
                    f.set(obj, given.containsKey(f.getName())
                            ? DataSource.convert(given.get(f.getName()), f.getGenericType())
                            : guess(f.getName(), f.getType(), f.getGenericType()));
                }
            }
            return obj;
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("Can't fill " + type.getSimpleName()
                    + ": it needs to be a record or have a no-argument constructor", e);
        }
    }

    /** A value for a field, from its name first ("email", "city", "birthDate") and its type second. */
    static Object guess(String name, Class<?> type, Type generic) {
        Faker f = faker();
        String n = name.toLowerCase(Locale.ROOT);
        if (type == String.class) {
            for (String[] rule : NAME_RULES) {
                for (int i = 1; i < rule.length; i++) {
                    if (n.contains(rule[i])) {
                        return value(rule[0]);
                    }
                }
            }
            return f.lorem().word();
        }
        if (type == int.class || type == Integer.class) {
            return n.contains("year") ? 2000 + f.random().nextInt(30) : 1 + f.random().nextInt(n.contains("quantity") || n.contains("count") ? 10 : 1000);
        }
        if (type == long.class || type == Long.class) {
            return (long) (1 + f.random().nextInt(100_000));
        }
        if (type == double.class || type == Double.class) {
            return Math.round(f.random().nextDouble() * 100_000) / 100.0;
        }
        if (type == BigDecimal.class) {
            return BigDecimal.valueOf(1 + f.random().nextInt(100_000), 2);
        }
        if (type == boolean.class || type == Boolean.class) {
            return f.random().nextBoolean();
        }
        if (type == LocalDate.class) {
            return LocalDate.parse(value(n.contains("birth") || n.contains("dob") ? "birthday"
                    : n.contains("past") || n.contains("created") || n.contains("since") ? "pastDate" : "date"));
        }
        if (type == LocalDateTime.class) {
            return LocalDateTime.now().plusHours(1 + f.random().nextInt(24 * 30)).withNano(0);
        }
        if (type.isEnum()) {
            Object[] values = type.getEnumConstants();
            return values[f.random().nextInt(values.length)];
        }
        if (type.isRecord() || (!type.isPrimitive() && !type.getName().startsWith("java."))) {
            return fill(type);
        }
        return null;   // collections and other types are left empty
    }

    /** Field name fragments -> value(...) name; first match wins, so specific rules come first. */
    private static final String[][] NAME_RULES = {
            {"email", "email", "mail"},
            {"firstName", "firstname", "givenname", "forename"},
            {"lastName", "lastname", "surname", "familyname"},
            {"username", "username", "login", "userid"},
            {"password", "password", "passwd", "pwd"},
            {"phone", "phone", "mobile", "tel"},
            {"company", "company", "organisation", "organization", "employer"},
            {"jobTitle", "jobtitle", "position", "role"},
            {"street", "street", "address", "line1"},
            {"city", "city", "town"},
            {"state", "state", "region", "province"},
            {"zip", "zip", "postcode", "postal"},
            {"country", "country"},
            {"iban", "iban"},
            {"creditCard", "cardnumber", "creditcard"},
            {"url", "url", "website", "link"},
            {"fullName", "fullname", "name", "traveller", "customer", "contact"},
            {"sentence", "title", "subject", "purpose", "reason", "summary"},
            {"paragraph", "description", "comment", "notes", "note", "message", "text", "body"},
            {"uuid", "uuid", "guid", "reference", "ref"},
    };

    private static Faker newFaker() {
        Locale locale = Locale.forLanguageTag(ConfigManager.get("fake.locale", "en"));
        String seed = ConfigManager.get("fake.seed", "");
        return seed.isEmpty() ? new Faker(locale) : new Faker(locale, new Random(Long.parseLong(seed)));
    }
}
