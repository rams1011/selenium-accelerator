package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.element.SmartElement;
import com.accelerator.element.Waits;
import com.accelerator.locator.LocatorParser;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Brings the browser to where the generator starts: opens --url (or the first listed page), waits for the person
 * with --interactive, for --wait-for, and runs the --click and --select actions in order.
 */
public final class StartPage {

    private StartPage() {
    }

    public static void open(WebDriver driver, Options o, String firstListed) throws IOException {
        // With a list and no --url, the first listed page is where sign-in actions run
        String target = Urls.absolute(o.url != null ? o.url : firstListed);
        System.out.println("Opening " + target);
        driver.get(target);
        Waits.pageReady();

        if (o.interactive) {
            System.out.println();
            System.out.println(">>> Bring the page into the state you want to capture (log in, open menus, ...).");
            System.out.println(">>> Then press Enter here to scan.");
            new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
            // a window made narrower while signing in (snapped beside the terminal) can hide a page's elements
            if (com.accelerator.driver.DriverFactory.sizeWindow(driver)) {
                System.out.println("Window made wider again: " + driver.manage().window().getSize());
            }
            Waits.pageReady();
        }
        if (o.waitFor != null) {
            Waits.visible(By.cssSelector(o.waitFor));
        }
        Scanner.waitUntilStable(driver);
        for (String[] action : o.actions) {
            if (action[0].equals("click")) {
                System.out.println("Clicking " + action[1]);
                Waits.clickable(LocatorParser.parse(action[1])).click();
            } else {
                System.out.println("Selecting '" + action[2] + "' in " + action[1]);
                // Options often arrive from an API after the select itself is shown: wait for a match.
                try {
                    SmartElement.of(action[1], LocatorParser.parse(action[1]))
                            .selectContaining(action[2]);
                } catch (AssertionError e) {
                    throw new IllegalArgumentException("No option containing '" + action[2] + "' in " + action[1]);
                }
            }
            Waits.pageReady();
            Scanner.waitUntilStable(driver);
        }
    }
}
