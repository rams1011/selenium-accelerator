package com.accelerator.secrets;

import com.sun.net.httpserver.HttpServer;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Secret stores and masking. Runs single-threaded: it changes system properties. */
public class SecretsTest {

    @BeforeMethod
    @AfterMethod
    public void reset() {
        for (String p : new String[]{"secrets.providers", "secrets.dir", "vault.url", "vault.token", "vault.path",
                "unit.db.password", "unit.api.token", "report.mask.keys"}) {
            System.clearProperty(p);
        }
        Secrets.reset();
        SecretMasker.reset();
    }

    @Test
    public void registeredValuesAreMaskedEverywhere() {
        SecretMasker.register("Hunter2-Secret");
        Assert.assertEquals(SecretMasker.mask("Typed Hunter2-Secret into Password"), "Typed ****** into Password");
        Assert.assertEquals(SecretMasker.mask("{\"pwd\":\"x\"}"), "{\"pwd\":\"******\"}");
    }

    @Test
    public void authSettingsAreElementNamesNotSecrets() {
        SecretMasker.registerIfSecret("auth.password", "Password Field");
        Assert.assertEquals(SecretMasker.mask("Type x into 'Password Field'"), "Type x into 'Password Field'");
        SecretMasker.registerIfSecret("users.tom.password", "Tom-Pass-99");
        Assert.assertEquals(SecretMasker.mask("pw Tom-Pass-99"), "pw ******");
    }

    @Test
    public void shortValuesAreNotMaskedByValue() {
        SecretMasker.register("abc");
        Assert.assertEquals(SecretMasker.mask("abc def"), "abc def");
    }

    @Test
    public void secretNamedPairsAreMasked() {
        Assert.assertEquals(SecretMasker.mask("{case=wrong, username=tom, password=Sup3r!, run=yes}"),
                "{case=wrong, username=tom, password=******, run=yes}");
        Assert.assertEquals(SecretMasker.mask("{\"user\": \"tom\", \"apiToken\": \"abc.def\"}"),
                "{\"user\": \"tom\", \"apiToken\": \"******\"}");
        Assert.assertEquals(SecretMasker.mask("https://x/cb?code=1&access_token=zzz9&s=1"),
                "https://x/cb?code=1&access_token=******&s=1");
        Assert.assertEquals(SecretMasker.mask("Type 'tom' into 'Username'"), "Type 'tom' into 'Username'");
    }

    @Test
    public void namedParametersAreMaskedWhole() {
        Assert.assertEquals(SecretMasker.maskNamed("password", "anything"), SecretMasker.MASK);
        Assert.assertEquals(SecretMasker.maskNamed("username", "tom"), "tom");
        Assert.assertTrue(SecretMasker.isSecretName("users.admin.TOTP"));
        Assert.assertFalse(SecretMasker.isSecretName("browser"));
    }

    @Test
    public void maskKeysAreConfigurable() {
        System.setProperty("report.mask.keys", "pin");
        SecretMasker.reset();
        Assert.assertTrue(SecretMasker.isSecretName("card.pin"));
        Assert.assertFalse(SecretMasker.isSecretName("password"));
    }

    @Test
    public void configProviderReadsSystemPropertiesAndMasksThem() {
        System.setProperty("unit.db.password", "From-System-Prop");
        Assert.assertEquals(Secrets.get("unit.db.password"), "From-System-Prop");
        Assert.assertEquals(SecretMasker.mask("x From-System-Prop y"), "x ****** y");
    }

    @Test
    public void fileProviderReadsOneFilePerSecret() throws Exception {
        Path dir = Files.createTempDirectory("secrets");
        Files.writeString(dir.resolve("unit.api.token"), "file-token-123\n");
        System.setProperty("secrets.dir", dir.toString());
        Assert.assertEquals(Secrets.get("unit.api.token"), "file-token-123");
        Assert.assertTrue(Secrets.find("../etc/passwd").isEmpty(), "no paths outside secrets.dir");
    }

    @Test
    public void missingSecretNamesTheEnvironmentVariable() {
        IllegalStateException e = Assert.expectThrows(IllegalStateException.class, () -> Secrets.get("unit.missing.key"));
        Assert.assertTrue(e.getMessage().contains("UI_UNIT_MISSING_KEY"), e.getMessage());
    }

    @Test
    public void unknownProviderIsReported() {
        System.setProperty("secrets.providers", "config,keepass");
        IllegalStateException e = Assert.expectThrows(IllegalStateException.class, () -> Secrets.get("x"));
        Assert.assertTrue(e.getMessage().contains("keepass"), e.getMessage());
    }

    @Test
    public void vaultProviderReadsKvVersion2() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/secret/data/ui-tests/qa", exchange -> {
            boolean authorised = "vault-tok".equals(exchange.getRequestHeaders().getFirst("X-Vault-Token"));
            byte[] body = (authorised
                    ? "{\"data\":{\"data\":{\"unit.db.password\":\"from-vault-1\"},\"metadata\":{}}}"
                    : "{\"errors\":[\"permission denied\"]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(authorised ? 200 : 403, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            System.setProperty("secrets.providers", "vault");
            System.setProperty("vault.url", "http://127.0.0.1:" + server.getAddress().getPort());
            System.setProperty("vault.token", "vault-tok");
            System.setProperty("vault.path", "ui-tests/qa");
            Assert.assertEquals(Secrets.get("unit.db.password"), "from-vault-1");
            Assert.assertTrue(Secrets.find("not.there").isEmpty());
            Assert.assertEquals(SecretMasker.mask("token vault-tok"), "token ******", "the Vault token is masked too");
        } finally {
            server.stop(0);
        }
    }
}
