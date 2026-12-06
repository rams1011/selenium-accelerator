package com.accelerator.driver;

import com.accelerator.secrets.SecretMasker;
import org.openqa.selenium.chrome.ChromeOptions;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.util.Map;
import java.util.TreeMap;

public class CapabilitiesTest {

    @AfterMethod
    public void clear() {
        System.clearProperty("cap.unit:options.accessKey");
        System.clearProperty("unit.cloud.key");
    }

    @Test
    public void vendorOptionsAreNestedAndTyped() {
        ChromeOptions options = new ChromeOptions();
        Map<String, String> caps = new TreeMap<>();
        caps.put("bstack:options.os", "Windows");
        caps.put("bstack:options.osVersion", "11");
        caps.put("bstack:options.local", "false");
        caps.put("acceptInsecureCerts", "true");
        caps.put("pageLoadStrategy", "eager");
        DriverFactory.applyCapabilities(options, caps);

        @SuppressWarnings("unchecked")
        Map<String, Object> bstack = (Map<String, Object>) options.getCapability("bstack:options");
        Assert.assertEquals(bstack.get("os"), "Windows");
        Assert.assertEquals(bstack.get("osVersion"), 11);
        Assert.assertEquals(bstack.get("local"), false);
        Assert.assertEquals(options.getCapability("acceptInsecureCerts"), true);
        Assert.assertEquals(options.getCapability("pageLoadStrategy"), "eager");
    }

    @Test
    public void capabilityValuesCanComeFromSecretsAndAreMasked() {
        System.setProperty("unit.cloud.key", "cloud-access-key-9");
        ChromeOptions options = new ChromeOptions();
        DriverFactory.applyCapabilities(options, Map.of("sauce:options.accessKey", "${secret:unit.cloud.key}"));
        @SuppressWarnings("unchecked")
        Map<String, Object> sauce = (Map<String, Object>) options.getCapability("sauce:options");
        Assert.assertEquals(sauce.get("accessKey"), "cloud-access-key-9");
        Assert.assertEquals(SecretMasker.mask(options.toString()).contains("cloud-access-key-9"), false);
    }

    @Test
    public void capPrefixedSystemPropertiesAreCollected() {
        System.setProperty("cap.unit:options.accessKey", "abc");
        Assert.assertEquals(com.accelerator.config.ConfigManager.withPrefix("cap.").get("unit:options.accessKey"), "abc");
    }
}
