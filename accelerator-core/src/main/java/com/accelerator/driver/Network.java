package com.accelerator.driver;

import io.qameta.allure.Allure;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.devtools.HasDevTools;
import org.openqa.selenium.devtools.NetworkInterceptor;
import org.openqa.selenium.remote.Augmenter;
import org.openqa.selenium.remote.http.Contents;
import org.openqa.selenium.remote.http.HttpResponse;
import org.openqa.selenium.remote.http.Route;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Replaces responses from the application's back end, for states that are hard to create for real: an error
 * from a payment service, an empty list, a slow or failing API.
 * <pre>
 *   Network.stubJson("/api/orders", 200, "[]");                  // the page now shows "No orders"
 *   Network.stub("/api/payments", 503, "text/plain", "down");
 *   Network.block("analytics.example.com");
 * </pre>
 * Every request whose url contains the text is answered by the stub (the latest matching stub wins) until the
 * test ends or {@link #clear()}. Chrome and Edge only (Chrome DevTools Protocol), locally and on a Grid.
 */
public final class Network {

    private static final Map<WebDriver, Stubs> STUBS = new ConcurrentHashMap<>();

    private record Stub(String urlContains, int status, String contentType, String body) {
    }

    /** One interceptor per browser; it answers from the current list of stubs and passes everything else on. */
    private record Stubs(NetworkInterceptor interceptor, List<Stub> list) {
    }

    private Network() {
    }

    public static void stubJson(String urlContains, int status, String json) {
        stub(urlContains, status, "application/json", json);
    }

    public static void stub(String urlContains, int status, String contentType, String body) {
        Allure.step("Stub " + urlContains + " with " + status,
                () -> stubs(DriverManager.getDriver()).list().add(new Stub(urlContains, status, contentType, body)));
    }

    /** Answers matching requests with an empty 404, e.g. to switch off third-party scripts. */
    public static void block(String urlContains) {
        stub(urlContains, 404, "text/plain", "");
    }

    /** Removes this browser's stubs; requests go to the real back end again. */
    public static void clear() {
        release(DriverManager.getDriver());
    }

    static void release(WebDriver driver) {
        Stubs s = STUBS.remove(driver);
        if (s != null) {
            try {
                s.interceptor().close();
            } catch (RuntimeException ignored) {
                // the browser may already be gone
            }
        }
    }

    private static Stubs stubs(WebDriver driver) {
        return STUBS.computeIfAbsent(driver, d -> {
            WebDriver devtools = d instanceof HasDevTools ? d : new Augmenter().augment(d);
            if (!(devtools instanceof HasDevTools)) {
                throw new UnsupportedOperationException("Network stubs need Chrome or Edge (DevTools)");
            }
            List<Stub> list = new CopyOnWriteArrayList<>();
            Route route = Route.matching(req -> find(list, req.getUri()).isPresent())
                    .to(() -> req -> {
                        Stub stub = find(list, req.getUri()).orElseThrow();
                        return new HttpResponse()
                                .setStatus(stub.status())
                                .addHeader("Content-Type", stub.contentType())
                                .addHeader("Access-Control-Allow-Origin", "*")
                                .setContent(Contents.utf8String(stub.body()));
                    });
            return new Stubs(new NetworkInterceptor(devtools, route), list);
        });
    }

    private static Optional<Stub> find(List<Stub> list, String uri) {
        for (int i = list.size() - 1; i >= 0; i--) {
            if (uri.contains(list.get(i).urlContains())) {
                return Optional.of(list.get(i));
            }
        }
        return Optional.empty();
    }
}
