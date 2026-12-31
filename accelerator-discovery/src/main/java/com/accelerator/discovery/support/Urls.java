package com.accelerator.discovery.support;

import com.accelerator.config.ConfigManager;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * How the generator reads addresses: which part names a page, when two addresses are the same page, which addresses
 * are never followed, and how they are shown relative to the application. No browser and no files.
 */
public final class Urls {

    /** A path segment that is a record id: digits, a long hex or uuid, or a code such as "EC-2026-00002". */
    public static final Pattern ID = Pattern.compile("\\d+|[0-9a-fA-F-]{16,}|[A-Z]{2,}-\\d[\\d-]*");
    /** Addresses that sign out, delete or download: never followed or clicked. */
    public static final Pattern SKIP = Pattern.compile(
            "(?i)(log-?out|sign-?out|logoff|delete|remove|destroy|unsubscribe|\\.(pdf|zip|csv|xlsx?|docx?|png|jpe?g|gif|svg)$)");

    private Urls() {
    }

    /** Without the #fragment, unless it is a client-side route ("#/orders", "#!/orders"). */
    public static String clean(String url) {
        int hash = url.indexOf('#');
        if (hash < 0) {
            return url;
        }
        String fragment = url.substring(hash + 1);
        return fragment.startsWith("/") || fragment.startsWith("!/") ? url : url.substring(0, hash);
    }

    /** The path a page is known by: the hash route if the app uses one, else the url path. */
    private static String routePath(String url) {
        String c = clean(url);
        int hash = c.indexOf('#');
        if (hash >= 0) {
            return c.substring(hash + 1).replaceFirst("^!", "").replaceAll("\\?.*$", "");
        }
        return URI.create(c).getPath();
    }

    /** What starts a new word inside one: "addEmployee", "PDFList". */
    private static final String CAMEL = "(?<=[a-z\\d])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])";

    /**
     * "/trips/new" -> "Trips New", "/orders/17" -> "Orders Details", "/" -> "Home", "/#/settings" -> "Settings",
     * "/web/index.php/pim/addEmployee" -> "Pim Add Employee", "/viewPersonalDetails/empNumber/7" -> "View Personal
     * Details" (what only says which id follows is left out). Use {@code PageFiles#nameFor} for a page of a project.
     */
    public static String pageName(String url) {
        List<String> all = Arrays.stream(routePath(url).split("/")).filter(s -> !s.isBlank()).toList();
        int front = all.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList().lastIndexOf("index.php");
        List<String> parts = all.subList(front < all.size() - 1 ? front + 1 : 0, all.size()).stream()
                .map(s -> s.replaceAll("\\.(html?|aspx?|php|jsp)$", ""))
                .filter(s -> !s.equalsIgnoreCase("index"))
                .toList();
        if (parts.isEmpty()) {
            return "Home";
        }
        List<String> words = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            if (ID.matcher(parts.get(i)).matches()) {
                if (words.isEmpty() || !words.get(words.size() - 1).matches("(?i)details?")) {
                    words.add("details");
                }
            } else if (i + 1 == parts.size() || !ID.matcher(parts.get(i + 1)).matches() || !saysId(words(parts.get(i)))) {
                words.addAll(words(parts.get(i)));
            }
        }
        return words.stream()
                .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(" "));
    }

    private static List<String> words(String segment) {
        return Arrays.stream(segment.split("[-_\\s]+|" + CAMEL)).filter(w -> !w.isEmpty()).toList();
    }

    /** "empNumber", "order_id", "id": the name of the id after it in the address. */
    private static boolean saysId(List<String> words) {
        String last = words.isEmpty() ? "" : words.get(words.size() - 1).toLowerCase(Locale.ROOT);
        return last.equals("id") || words.size() > 1 && List.of("number", "num", "no", "code", "key", "ref", "uuid").contains(last);
    }

    /** Pages that differ only by ids or the query string are the same page; hash routes count. */
    public static String key(String url) {
        // a page file's url pattern (/orders/{id}) is the same page as the urls it stands for
        String c = clean(url).replaceAll("(?<!\\$)\\{\\w+}", "0");
        int hash = c.indexOf('#');
        String path = URI.create(hash < 0 ? c : c.substring(0, hash)).getPath();
        String route = hash < 0 ? "" : "#" + routePath(c);
        return Arrays.stream((path + route).split("/")).map(s -> ID.matcher(s).matches() ? "{id}" : s)
                .collect(Collectors.joining("/"));
    }

    /**
     * The url a page file is written with: after the base url, with every path segment that is a record id as a
     * parameter. "/orders/17" -> "/orders/{id}", "/customers/5/orders/17" -> "/customers/{id}/orders/{id2}",
     * "/#/orders/17" -> "/#/orders/{id}". The query string stays as it is.
     */
    public static String pattern(String url) {
        return parameters(relative(clean(url)));
    }

    /** A path ("/orders/17?tab=2") with its record ids as parameters ("/orders/{id}?tab=2"). */
    public static String parameters(String rel) {
        int q = rel.indexOf('?');
        String path = q < 0 ? rel : rel.substring(0, q);
        String rest = q < 0 ? "" : rel.substring(q);
        String[] segments = path.split("/", -1);
        int n = 0;
        for (int i = 0; i < segments.length; i++) {
            if (!segments[i].isEmpty() && ID.matcher(segments[i]).matches()) {
                n++;
                segments[i] = n == 1 ? "{id}" : "{id" + n + "}";
            }
        }
        return String.join("/", segments) + rest;
    }

    /** "https://a.test:8443/x?y=1" -> "https://a.test:8443". */
    public static String origin(String url) {
        URI u = URI.create(url);
        return u.getScheme() + "://" + u.getRawAuthority();
    }

    /** A full address: as it is if it has a scheme, else after the configured base url. */
    public static String absolute(String url) {
        return url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file:")
                ? url : ConfigManager.baseUrl() + url;
    }

    /** The address after the configured base url ("/" for the base itself); other addresses as they are. */
    public static String relative(String url) {
        return relativeTo(url, ConfigManager.baseUrl());
    }

    /** The address after {@code base} ("/" for the base itself); other addresses, or no base, as they are. */
    public static String relativeTo(String url, String base) {
        if (base != null && url.startsWith(base)) {
            String rest = url.substring(base.length());
            return rest.isEmpty() ? "/" : rest;
        }
        return url;
    }
}
